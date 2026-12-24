package com.anthonyla.paperize.service.theme

import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.isSeasonalAlbum
import com.anthonyla.paperize.domain.repository.SeasonalRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.service.wallpaper.LiveWallpaperReload
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeLock
import javax.inject.Inject
import kotlinx.coroutines.flow.first

fun themeRepaintScreens(settings: ScheduleSettings, mode: WallpaperMode): Set<ScreenType> =
    if (!settings.enableChanger) emptySet()
    else settings.activeScreens(mode).filterTo(LinkedHashSet()) { isSeasonalAlbum(settings.albumId(it)) }

class SeasonalThemeRepaint @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val seasonal: SeasonalRepository,
    private val changeLock: WallpaperChangeLock,
    private val liveReload: LiveWallpaperReload
) : ThemeRepainter {
    override suspend fun repaint() {
        if (!seasonal.getNightSettings().first().nightAware) return
        val settings = settingsRepository.getScheduleSettings()
        val screens = themeRepaintScreens(settings, settingsRepository.getWallpaperMode())
        if (screens.isEmpty()) return
        Log.i(TAG, "Theme changed: repainting $screens")
        changeLock.withController { controller ->
            for (screen in screens) {
                if (screen == ScreenType.LIVE) {
                    liveReload.requestKeepingTimer()
                    continue
                }
                runCatchingCancellable { controller.change(screen, settings) }
                    .onFailure { Log.e(TAG, "Could not repaint $screen after a theme change", it) }
            }
        }
    }

    private companion object {
        const val TAG = "SeasonalThemeRepaint"
    }
}
