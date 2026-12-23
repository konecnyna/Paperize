package com.anthonyla.paperize.service.seasonal

import android.util.Log
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.SavedPhoto
import com.anthonyla.paperize.domain.model.PhotoCredit
import com.anthonyla.paperize.domain.model.SeasonalOutcome
import com.anthonyla.paperize.domain.model.SeasonalRule
import com.anthonyla.paperize.domain.model.SeasonalStatus
import com.anthonyla.paperize.domain.model.winnerOn
import com.anthonyla.paperize.domain.repository.SeasonalRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.source.UnsplashHttpException
import com.anthonyla.paperize.domain.source.UnsplashSource
import com.anthonyla.paperize.service.SettingsCoordinator
import com.anthonyla.paperize.service.WallpaperChangeLock
import com.anthonyla.paperize.service.wallpaper.WallpaperController
import com.anthonyla.paperize.service.worker.WallpaperScheduler
import java.io.IOException
import java.time.Clock
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Fills the albums of today's and tomorrow's winning rules from Unsplash, moves screens that
 * follow the season onto today's album, and prunes albums of rules that ended a week ago.
 * Network failures only cost freshness: screens stay on the album they already show.
 */
@Singleton
class SeasonalSync @Inject constructor(
    private val seasonal: SeasonalRepository,
    private val unsplash: UnsplashSource,
    private val coordinator: SettingsCoordinator,
    private val settingsRepository: SettingsRepository,
    private val controller: WallpaperController,
    private val changeLock: WallpaperChangeLock,
    private val scheduler: WallpaperScheduler,
    private val clock: Clock
) {
    private val mutex = Mutex()

    /** Returns a new failure worth a notification: today's album is still empty. */
    suspend fun sync(force: Boolean): SeasonalStatus? = mutex.withLock {
        seasonal.seedDefaultRulesOnce()
        val rules = seasonal.getRules().first()
        val today = LocalDate.now(clock)
        val winner = rules.winnerOn(today)
        val upcoming = listOfNotNull(winner, rules.winnerOn(today.plusDays(1))).distinct()

        val outcomes = upcoming.associateWith { fill(it, force) }
        val todayStatus = winner?.let { outcomes[it] }
        val failure = outcomes.values.filterNotNull().firstOrNull { it.outcome != SeasonalOutcome.READY }
        val previous = seasonal.getStatus().first()
        (failure ?: todayStatus)?.let { seasonal.setStatus(it) }

        if (winner != null && seasonal.countPhotos(winner.albumId) > 0) follow(winner.albumId)
        prune(rules, today, upcoming)

        todayStatus?.takeIf {
            it.outcome !in setOf(SeasonalOutcome.READY, SeasonalOutcome.NO_KEY) && it.outcome != previous?.outcome
        }
    }

    /** Null when skipped: a recent search for this album failed and this run is not forced. */
    private suspend fun fill(rule: SeasonalRule, force: Boolean): SeasonalStatus? {
        val count = seasonal.countPhotos(rule.albumId)
        if (count > 0) return status(SeasonalOutcome.READY, rule)
        val key = seasonal.getEffectiveKey() ?: return status(SeasonalOutcome.NO_KEY, rule)
        val now = clock.millis()
        if (!force && now - seasonal.getLastSearchAt(rule.albumId) < RETRY_AFTER_MS) return null
        seasonal.setLastSearchAt(rule.albumId, now)

        return try {
            val search = unsplash.searchPortrait(key, rule.query, ALBUM_CAP)
            val known = seasonal.getUnsplashIds(rule.albumId)
            // Each kept photo costs one metered download ping.
            val budget = search.remaining ?: ALBUM_CAP
            val wanted = search.photos.filter { it.id !in known }.take(minOf(ALBUM_CAP - count, budget))
            if (wanted.isEmpty()) return status(SeasonalOutcome.NO_RESULTS, rule)
            val saved = mutableListOf<SavedPhoto>()
            try {
                for (photo in wanted) {
                    val file = seasonal.photoFile(rule.albumId, photo.id)
                    runCatchingCancellable { unsplash.download(photo.imageUrl, file) }
                        .onFailure { Log.w(TAG, "Could not download a photo for '${rule.query}'", it) }
                        .getOrNull() ?: continue
                    runCatchingCancellable { unsplash.trackDownload(key, photo.downloadLocation) }
                        .onFailure { Log.w(TAG, "Could not record an Unsplash download", it) }
                    saved += SavedPhoto(
                        seasonal.photoUri(file),
                        PhotoCredit(photo.id, photo.photographer, photo.photographerUrl, photo.photoUrl)
                    )
                }
            } finally {
                // Keep what a cancelled run already paid for, so the album is not searched again.
                withContext(NonCancellable) { seasonal.addPhotos(rule, saved) }
            }
            status(if (saved.isEmpty()) SeasonalOutcome.NETWORK_ERROR else SeasonalOutcome.READY, rule)
        } catch (e: UnsplashHttpException) {
            val outcome = if (e.rateLimited) SeasonalOutcome.RATE_LIMITED else SeasonalOutcome.HTTP_ERROR
            status(outcome, rule, e.code)
        } catch (e: IOException) {
            Log.w(TAG, "Unsplash search for '${rule.query}' failed", e)
            status(SeasonalOutcome.NETWORK_ERROR, rule)
        }
    }

    private fun status(outcome: SeasonalOutcome, rule: SeasonalRule, httpCode: Int? = null) =
        SeasonalStatus(outcome, rule.query, httpCode, clock.millis())

    private suspend fun follow(albumId: String) {
        val targets = coordinator.followSeason(albumId)
        if (targets.isEmpty()) return
        changeLock.mutex.withLock {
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
        const val ALBUM_CAP = 30
        const val KEEP_DAYS_AFTER_END = 7L
        val RETRY_AFTER_MS = TimeUnit.HOURS.toMillis(6)
    }
}
