package com.anthonyla.paperize.service.wallpaper

import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.AlbumBuffer
import com.anthonyla.paperize.domain.model.NIGHT_GLARE_MAX
import com.anthonyla.paperize.domain.model.PhotoCandidate
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.model.isSeasonalAlbum
import com.anthonyla.paperize.domain.model.passesNight
import com.anthonyla.paperize.domain.model.pickOrder
import com.anthonyla.paperize.domain.model.quotaCovers
import com.anthonyla.paperize.domain.model.remainingAt
import com.anthonyla.paperize.domain.platform.SeasonalRefresh
import com.anthonyla.paperize.domain.platform.SystemNightMode
import com.anthonyla.paperize.domain.repository.SeasonalRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.service.seasonal.CandidateDownloader
import java.time.Clock
import java.time.LocalTime
import javax.inject.Inject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first

class BufferSelection @Inject constructor(
    private val seasonal: SeasonalRepository,
    private val wallpapers: WallpaperRepository,
    private val downloader: CandidateDownloader,
    private val systemNightMode: SystemNightMode,
    private val refresh: SeasonalRefresh,
    private val clock: Clock
) {
    suspend fun <T : Any> pick(albumId: String, screenType: ScreenType, open: suspend (Wallpaper) -> T?): Pair<Wallpaper, T>? {
        if (!isSeasonalAlbum(albumId)) return null
        val buffer = seasonal.getBuffer(albumId)
        if (buffer.candidates.isEmpty()) return null
        val night = isNightNow()
        val onScreen = wallpapers.getCurrentWallpaperId(albumId, screenType)
        val showing = buffer.photos.firstOrNull { it.wallpaperId == onScreen }?.unsplashId
        val order = pickOrder(poolFor(buffer, showing, night), night, buffer.downloadedIds)
            .take(MAX_WALLPAPER_LOAD_RETRIES)
        var downloadsLeft = DOWNLOADS_PER_PICK
        val tried = mutableSetOf<String>()
        for (candidate in order) {
            currentCoroutineContext().ensureActive()
            tried += candidate.unsplashId
            val wallpaper = onDisk(buffer, candidate)
                ?: if (downloadsLeft-- > 0) downloadNow(albumId, candidate) else null
            if (wallpaper == null || (night && candidate.glare == null && failsNight(wallpaper))) continue
            show(albumId, candidate, wallpaper, open)?.let { return it }
        }
        val leftovers = buffer.candidates.filter {
            it.unsplashId in buffer.downloadedIds && it.unsplashId != showing && it.unsplashId !in tried
        }
        for (candidate in pickOrder(leftovers, night, buffer.downloadedIds)) {
            currentCoroutineContext().ensureActive()
            val wallpaper = onDisk(buffer, candidate) ?: continue
            show(albumId, candidate, wallpaper, open)?.let { return it }
        }
        return null
    }

    private suspend fun <T : Any> show(
        albumId: String,
        candidate: PhotoCandidate,
        wallpaper: Wallpaper,
        open: suspend (Wallpaper) -> T?
    ): Pair<Wallpaper, T>? {
        val opened = open(wallpaper) ?: return null
        seasonal.markShown(albumId, candidate.unsplashId, clock.millis())
        return wallpaper to opened
    }

    private fun poolFor(buffer: AlbumBuffer, showing: String?, night: Boolean): List<PhotoCandidate> {
        val others = buffer.candidates.filter { it.unsplashId != showing }
        val afterNight = !night && buffer.candidates.any { it.unsplashId == showing && it.passesNight() }
        if (!afterNight) return others
        val day = others.filterNot { it.passesNight() }
        return if (day.any { it.unsplashId in buffer.downloadedIds }) day else others
    }

    fun onShown(albumId: String) {
        if (isSeasonalAlbum(albumId)) refresh.request()
    }

    private fun failsNight(wallpaper: Wallpaper): Boolean = (wallpaper.glare ?: 0f) > NIGHT_GLARE_MAX

    private suspend fun isNightNow(): Boolean {
        return seasonal.getNightSettings().first().isNightAt(systemNightMode.isActive(), LocalTime.now(clock))
    }

    private suspend fun onDisk(buffer: AlbumBuffer, candidate: PhotoCandidate): Wallpaper? =
        buffer.photos.firstOrNull { it.unsplashId == candidate.unsplashId }
            ?.let { wallpapers.getWallpaperById(it.wallpaperId) }

    private suspend fun downloadNow(albumId: String, candidate: PhotoCandidate): Wallpaper? = runCatchingCancellable {
        val key = seasonal.getEffectiveKey() ?: return@runCatchingCancellable null
        if (!quotaCovers(seasonal.getQuota().remainingAt(clock.millis()), 1)) return@runCatchingCancellable null
        val rule = seasonal.getRules().first().firstOrNull { it.albumId == albumId } ?: return@runCatchingCancellable null
        if (downloader.download(rule, key, listOf(candidate)).isEmpty()) return@runCatchingCancellable null
        onDisk(seasonal.getBuffer(albumId), candidate)
    }.onFailure { Log.w(TAG, "Could not download a photo on pick", it) }.getOrNull()

    private companion object {
        const val TAG = "BufferSelection"
        const val DOWNLOADS_PER_PICK = 2
    }
}
