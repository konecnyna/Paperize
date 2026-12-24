package com.anthonyla.paperize.service.seasonal

import android.util.Log
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.CANDIDATE_CAP
import com.anthonyla.paperize.domain.model.PhotoCandidate
import com.anthonyla.paperize.domain.model.SEARCH_PER_PAGE
import com.anthonyla.paperize.domain.model.SeasonalOutcome
import com.anthonyla.paperize.domain.model.SeasonalRule
import com.anthonyla.paperize.domain.model.SeasonalStatus
import com.anthonyla.paperize.domain.model.UnsplashQuota
import com.anthonyla.paperize.domain.model.evictions
import com.anthonyla.paperize.domain.model.isSearchDue
import com.anthonyla.paperize.domain.model.prunable
import com.anthonyla.paperize.domain.model.quotaCovers
import com.anthonyla.paperize.domain.model.refillCount
import com.anthonyla.paperize.domain.model.refillOrder
import com.anthonyla.paperize.domain.model.remainingAt
import com.anthonyla.paperize.domain.model.searchPage
import com.anthonyla.paperize.domain.model.winnerOn
import com.anthonyla.paperize.domain.repository.SeasonalRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.source.GlareMeter
import com.anthonyla.paperize.domain.source.UnsplashHttpException
import com.anthonyla.paperize.domain.source.UnsplashPhoto
import com.anthonyla.paperize.domain.source.UnsplashSource
import com.anthonyla.paperize.domain.platform.RotationScheduler
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeLock
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class SeasonalSync @Inject constructor(
    private val seasonal: SeasonalRepository,
    private val unsplash: UnsplashSource,
    private val coordinator: SettingsCoordinator,
    private val settingsRepository: SettingsRepository,
    private val changeLock: WallpaperChangeLock,
    private val scheduler: RotationScheduler,
    private val clock: Clock,
    private val glareMeter: GlareMeter = GlareMeter { null }
) {
    private val mutex = Mutex()
    private val downloader = CandidateDownloader(seasonal, unsplash, glareMeter, clock)

    suspend fun sync(force: Boolean): SeasonalStatus? = mutex.withLock {
        seasonal.seedDefaultRulesOnce()
        val rules = seasonal.getRules().first()
        val today = LocalDate.now(clock)
        val winner = rules.winnerOn(today)
        val upcoming = listOfNotNull(winner, rules.winnerOn(today.plusDays(1))).distinct()
        val target = seasonal.getBufferTarget().first()

        val outcomes = upcoming.associateWith { refresh(it, force, today, target) }
        upcoming.forEach { measureUnmeasured(it.albumId) }
        val todayStatus = winner?.let { outcomes[it] }
        val failure = outcomes.values.filterNotNull().firstOrNull { it.outcome != SeasonalOutcome.READY }
        val previous = seasonal.getStatus().first()
        (failure ?: todayStatus)?.let { seasonal.setStatus(it) }

        if (winner != null && seasonal.countPhotos(winner.albumId) > 0) follow(winner.albumId)
        upcoming.forEach { trim(it.albumId, target) }
        prune(rules, today, upcoming)

        todayStatus?.takeIf {
            it.outcome !in setOf(SeasonalOutcome.READY, SeasonalOutcome.NO_KEY) && it.outcome != previous?.outcome
        }
    }

    private suspend fun refresh(rule: SeasonalRule, force: Boolean, today: LocalDate, target: Int): SeasonalStatus? {
        val hasPhotos = seasonal.countPhotos(rule.albumId) > 0
        val key = seasonal.getEffectiveKey()
            ?: return status(if (hasPhotos) SeasonalOutcome.READY else SeasonalOutcome.NO_KEY, rule)
        val downloads = refillCount(seasonal.getBuffer(rule.albumId).pending.size, target)
        val searchDue = isSearchDue(lastDailySearchDay(rule.albumId), today)
        val calls = downloads + if (searchDue) 1 else 0
        if (!quotaCovers(seasonal.getQuota().remainingAt(clock.millis()), calls)) {
            return status(if (hasPhotos) SeasonalOutcome.READY else SeasonalOutcome.RATE_LIMITED, rule)
        }
        if (searchDue) {
            val now = clock.millis()
            if (!force && now - seasonal.getLastSearchAt(rule.albumId) < RETRY_AFTER_MS) {
                return if (hasPhotos) status(SeasonalOutcome.READY, rule) else null
            }
            search(rule, key, today)?.let { failure -> return if (hasPhotos) status(SeasonalOutcome.READY, rule) else failure }
        }
        refill(rule, key, target)
        val outcome = when {
            seasonal.countPhotos(rule.albumId) > 0 -> SeasonalOutcome.READY
            seasonal.getBuffer(rule.albumId).candidates.isEmpty() -> SeasonalOutcome.NO_RESULTS
            else -> SeasonalOutcome.NETWORK_ERROR
        }
        return status(outcome, rule)
    }

    private suspend fun lastDailySearchDay(albumId: String): LocalDate? =
        seasonal.getDailySearchAt(albumId).first()?.let { Instant.ofEpochMilli(it).atZone(clock.zone).toLocalDate() }

    private suspend fun search(rule: SeasonalRule, key: String, today: LocalDate): SeasonalStatus? {
        val now = clock.millis()
        seasonal.setLastSearchAt(rule.albumId, now)
        return try {
            val result = unsplash.searchPortrait(key, rule.query, SEARCH_PER_PAGE, searchPage(today), latest = true)
            result.remaining?.let { seasonal.setQuota(UnsplashQuota(it, now)) }
            seasonal.addCandidates(result.photos.distinctBy { it.id }.map { it.toCandidate(rule.albumId, now) })
            seasonal.setDailySearchAt(rule.albumId, now)
            val buffer = seasonal.getBuffer(rule.albumId)
            seasonal.forgetCandidates(rule.albumId, evictions(buffer.candidates, CANDIDATE_CAP, buffer.downloadedIds))
            null
        } catch (e: UnsplashHttpException) {
            if (e.rateLimited) seasonal.setQuota(UnsplashQuota(0, now))
            status(if (e.rateLimited) SeasonalOutcome.RATE_LIMITED else SeasonalOutcome.HTTP_ERROR, rule, e.code)
        } catch (e: IOException) {
            Log.w(TAG, "Unsplash search for '${rule.query}' failed", e)
            status(SeasonalOutcome.NETWORK_ERROR, rule)
        }
    }

    private suspend fun refill(rule: SeasonalRule, key: String, target: Int) {
        val buffer = seasonal.getBuffer(rule.albumId)
        val count = refillCount(buffer.pending.size, target)
        if (count == 0) return
        downloader.download(rule, key, refillOrder(buffer, count))
    }

    private suspend fun measureUnmeasured(albumId: String) {
        if (seasonal.countPhotos(albumId) == 0) return
        seasonal.getUnmeasuredPhotos(albumId).forEach { photo ->
            glareMeter.measure(photo.uri)?.let { seasonal.setGlare(photo.wallpaperId, it) }
        }
    }

    private suspend fun trim(albumId: String, target: Int) {
        val buffer = seasonal.getBuffer(albumId)
        val doomed = prunable(buffer, target).toSet()
        seasonal.removePhotos(albumId, buffer.photos.filter { it.wallpaperId in doomed })
    }

    private fun status(outcome: SeasonalOutcome, rule: SeasonalRule, httpCode: Int? = null) =
        SeasonalStatus(outcome, rule.query, httpCode, clock.millis())

    private suspend fun follow(albumId: String) {
        val targets = coordinator.followSeason(albumId)
        if (targets.isEmpty()) return
        changeLock.withController { controller ->
            val settings = settingsRepository.getScheduleSettings()
            val mode = settingsRepository.getWallpaperMode()
            for (screen in targets) {
                // The periodic change retries later; a failed apply must not undo the switch.
                runCatchingCancellable {
                    if (controller.change(screen, settings).changed) {
                        scheduler.resetAfterManualChange(screen, settings, mode)
                    }
                }.onFailure { Log.e(TAG, "Could not apply the seasonal wallpaper to $screen", it) }
            }
        }
    }

    private suspend fun prune(rules: List<SeasonalRule>, today: LocalDate, upcoming: List<SeasonalRule>) {
        val settings = settingsRepository.getScheduleSettings()
        val inUse = setOfNotNull(settings.homeAlbumId, settings.lockAlbumId, settings.liveAlbumId) +
            upcoming.map { it.albumId }
        val byAlbum = rules.associateBy { it.albumId }
        seasonal.getSeasonalAlbumIds().filterNot { it in inUse }.forEach { albumId ->
            val rule = byAlbum[albumId]
            if (rule == null || !rule.enabled || rule.daysSinceEnded(today) > KEEP_DAYS_AFTER_END) {
                seasonal.deleteAlbum(albumId)
            }
        }
    }

    private companion object {
        const val TAG = "SeasonalSync"
        const val KEEP_DAYS_AFTER_END = 7L
        val RETRY_AFTER_MS = TimeUnit.HOURS.toMillis(6)
    }
}

private fun UnsplashPhoto.toCandidate(albumId: String, fetchedAt: Long) = PhotoCandidate(
    albumId = albumId,
    unsplashId = id,
    rawUrl = rawUrl,
    thumbUrl = thumbUrl,
    creditName = photographer,
    creditUrl = photographerUrl,
    photoUrl = photoUrl,
    downloadLocation = downloadLocation,
    colorHex = color,
    fetchedAt = fetchedAt
)
