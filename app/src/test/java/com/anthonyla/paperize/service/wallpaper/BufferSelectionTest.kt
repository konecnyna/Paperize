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
    private var dark = false
    private val album get() = seasonal.rule("christmas lights").albumId
    private val selection = BufferSelection(
        seasonal, wallpapers, CandidateDownloader(seasonal, unsplash, GlareMeter { glareByUri[it] }, clock),
        { dark }, SeasonalRefresh { refreshes++ }, clock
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
        dark = true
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

    @Test fun `the pool follows the theme both ways`() = runTest {
        offer(
            candidate("snow", color = "#F5F5F5", fetchedAt = 4),
            candidate("sky", color = "#E0E8F0", fetchedAt = 3),
            candidate("lights", color = "#120A05", fetchedAt = 2),
            candidate("candle", color = "#1A1008", fetchedAt = 1)
        )
        listOf("snow", "sky", "lights", "candle").forEach { onDisk(it) }

        dark = true
        assertEquals("w-lights", pick())
        seasonal.current[album to ScreenType.HOME] = "w-lights"
        dark = false
        assertEquals("w-snow", pick())
        seasonal.current[album to ScreenType.HOME] = "w-snow"
        dark = true
        assertEquals("w-candle", pick())
        assertEquals(0, unsplash.downloads)
    }

    @Test fun `in light mode the pick after a night photo skips night photos while a day photo is on disk`() = runTest {
        offer(
            candidate("lights", color = "#120A05", fetchedAt = 4),
            candidate("ember", color = "#100804", fetchedAt = 3),
            candidate("snow", color = "#F5F5F5", fetchedAt = 1, usedCount = 1, lastUsedAt = 50)
        )
        listOf("lights", "ember", "snow").forEach { onDisk(it) }
        seasonal.current[album to ScreenType.HOME] = "w-lights"

        assertEquals("w-snow", pick())
    }

    @Test fun `with no day photo on disk the pick after a night photo still uses the whole album`() = runTest {
        offer(candidate("lights", color = "#120A05", fetchedAt = 2), candidate("ember", color = "#100804", fetchedAt = 1))
        onDisk("lights")
        onDisk("ember")
        seasonal.current[album to ScreenType.HOME] = "w-lights"

        assertEquals("w-ember", pick())
    }

    @Test fun `in light mode after a day photo the whole album stays in play`() = runTest {
        offer(
            candidate("snow", color = "#F5F5F5", fetchedAt = 1),
            candidate("ember", color = "#100804", fetchedAt = 3),
            candidate("sky", color = "#E0E8F0", fetchedAt = 2)
        )
        listOf("snow", "ember", "sky").forEach { onDisk(it) }
        seasonal.current[album to ScreenType.HOME] = "w-snow"

        assertEquals("w-ember", pick())
    }

    @Test fun `a late evening in light mode stays on the day pool`() = runTest {
        now = Instant.parse("2026-12-24T22:00:00Z")
        offer(candidate("snow", color = "#F5F5F5", fetchedAt = 2), candidate("lights", color = "#120A05", fetchedAt = 1))
        onDisk("snow")
        onDisk("lights")

        assertEquals("w-snow", pick())
    }

    @Test fun `with the window counting as night a light-mode evening shows a night photo`() = runTest {
        seasonal.nightSettings = seasonal.nightSettings.copy(windowCountsAsNight = true)
        now = Instant.parse("2026-12-24T22:00:00Z")
        offer(candidate("snow", color = "#F5F5F5", fetchedAt = 2), candidate("lights", color = "#120A05", fetchedAt = 1))
        onDisk("snow")
        onDisk("lights")

        assertEquals("w-lights", pick())
    }

    @Test fun `an empty night pool downloads on demand, then falls back to disk when it cannot`() = runTest {
        atNight()
        offer(candidate("snow", color = "#F5F5F5"), candidate("lights", color = "#120A05"))
        onDisk("snow")
        assertEquals("w-lights", pick())
        assertEquals(listOf("lights"), unsplash.downloaded)

        offer(candidate("ember", color = "#100804"))
        seasonal.current[album to ScreenType.HOME] = "w-lights"
        unsplash.goOffline()
        assertEquals("w-snow", pick())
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
