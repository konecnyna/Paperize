package com.anthonyla.paperize.service.wallpaper

import android.graphics.Bitmap
import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import javax.inject.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal const val MAX_WALLPAPER_LOAD_RETRIES = 10

class WallpaperPreparer @Inject constructor(
    private val wallpaperRepository: WallpaperRepository,
    private val renderer: WallpaperRenderer,
    private val seasonalNight: SeasonalNight = SeasonalNight.Off
) {
    suspend operator fun invoke(albumId: String, screen: StaticScreen, settings: ScheduleSettings): PreparedWallpaper {
        val shuffle = settings.shuffleEnabled
        openAtNight(albumId, screen.screenType, shuffle) { render(it, screen, settings) }?.let { (wallpaper, bitmap) ->
            return PreparedWallpaper(bitmap, wallpaper, screen, shuffle, dequeued = false)
        }
        return dequeueReadable(albumId, screen.screenType, shuffle) { candidate ->
            render(candidate, screen, settings)?.let { bitmap -> PreparedWallpaper(bitmap, candidate, screen, shuffle) }
        } ?: error("No readable wallpaper in album $albumId")
    }

    suspend fun <T : Any> openNext(
        albumId: String,
        screenType: ScreenType,
        shuffle: Boolean,
        open: suspend (Wallpaper) -> T?
    ): T? {
        openAtNight(albumId, screenType, shuffle, open)?.let { (wallpaper, opened) ->
            recordCurrent(albumId, screenType, wallpaper.id)
            return opened
        }
        return dequeueReadable(albumId, screenType, shuffle, open)
    }

    private suspend fun <T : Any> openAtNight(
        albumId: String,
        screenType: ScreenType,
        shuffle: Boolean,
        open: suspend (Wallpaper) -> T?
    ): Pair<Wallpaper, T>? {
        val candidates = runCatchingCancellable { seasonalNight.candidates(albumId, screenType, shuffle) }
            .onFailure { Log.w(TAG, "Night selection failed; using the day rotation", it) }
            .getOrNull() ?: return null
        for (candidate in candidates) {
            currentCoroutineContext().ensureActive()
            open(candidate)?.let { return candidate to it }
        }
        return null
    }

    suspend fun render(wallpaper: Wallpaper, screen: StaticScreen, settings: ScheduleSettings): Bitmap? =
        runCatchingCancellable { renderer.render(wallpaper, screen, settings) }
            .onFailure { Log.e(TAG, "Failed to render ${wallpaper.uri}", it) }
            .getOrNull()

    suspend fun renderCurrent(albumId: String, screen: StaticScreen, settings: ScheduleSettings): Bitmap? =
        wallpaperRepository.getCurrentWallpaperFlow(albumId, screen.screenType).first()
            ?.let { render(it, screen, settings) }

    suspend fun <T : Any> dequeueReadable(
        albumId: String,
        screenType: ScreenType,
        shuffle: Boolean,
        open: suspend (Wallpaper) -> T?
    ): T? {
        val dequeued = mutableListOf<Wallpaper>()
        suspend fun restoreAll() = withContext(NonCancellable) {
            dequeued.asReversed().forEach { restoreToQueueFront(albumId, screenType, it.id) }
        }
        try {
            repeat(MAX_WALLPAPER_LOAD_RETRIES) {
                currentCoroutineContext().ensureActive()
                val candidate = wallpaperRepository.getAndDequeueWallpaper(albumId, screenType, shuffle)
                    ?: throw EmptyAlbumException()
                dequeued += candidate
                open(candidate)?.let { return it }
            }
        } catch (e: Exception) {
            restoreAll()
            throw e
        }
        restoreAll()
        return null
    }

    suspend fun complete(prepared: PreparedWallpaper, screen: StaticScreen) {
        val wallpaper = prepared.wallpaper
        if (!prepared.dequeued) {
            recordCurrent(wallpaper.albumId, screen.screenType, wallpaper.id)
            return
        }
        if (screen == prepared.screen && !prepared.shuffle) {
            recordCurrent(wallpaper.albumId, screen.screenType, wallpaper.id)
        } else {
            completeSpecific(wallpaper.albumId, screen, wallpaper.id, prepared.shuffle)
        }
    }

    private suspend fun recordCurrent(albumId: String, screen: ScreenType, wallpaperId: String): Boolean =
        runCatchingCancellable { wallpaperRepository.setCurrentWallpaper(albumId, screen, wallpaperId) }
            .onFailure { Log.e(TAG, "Applied wallpaper could not be recorded as current", it) }
            .isSuccess

    suspend fun completeSpecific(
        albumId: String,
        screen: StaticScreen,
        wallpaperId: String,
        shuffle: Boolean,
        startSequenceHere: Boolean = false
    ) {
        val screenType = screen.screenType
        if (!recordCurrent(albumId, screenType, wallpaperId)) return

        if (startSequenceHere && !shuffle) {
            runCatchingCancellable { wallpaperRepository.startSequenceAfter(albumId, screenType, wallpaperId) }
                .onFailure { Log.w(TAG, "Could not continue the sequence from the picked wallpaper", it) }
            return
        }

        runCatchingCancellable {
            wallpaperRepository.removeWallpaperFromQueue(albumId, screenType, wallpaperId, shuffle)
        }.onFailure { Log.w(TAG, "Queue sync failed; it will rebuild on the next change", it) }
    }

    suspend fun restore(prepared: PreparedWallpaper) {
        if (prepared.dequeued) {
            restoreToQueueFront(prepared.wallpaper.albumId, prepared.screen.screenType, prepared.wallpaper.id)
        }
    }

    private suspend fun restoreToQueueFront(albumId: String, screenType: ScreenType, wallpaperId: String) {
        runCatchingCancellable { wallpaperRepository.restoreWallpaperToQueueFront(albumId, screenType, wallpaperId) }
            .onFailure { Log.e(TAG, "Failed to restore wallpaper to its queue", it) }
    }

    private companion object {
        const val TAG = "WallpaperPreparer"
    }
}
