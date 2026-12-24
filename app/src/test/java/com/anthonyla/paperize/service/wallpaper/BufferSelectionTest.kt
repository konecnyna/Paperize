package com.anthonyla.paperize.service.wallpaper

import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.domain.model.UnsplashQuota
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.platform.SeasonalRefresh
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.domain.source.GlareMeter
import com.anthonyla.paperize.service.seasonal.CandidateDownloader
import com.anthonyla.paperize.testing.FakeUnsplash
import com.anthonyla.paperize.testing.InMemorySeasonal
import com.anthonyla.paperize.testing.StoredPhoto
import com.anthonyla.paperize.testing.candidate
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BufferSelectionTest {
    private val seasonal = InMemorySeasonal()
    private val unsplash = FakeUnsplash()
    private val wallpapers = mockk<WallpaperRepository>()
    private var now = Instant.parse("2026-12-24T12:00:00Z")
    private val clock = object : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant() = now
    }
    private val glareByUri = mutableMapOf<String, Float>()
    private var refreshes = 0
    private val album get() = seasonal.rule("christmas lights").albumId
    private val selection = BufferSelection(
        seasonal, wallpapers, CandidateDownloader(seasonal, unsplash, GlareMeter { glareByUri[it] }, clock),
        { false }, SeasonalRefresh { refreshes++ }, clock
    )

    @Before fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>(), any()) } returns 0
        seasonal.millis = { now.toEpochMilli() }
        coEvery { wallpapers.getCurrentWallpaperId(any(), any()) } answers {
            seasonal.current[firstArg<String>() to secondArg<ScreenType>()]
        }
        coEvery { wallpapers.getWallpaperById(any()) } answers {
            seasonal.photos.keys.firstNotNullOfOrNull { seasonal.wallpaper(it, firstArg()) }
        }
    }

    @After fun tearDown() = unmockkStatic(Log::class)

    private fun atNight() {
        now = Instant.parse("2026-12-24T22:00:00Z")
    }

    private fun onDisk(id: String, glare: Float? = null) {
        seasonal.photosOf(album) += StoredPhoto("w-$id", id, "content://test/$id", glare)
    }

    private fun offer(vararg candidates: com.anthonyla.paperize.domain.model.PhotoCandidate) {
        candidates.forEach { seasonal.candidatesOf(album)[it.unsplashId] = it.copy(albumId = album) }
    }

    private suspend fun pick(screen: ScreenType = ScreenType.HOME, readable: (Wallpaper) -> Boolean = { true }) =
        selection.pick(album, screen) { wallpaper -> wallpaper.takeIf(readable) }?.first?.id

    @Test fun `an album without candidates is left to the usual rotation`() = runTest {
        onDisk("legacy")
        assertNull(pick())
    }

    @Test fun `the least recently shown photo on disk comes next and is marked shown`() = runTest {
        offer(
            candidate("seen", usedCount = 1, lastUsedAt = 100),
            candidate("older", fetchedAt = 1),
            candidate("newer", fetchedAt = 2)
        )
        listOf("seen", "older", "newer").forEach { onDisk(it) }

        assertEquals("w-newer", pick())
        assertEquals(listOf("newer"), seasonal.shown)
        assertEquals(0, unsplash.downloads)
    }

    @Test fun `the photo already on this screen is not picked again`() = runTest {
        offer(candidate("a", fetchedAt = 2), candidate("b", fetchedAt = 1))
        onDisk("a")
        onDisk("b")
        seasonal.current[album to ScreenType.HOME] = "w-a"

        assertEquals("w-b", pick())
    }

    @Test fun `at night the darkest candidate by colour is downloaded on pick ahead of bright photos on disk`() = runTest {
        atNight()
        offer(candidate("snow", color = "#F5F5F5"), candidate("lights", color = "#120A05"))
        onDisk("snow")

        assertEquals("w-lights", pick())
        assertEquals(listOf("lights"), unsplash.downloaded)
        assertEquals(1, unsplash.pings)
    }

    @Test fun `a dark-looking photo that measures glaring is kept for the day and the next one shown`() = runTest {
        atNight()
        offer(candidate("flash", color = "#101010"), candidate("candle", color = "#202020"))
        glareByUri["content://test/$album/flash.jpg"] = 0.7f
        glareByUri["content://test/$album/candle.jpg"] = 0.05f

        assertEquals("w-candle", pick())
        assertTrue(seasonal.photosOf(album).any { it.unsplashId == "flash" })
        assertEquals(0.7f, seasonal.candidatesOf(album).getValue("flash").glare)
    }

    @Test fun `offline at night a photo already on disk is still shown`() = runTest {
        atNight()
        unsplash.goOffline()
        offer(candidate("snow", color = "#F5F5F5"), candidate("lights", color = "#120A05"))
        onDisk("snow")

        assertEquals("w-snow", pick())
    }

    @Test fun `with the hourly quota spent nothing is downloaded and rotation goes on from disk`() = runTest {
        atNight()
        seasonal.quota = UnsplashQuota(0, now.toEpochMilli())
        offer(candidate("snow", color = "#F5F5F5"), candidate("lights", color = "#120A05"))
        onDisk("snow")

        assertEquals("w-snow", pick())
        assertEquals(0, unsplash.calls)
        assertEquals(0, unsplash.downloads)
    }

    @Test fun `an unreadable photo is skipped for the next one`() = runTest {
        offer(candidate("broken", fetchedAt = 2), candidate("fine", fetchedAt = 1))
        onDisk("broken")
        onDisk("fine")

        assertEquals("w-fine", pick { it.id != "w-broken" })
    }

    @Test fun `a shown seasonal photo asks for a background refill, other albums do not`() {
        selection.onShown(album)
        selection.onShown("family")
        assertEquals(1, refreshes)
    }
}
