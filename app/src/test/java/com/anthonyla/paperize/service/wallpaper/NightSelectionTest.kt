package com.anthonyla.paperize.service.wallpaper

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.domain.model.GlareEntry
import com.anthonyla.paperize.domain.model.NightSettings
import com.anthonyla.paperize.domain.repository.SeasonalRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.testWallpaper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NightSelectionTest {
    private val album = "seasonal-christmas"
    private val glare = listOf(
        GlareEntry("snow", 0.62f), GlareEntry("tree", 0.03f), GlareEntry("wall", 0.85f),
        GlareEntry("lights", 0.08f), GlareEntry("legacy", null)
    ) + (0 until 5).map { GlareEntry("day$it", 0.5f + it / 100f) }
    private val night = MutableStateFlow(NightSettings())
    private val seasonal = mockk<SeasonalRepository> { every { getNightSettings() } returns night }
    private val wallpapers = mockk<WallpaperRepository> {
        coEvery { getOrderedGlare(any()) } returns glare
        coEvery { getCurrentWallpaperId(any(), any()) } returns null
        coEvery { getWallpaperById(any()) } answers { testWallpaper(firstArg(), album) }
    }
    private var darkMode = false
    private var now = Instant.parse("2026-12-24T12:00:00Z")
    private val clock = object : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant() = now
    }
    private val selection = NightSelection(seasonal, wallpapers, { darkMode }, clock, Random(5))

    private suspend fun candidates(albumId: String = album) =
        selection.candidates(albumId, ScreenType.HOME, shuffle = false)?.map { it.id }

    @Test fun `in light mode during the day the album is left to the normal rotation`() = runTest {
        assertNull(candidates())
        coVerify(exactly = 0) { wallpapers.getOrderedGlare(any()) }
    }

    @Test fun `dark mode at noon picks only night-friendly and unknown photos`() = runTest {
        darkMode = true
        assertEquals(listOf("tree", "lights", "legacy"), candidates())
    }

    @Test fun `the night window alone no longer picks night photos in light mode`() = runTest {
        now = Instant.parse("2026-12-24T23:30:00Z")
        assertNull(candidates())
    }

    @Test fun `with the window counting as night the clock picks night photos in light mode again`() = runTest {
        night.value = NightSettings(windowCountsAsNight = true)
        now = Instant.parse("2026-12-24T23:30:00Z")
        assertEquals(listOf("tree", "lights", "legacy"), candidates())
        now = Instant.parse("2026-12-24T12:00:00Z")
        assertNull(candidates())
    }

    @Test fun `the pool follows the theme both ways at the same hour`() = runTest {
        darkMode = true
        assertEquals(listOf("tree", "lights", "legacy"), candidates())
        darkMode = false
        assertNull(candidates())
        darkMode = true
        assertEquals(listOf("tree", "lights", "legacy"), candidates())
    }

    @Test fun `the night rotation moves on from the photo on screen`() = runTest {
        darkMode = true
        coEvery { wallpapers.getCurrentWallpaperId(album, ScreenType.HOME) } returns "lights"
        assertEquals(listOf("legacy", "tree", "lights"), candidates())
    }

    @Test fun `albums the user made are never filtered`() = runTest {
        darkMode = true
        assertNull(candidates("my-album"))
    }

    @Test fun `turning night-aware off restores the normal rotation at night`() = runTest {
        darkMode = true
        night.value = NightSettings(nightAware = false)
        assertNull(candidates())
    }

    @Test fun `adaptive brightness is skipped only for seasonal albums while the toggle is on`() = runTest {
        assertTrue(selection.keepsOriginalLook(album))
        assertFalse(selection.keepsOriginalLook("my-album"))
        assertFalse(selection.keepsOriginalLook(null))
        night.value = NightSettings(keepSeasonalUnaltered = false)
        assertFalse(selection.keepsOriginalLook(album))
    }
}
