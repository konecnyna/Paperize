package com.anthonyla.paperize.service.theme

import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.NightSettings
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.repository.SeasonalRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.service.wallpaper.LiveReload
import com.anthonyla.paperize.service.wallpaper.LiveWallpaperReload
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeLock
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeOutcome
import com.anthonyla.paperize.service.wallpaper.WallpaperController
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SeasonalThemeRepaintTest {
    private val seasonalAlbum = "seasonal-christmas"
    private var settings = ScheduleSettings(
        enableChanger = true, homeEnabled = true, lockEnabled = true,
        homeAlbumId = seasonalAlbum, lockAlbumId = seasonalAlbum
    )
    private var mode = WallpaperMode.STATIC
    private val night = MutableStateFlow(NightSettings())
    private val settingsRepository = mockk<SettingsRepository> {
        coEvery { getScheduleSettings() } answers { settings }
        coEvery { getWallpaperMode() } answers { mode }
    }
    private val seasonal = mockk<SeasonalRepository> { every { getNightSettings() } returns night }
    private val controller = mockk<WallpaperController> {
        coEvery { change(any(), any()) } returns WallpaperChangeOutcome(changed = true)
    }
    private val liveReload = LiveWallpaperReload()
    private val repaint = SeasonalThemeRepaint(settingsRepository, seasonal, WallpaperChangeLock(controller), liveReload)

    @Before fun setUp() {
        mockkStatic(Log::class)
        every { Log.i(any(), any()) } returns 0
    }

    @After fun tearDown() = unmockkStatic(Log::class)

    @Test fun `a theme repaint changes both static screens once and touches nothing else`() = runTest {
        assertEquals(ThemeOutcome.Repainted(setOf(ScreenType.BOTH)), repaint.repaint())
        coVerify(exactly = 1) { controller.change(ScreenType.BOTH, settings) }
        confirmVerified(controller)
    }

    @Test fun `a live wallpaper repaints without restarting its interval`() = runTest {
        mode = WallpaperMode.LIVE
        settings = settings.copy(liveAlbumId = seasonalAlbum)
        val reload = launch { assertEquals(LiveReload.THEME, liveReload.requests.first()) }
        runCurrent()
        assertEquals("repainted:LIVE", repaint.repaint().code)
        reload.join()
        coVerify(exactly = 0) { controller.change(any(), any()) }
    }

    @Test fun `albums the user made are not repainted and the skip names the album it saw`() = runTest {
        settings = settings.copy(homeAlbumId = "family", lockAlbumId = "family")
        assertEquals("skipped:no-seasonal-album:family", repaint.repaint().code)
        coVerify(exactly = 0) { controller.change(any(), any()) }
    }

    @Test fun `a live wallpaper on a user album names the live album it saw`() = runTest {
        mode = WallpaperMode.LIVE
        settings = settings.copy(liveAlbumId = "family")
        assertEquals(ThemeOutcome.NoSeasonalAlbum(listOf("family")), repaint.repaint())
    }

    @Test fun `no album on screen is a no seasonal album skip with none seen`() = runTest {
        mode = WallpaperMode.LIVE
        assertEquals("skipped:no-seasonal-album:none", repaint.repaint().code)
    }

    @Test fun `the changer off is its own skip`() = runTest {
        settings = settings.copy(enableChanger = false)
        assertEquals(ThemeOutcome.ChangerOff, repaint.repaint())
        coVerify(exactly = 0) { controller.change(any(), any()) }
    }

    @Test fun `dark wallpapers off is its own skip`() = runTest {
        night.value = NightSettings(nightAware = false)
        assertEquals(ThemeOutcome.NightAwareOff, repaint.repaint())
        coVerify(exactly = 0) { controller.change(any(), any()) }
    }

    @Test fun `only the seasonal screen repaints when home and lock show different albums`() {
        val split = settings.copy(lockAlbumId = "family")
        assertEquals(setOf(ScreenType.HOME), themeRepaintScreens(split, WallpaperMode.STATIC))
    }
}
