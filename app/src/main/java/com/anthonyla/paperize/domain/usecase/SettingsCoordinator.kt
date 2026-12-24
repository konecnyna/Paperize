package com.anthonyla.paperize.domain.usecase

import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.isSeasonalAlbum
import com.anthonyla.paperize.domain.platform.RotationScheduler
import com.anthonyla.paperize.domain.platform.ScheduleUpdate
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class ModeSwitch { Applied, NeedsLiveWallpaper, NothingToShow }

@Singleton
class SettingsCoordinator @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val wallpaperRepository: WallpaperRepository,
    private val albumRepository: AlbumRepository,
    private val scheduler: RotationScheduler,
    private val actions: WallpaperActions
) {
    private val mutex = Mutex()

    suspend fun selectAlbum(screen: ScreenType, albumId: String?) = runEditUncancellable {
        val mode = settingsRepository.getWallpaperMode()
        val settings = editAlbums(mode) { it.withAlbumId(screen, albumId) }
        if (albumId == null || !settings.isRotating(mode)) return@runEditUncancellable
        val active = settings.activeScreens(mode)
        when {
            mode == WallpaperMode.LIVE && ScreenType.LIVE in active -> actions.change(ScreenType.LIVE)
            mode == WallpaperMode.STATIC -> actions.change(if (ScreenType.BOTH in active) ScreenType.BOTH else screen)
        }
    }

    suspend fun scheduleNextSlot(screen: ScreenType) = mutex.withLock {
        val settings = settingsRepository.getScheduleSettings()
        val mode = settingsRepository.getWallpaperMode()
        if (settings.isRotating(mode) && screen in settings.activeScreens(mode) && settings.usesDailyPair(screen)) {
            scheduler.scheduleNextSlot(screen, settings)
        }
    }

    /**
     * Point every screen that shows a seasonal album at [albumId], today's winner. A screen
     * showing any other album opted out by that pick. Returns the screens to change now:
     * none while rotation is paused.
     */
    suspend fun followSeason(albumId: String): Set<ScreenType> = runEditUncancellable {
        val mode = settingsRepository.getWallpaperMode()
        fun follows(selected: String?) = isSeasonalAlbum(selected) && selected != albumId
        val current = settingsRepository.getScheduleSettings()
        val moved = when (mode) {
            WallpaperMode.LIVE -> setOfNotNull(ScreenType.LIVE.takeIf { follows(current.liveAlbumId) })
            WallpaperMode.STATIC -> setOfNotNull(
                ScreenType.HOME.takeIf { current.homeEnabled && follows(current.homeAlbumId) },
                ScreenType.LOCK.takeIf { current.lockEnabled && follows(current.lockAlbumId) }
            )
        }
        if (moved.isEmpty()) return@runEditUncancellable emptySet()
        val updated = editAlbums(mode) { settings -> moved.fold(settings) { edited, screen -> edited.withAlbumId(screen, albumId) } }
        if (!updated.isRotating(mode)) return@runEditUncancellable emptySet()
        val active = updated.activeScreens(mode)
        val targets = if (ScreenType.BOTH in active) setOf(ScreenType.BOTH) else moved
        targets.filterNotTo(mutableSetOf()) { updated.usesDailyPair(it) }
    }

    suspend fun deleteAlbum(albumId: String) = runEditUncancellable {
        editAlbums(settingsRepository.getWallpaperMode()) { it.withoutAlbum(albumId) }
        albumRepository.deleteAlbum(albumId)
    }

    suspend fun clearEmptyAlbums(albumIds: Set<String>) = runEditUncancellable {
        editAlbums(settingsRepository.getWallpaperMode()) { albumIds.fold(it, ScheduleSettings::withoutAlbum) }
    }

    suspend fun setChangerEnabled(enabled: Boolean): Boolean = runEditUncancellable {
        val mode = settingsRepository.getWallpaperMode()
        val settings = settingsRepository.updateScheduleSettings { it.copy(enableChanger = enabled).stoppedIfIdle(mode) }
        scheduler.updateSchedules(settings, mode, ScheduleUpdate.ChangerToggled)
        if (enabled && settings.isRotating(mode)) {
            settings.activeScreens(mode).filter { settings.usesDailyPair(it) }.forEach { actions.change(it) }
        }
        settings.isRotating(mode) && mode == WallpaperMode.LIVE && !actions.isLiveWallpaperActive()
    }

    suspend fun updateScheduleSettings(edit: (ScheduleSettings) -> ScheduleSettings) = runEditUncancellable {
        val mode = settingsRepository.getWallpaperMode()
        lateinit var previous: ScheduleSettings
        val updated = settingsRepository.updateScheduleSettings { current ->
            previous = current
            val edited = edit(current)
            edited.copy(
                homeAlbumId = edited.homeAlbumId.takeIf { edited.homeEnabled },
                lockAlbumId = edited.lockAlbumId.takeIf { edited.lockEnabled }
            ).stoppedIfIdle(mode)
        }
        if (previous.shuffleEnabled != updated.shuffleEnabled) {
            runCatchingCancellable { wallpaperRepository.clearAllQueues() }
                .onFailure { Log.w(TAG, "Could not clear queues after shuffle change", it) }
        }
        if (updated.hasSchedulingChanges(previous)) {
            val changedIntervals = ScreenType.entries.filterTo(mutableSetOf()) { updated.intervalMinutes(it) != previous.intervalMinutes(it) }
            scheduler.updateSchedules(updated, mode, ScheduleUpdate.Edit(changedIntervals))
        }
        if (updated.hasDisplayChanges(previous) && updated.isRotating(mode) && mode == WallpaperMode.STATIC) {
            actions.reapplyEffects()
        }
    }

    suspend fun resetAfterManualChange(screen: ScreenType) = mutex.withLock {
        scheduler.resetAfterManualChange(screen, settingsRepository.getScheduleSettings(), settingsRepository.getWallpaperMode())
    }

    suspend fun reconcileOnOpen() = runEditUncancellable {
        val mode = settingsRepository.getWallpaperMode()
        val replaced = mode == WallpaperMode.LIVE && !actions.isLiveWallpaperActive()
        val settings = settingsRepository.updateScheduleSettings {
            val current = if (replaced) it.copy(enableChanger = false) else it
            current.stoppedIfIdle(mode)
        }
        scheduler.updateSchedules(settings, mode, ScheduleUpdate.Resume)
    }

    suspend fun switchMode(mode: WallpaperMode): ModeSwitch = runEditUncancellable {
        val settings = settingsRepository.switchWallpaperMode(mode) { it.carriedInto(mode) }
        scheduler.updateSchedules(settings, mode, ScheduleUpdate.Resume)
        when {
            settings.activeScreens(mode).isEmpty() -> ModeSwitch.NothingToShow
            mode == WallpaperMode.STATIC -> ModeSwitch.Applied.also { actions.change(ScreenType.BOTH) }
            actions.isLiveWallpaperActive() -> ModeSwitch.Applied.also { actions.change(ScreenType.LIVE) }
            else -> ModeSwitch.NeedsLiveWallpaper
        }
    }

    suspend fun resetAllData() = runEditUncancellable {
        settingsRepository.updateScheduleSettings { it.copy(enableChanger = false) }
        scheduler.cancelAll()
        albumRepository.deleteAllAlbums()
        settingsRepository.clearAllSettings()
    }

    private suspend fun <T> runEditUncancellable(block: suspend () -> T): T =
        mutex.withLock { withContext(NonCancellable) { block() } }

    private suspend fun editAlbums(mode: WallpaperMode, edit: (ScheduleSettings) -> ScheduleSettings): ScheduleSettings {
        lateinit var previous: ScheduleSettings
        val settings = settingsRepository.updateScheduleSettings { current ->
            previous = current
            edit(current).stoppedIfIdle(mode)
        }
        if (settings != previous) scheduler.updateSchedules(settings, mode)
        return settings
    }

    private companion object {
        const val TAG = "SettingsCoordinator"
    }
}
