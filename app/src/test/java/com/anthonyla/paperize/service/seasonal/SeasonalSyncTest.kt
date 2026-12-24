package com.anthonyla.paperize.service.seasonal

import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.stockOf
import com.anthonyla.paperize.domain.model.pendingCandidates
import com.anthonyla.paperize.domain.model.passesNight
import com.anthonyla.paperize.domain.model.PoolStock
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.SeasonalOutcome
import com.anthonyla.paperize.domain.model.SeasonalStatus
import com.anthonyla.paperize.domain.model.UnsplashQuota
import com.anthonyla.paperize.domain.platform.RotationScheduler
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.source.GlareMeter
import com.anthonyla.paperize.domain.source.UnsplashHttpException
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeLock
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeOutcome
import com.anthonyla.paperize.service.wallpaper.WallpaperController
import com.anthonyla.paperize.testing.FakeUnsplash
import com.anthonyla.paperize.testing.InMemorySeasonal
import com.anthonyla.paperize.testing.StoredPhoto
import com.anthonyla.paperize.testing.unsplashPhoto
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SeasonalSyncTest {
    private val seasonal = InMemorySeasonal()
    private val unsplash = FakeUnsplash()
    private val coordinator = mockk<SettingsCoordinator>()
    private val settingsRepository = mockk<SettingsRepository>()
    private val controller = mockk<WallpaperController>()
    private val scheduler = mockk<RotationScheduler>(relaxed = true)
    private var now = Instant.parse("2026-12-31T00:30:00Z")
    private val clock = object : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant() = now
    }
    private val glareByUri = mutableMapOf<String, Float>()
    private val sync = SeasonalSync(
        seasonal, unsplash, coordinator, settingsRepository, WallpaperChangeLock(controller), scheduler, clock,
        GlareMeter { glareByUri[it] }
    )
    private val winterAlbum get() = seasonal.rule("snowy winter landscape").albumId
    private val newYearAlbum get() = seasonal.rule("new year fireworks").albumId

    @Before fun setUp() {
        seasonal.millis = { now.toEpochMilli() }
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0
        every { settingsRepository.getScheduleSettingsFlow() } returns flowOf(ScheduleSettings())
        coEvery { settingsRepository.getScheduleSettings() } answers {
            ScheduleSettings(homeEnabled = true, lockEnabled = true, homeAlbumId = winterAlbum, lockAlbumId = winterAlbum)
        }
        coEvery { settingsRepository.getWallpaperMode() } returns WallpaperMode.STATIC
        coEvery { coordinator.followSeason(any()) } returns setOf(ScreenType.BOTH)
        coEvery { controller.change(any(), any()) } returns WallpaperChangeOutcome(changed = true)
    }

    @After fun tearDown() = unmockkStatic(Log::class)

    private fun later(hours: Long) {
        now = now.plusSeconds(TimeUnit.HOURS.toSeconds(hours))
    }

    private fun show(albumId: String, unsplashId: String) {
        seasonal.current[albumId to ScreenType.HOME] = "w-$unsplashId"
        seasonal.candidatesOf(albumId).computeIfPresent(unsplashId) { _, it ->
            it.copy(usedCount = it.usedCount + 1, lastUsedAt = now.toEpochMilli())
        }
    }

    @Test fun `without a key nothing is fetched and the current album keeps showing`() = runTest {
        seasonal.key = null
        seasonal.seedLegacy(newYearAlbum, 5)

        assertNull(sync.sync(force = false))

        assertEquals(0, unsplash.calls)
        assertEquals(SeasonalOutcome.READY, seasonal.status?.outcome)
    }

    @Test fun `a new album downloads only the buffer, not the whole search`() = runTest {
        sync.sync(force = false)

        assertEquals(1, unsplash.searches)
        assertEquals(4, seasonal.countPhotos(newYearAlbum))
        assertEquals(30, seasonal.candidatesOf(newYearAlbum).size)
        assertEquals(4, unsplash.pings)
        coVerify { coordinator.followSeason(newYearAlbum) }
    }

    @Test fun `the daily search asks for the latest photos on a rotating page`() = runTest {
        sync.sync(force = false)
        later(24)
        sync.sync(force = false)

        val newYearPages = unsplash.pages.filterIndexed { i, _ -> unsplash.queries[i] == "new year fireworks" }
        assertTrue(unsplash.latest.all { it })
        assertEquals(2, newYearPages.toSet().size)
        assertTrue(unsplash.pages.all { it in 1..3 })
    }

    @Test fun `each album is searched at most once per local calendar day`() = runTest {
        repeat(23) {
            sync.sync(force = true)
            later(1)
        }
        assertEquals(1, unsplash.searches)

        later(1)
        sync.sync(force = false)
        assertEquals(2, unsplash.queries.count { it == "new year fireworks" })
    }

    @Test fun `the buffer refills after every show so it never drops below four`() = runTest {
        sync.sync(force = false)
        val order = seasonal.photosOf(newYearAlbum).map { it.unsplashId!! }
        assertEquals(4, seasonal.pendingCount(newYearAlbum))

        val pendingAfterEachShow = order.take(3).map { id ->
            show(newYearAlbum, id)
            sync.sync(force = false)
            seasonal.pendingCount(newYearAlbum)
        }

        assertEquals(listOf(4, 4, 4), pendingAfterEachShow)
        assertEquals(4 + 3, unsplash.pings)
    }

    @Test fun `refill and trim keep two day and two night photos waiting through every show`() = runTest {
        unsplash.results = (0 until 15).map { unsplashPhoto("day$it", color = "#F0F0F0") } +
            (0 until 15).map { unsplashPhoto("night$it", color = "#101010") }
        sync.sync(force = false)

        repeat(4) { round ->
            val buffer = seasonal.getBuffer(newYearAlbum)
            val waiting = buffer.pendingCandidates()
            assertEquals("round $round", PoolStock(day = 2, night = 2), stockOf(waiting))
            val next = waiting.first { it.passesNight() == (round % 2 == 0) }
            show(newYearAlbum, next.unsplashId)
            sync.sync(force = false)
        }
    }

    @Test fun `the disk holds the buffer plus the photo on screen`() = runTest {
        sync.sync(force = false)
        seasonal.photosOf(newYearAlbum).map { it.unsplashId!! }.take(3).forEach {
            show(newYearAlbum, it)
            sync.sync(force = false)
        }
        assertEquals(4 + 1, seasonal.countPhotos(newYearAlbum))
        assertTrue(seasonal.removedFiles.isNotEmpty())
    }

    @Test fun `a low hourly quota skips the refresh and keeps the photos on disk`() = runTest {
        seasonal.seedLegacy(newYearAlbum, 3)
        seasonal.quota = UnsplashQuota(remaining = 4, at = now.toEpochMilli())

        assertNull(sync.sync(force = true))

        assertEquals(0, unsplash.calls)
        assertEquals(3, seasonal.countPhotos(newYearAlbum))
        assertEquals(SeasonalOutcome.READY, seasonal.status?.outcome)
    }

    @Test fun `a quota reading older than an hour no longer blocks the refresh`() = runTest {
        seasonal.quota = UnsplashQuota(remaining = 0, at = now.toEpochMilli())
        sync.sync(force = false)
        assertEquals(0, unsplash.calls)

        later(2)
        sync.sync(force = false)
        assertEquals(1, unsplash.searches)
    }

    @Test fun `the remaining quota is tracked from the search and every ping`() = runTest {
        unsplash.remaining = 40
        sync.sync(force = false)
        assertEquals(40 - 1 - 4, seasonal.quota?.remaining)
    }

    @Test fun `a failed refresh never fails an album that already has photos`() = runTest {
        seasonal.seedLegacy(newYearAlbum, 5)
        unsplash.goOffline()

        assertNull(sync.sync(force = true))

        assertEquals(SeasonalOutcome.READY, seasonal.status?.outcome)
        assertEquals(5, seasonal.countPhotos(newYearAlbum))
        coVerify { coordinator.followSeason(newYearAlbum) }
    }

    @Test fun `offline an empty album reports the failure once`() = runTest {
        unsplash.goOffline()

        assertEquals(SeasonalOutcome.NETWORK_ERROR, sync.sync(force = true)?.outcome)
        assertNull(sync.sync(force = true))
        coVerify(exactly = 0) { coordinator.followSeason(any()) }
    }

    @Test fun `a failed search waits six hours unless forced`() = runTest {
        unsplash.failure = UnsplashHttpException(401, rateLimited = false)

        sync.sync(force = false)
        later(1)
        sync.sync(force = false)
        assertEquals(1, unsplash.searches)
        assertEquals(SeasonalStatus(SeasonalOutcome.HTTP_ERROR, "new year fireworks", 401, seasonal.status!!.at), seasonal.status)

        sync.sync(force = true)
        assertEquals(2, unsplash.searches)
    }

    @Test fun `a sync cancelled mid-download keeps the photos it already fetched`() = runTest {
        unsplash.cancelAtDownload = 3

        assertTrue(runCatching { sync.sync(force = false) }.exceptionOrNull() is CancellationException)

        assertEquals(2, seasonal.countPhotos(newYearAlbum))
    }

    @Test fun `downloaded photos keep the glare measured from the saved file, on the photo and the candidate`() = runTest {
        unsplash.results = listOf(unsplashPhoto("dark"), unsplashPhoto("bright"))
        glareByUri["content://test/$newYearAlbum/dark.jpg"] = 0.04f
        glareByUri["content://test/$newYearAlbum/bright.jpg"] = 0.62f

        sync.sync(force = false)

        assertEquals(setOf(0.04f, 0.62f), seasonal.added.getValue(newYearAlbum).map { it.glare }.toSet())
        assertEquals(0.04f, seasonal.candidatesOf(newYearAlbum).getValue("dark").glare)
    }

    @Test fun `an album saved before the buffer is trimmed once it has candidates, keeping the photo on screen`() = runTest {
        seasonal.seedLegacy(newYearAlbum, 30)
        seasonal.current[newYearAlbum to ScreenType.HOME] = "legacy-7"

        sync.sync(force = false)

        val left = seasonal.photosOf(newYearAlbum).map { it.wallpaperId }
        assertTrue("legacy-7" in left)
        assertEquals(1 + 4, left.size)
    }

    @Test fun `photos saved before glare existed are measured on the next sync`() = runTest {
        seasonal.key = null
        seasonal.photosOf(newYearAlbum) += StoredPhoto("old", "old", "content://old", null)
        seasonal.photosOf(newYearAlbum) += StoredPhoto("broken", "broken", "content://broken", null)
        glareByUri["content://old"] = 0.12f

        sync.sync(force = false)

        assertEquals(mapOf("old" to 0.12f), seasonal.measured)
    }

    @Test fun `albums of rules that ended over a week ago are pruned unless a screen shows them`() = runTest {
        now = Instant.parse("2027-01-02T12:00:00Z")
        val christmas = seasonal.rule("christmas lights").albumId
        val autumn = seasonal.rule("autumn foliage").albumId
        seasonal.seedLegacy(winterAlbum, 5)
        seasonal.albums += listOf(christmas, autumn, winterAlbum, "seasonal-deleted-rule")
        coEvery { settingsRepository.getScheduleSettings() } returns
            ScheduleSettings(homeEnabled = true, homeAlbumId = christmas)

        sync.sync(force = false)

        assertEquals(listOf(christmas, winterAlbum), seasonal.albums)
        assertTrue("seasonal-deleted-rule" in seasonal.deleted)
    }

    @Test fun `a week of two changes a day costs one search and about two pings a day`() = runTest {
        now = Instant.parse("2027-01-05T00:30:00Z")
        val perDay = mutableListOf<Int>()
        sync.sync(force = false)
        val setup = unsplash.calls
        repeat(7) { day ->
            val before = unsplash.calls
            listOf(7L, 14L).forEach { hours ->
                later(hours)
                val next = seasonal.getBuffer(winterAlbum).pending.first().unsplashId!!
                show(winterAlbum, next)
                sync.sync(force = false)
            }
            later(3)
            sync.sync(force = false)
            if (day > 0) perDay += unsplash.calls - before
        }
        println("two-slot day calls (search + pings): setup=$setup, per day=$perDay")
        assertTrue(perDay.all { it in 1..4 })
        assertEquals(2.0 + 1.0, perDay.average(), 0.5)
    }
}
