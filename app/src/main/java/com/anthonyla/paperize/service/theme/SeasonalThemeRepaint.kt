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

fun themeRepaintSkip(settings: ScheduleSettings, mode: WallpaperMode): ThemeOutcome =
    if (!settings.enableChanger) ThemeOutcome.ChangerOff
    else ThemeOutcome.NoSeasonalAlbum(settings.activeScreens(mode).mapNotNull { settings.albumId(it) }.distinct())

class SeasonalThemeRepaint @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val seasonal: SeasonalRepository,
    private val changeLock: WallpaperChangeLock,
    private val liveReload: LiveWallpaperReload
) : ThemeRepainter {
    override suspend fun repaint(): ThemeOutcome {
        if (!seasonal.getNightSettings().first().nightAware) return ThemeOutcome.NightAwareOff
        val settings = settingsRepository.getScheduleSettings()
        val mode = settingsRepository.getWallpaperMode()
        val screens = themeRepaintScreens(settings, mode)
        if (screens.isEmpty()) return themeRepaintSkip(settings, mode)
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
        return ThemeOutcome.Repainted(screens)
    }

    private companion object {
        const val TAG = "SeasonalThemeRepaint"
    }
}
