package com.anthonyla.paperize.domain.usecase

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.RotationCadence
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.platform.RotationScheduler
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class FollowSeasonTest {
    private val settingsRepository = mockk<SettingsRepository>()
    private val scheduler = mockk<RotationScheduler>(relaxed = true)
    private val coordinator = SettingsCoordinator(settingsRepository, mockk(), mockk(), scheduler, mockk())
    private var stored = ScheduleSettings()

    private fun given(settings: ScheduleSettings, mode: WallpaperMode = WallpaperMode.STATIC) {
        stored = settings
        coEvery { settingsRepository.getWallpaperMode() } returns mode
        coEvery { settingsRepository.getScheduleSettings() } answers { stored }
        coEvery { settingsRepository.updateScheduleSettings(any<(ScheduleSettings) -> ScheduleSettings>()) } answers {
            stored = firstArg<(ScheduleSettings) -> ScheduleSettings>()(stored)
            stored
        }
    }

    @Test fun `screens on a seasonal album move together to the new season`() = runTest {
        given(ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true,
            homeAlbumId = "seasonal-winter", lockAlbumId = "seasonal-winter", seasonalCadence = RotationCadence.INTERVAL))

        assertEquals(setOf(ScreenType.BOTH), coordinator.followSeason("seasonal-newyear"))

        assertEquals("seasonal-newyear", stored.homeAlbumId)
        assertEquals("seasonal-newyear", stored.lockAlbumId)
        coVerify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
    }

    @Test fun `a screen the user put on their own album is left alone`() = runTest {
        given(ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true,
            homeAlbumId = "seasonal-winter", lockAlbumId = "family", seasonalCadence = RotationCadence.INTERVAL))

        assertEquals(setOf(ScreenType.HOME), coordinator.followSeason("seasonal-newyear"))

        assertEquals("seasonal-newyear", stored.homeAlbumId)
        assertEquals("family", stored.lockAlbumId)
    }

    @Test fun `a paused changer switches the album without changing the wallpaper`() = runTest {
        given(ScheduleSettings(enableChanger = false, liveAlbumId = "seasonal-winter"), WallpaperMode.LIVE)

        assertEquals(emptySet<ScreenType>(), coordinator.followSeason("seasonal-newyear"))

        assertEquals("seasonal-newyear", stored.liveAlbumId)
    }

    @Test fun `on two changes a day the screens switch album but wait for the next slot to change`() = runTest {
        given(ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true,
            homeAlbumId = "seasonal-winter", lockAlbumId = "seasonal-winter"))

        assertEquals(emptySet<ScreenType>(), coordinator.followSeason("seasonal-newyear"))

        assertEquals("seasonal-newyear", stored.homeAlbumId)
        coVerify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
    }
}
