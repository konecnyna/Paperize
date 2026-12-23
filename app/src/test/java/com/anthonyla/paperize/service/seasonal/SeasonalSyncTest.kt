package com.anthonyla.paperize.service.seasonal

import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.PhotoCredit
import com.anthonyla.paperize.domain.model.SavedPhoto
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.SeasonalOutcome
import com.anthonyla.paperize.domain.model.SeasonalRule
import com.anthonyla.paperize.domain.model.SeasonalStatus
import com.anthonyla.paperize.domain.model.defaultSeasonalRules
import com.anthonyla.paperize.domain.repository.SeasonalRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.source.UnsplashHttpException
import com.anthonyla.paperize.domain.source.UnsplashPhoto
import com.anthonyla.paperize.domain.source.UnsplashSearch
import com.anthonyla.paperize.domain.source.UnsplashSource
import com.anthonyla.paperize.domain.platform.RotationScheduler
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeLock
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeOutcome
import com.anthonyla.paperize.service.wallpaper.WallpaperController
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SeasonalSyncTest {
    private val seasonal = FakeSeasonalRepository()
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
    private val sync = SeasonalSync(
        seasonal, unsplash, coordinator, settingsRepository, WallpaperChangeLock(controller), scheduler, clock
    )
    private val winterAlbum get() = seasonal.rule("snowy winter landscape").albumId
    private val newYearAlbum get() = seasonal.rule("new year fireworks").albumId

    @Before fun setUp() {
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

    @Test fun `without a key nothing is fetched and the current album keeps showing`() = runTest {
        seasonal.key = null
        seasonal.photos[winterAlbum] = 5

        assertNull(sync.sync(force = false))

        assertEquals(0, unsplash.searches)
        assertEquals(SeasonalOutcome.NO_KEY, seasonal.status?.outcome)
        coVerify(exactly = 0) { coordinator.followSeason(any()) }
        coVerify(exactly = 0) { controller.change(any(), any()) }
    }

    @Test fun `offline the screens stay put and the failure is reported once`() = runTest {
        seasonal.photos[winterAlbum] = 5
        unsplash.failure = IOException("offline")

        assertEquals(SeasonalOutcome.NETWORK_ERROR, sync.sync(force = true)?.outcome)
        assertNull(sync.sync(force = true))

        assertEquals(SeasonalOutcome.NETWORK_ERROR, seasonal.status?.outcome)
        coVerify(exactly = 0) { coordinator.followSeason(any()) }
    }

    @Test fun `an album downloaded in advance switches the screens with no network`() = runTest {
        seasonal.photos[newYearAlbum] = 30
        seasonal.photos[winterAlbum] = 30
        unsplash.failure = IOException("offline")

        sync.sync(force = false)

        assertEquals(0, unsplash.searches)
        coVerify { coordinator.followSeason(newYearAlbum) }
        coVerify { controller.change(ScreenType.BOTH, any()) }
    }

    @Test fun `one search fills the album, pinging once per photo kept, within the hourly budget`() = runTest {
        seasonal.photos[winterAlbum] = 5
        seasonal.knownIds[newYearAlbum] = setOf("p0")
        unsplash.results = (0 until 30).map { photo("p$it") }
        unsplash.remaining = 12

        sync.sync(force = false)

        assertEquals(1, unsplash.searches)
        val saved = seasonal.added.getValue(newYearAlbum)
        assertEquals((1..12).map { "p$it" }, saved.map { it.credit.unsplashId })
        assertEquals(saved.size, unsplash.pings)
        coVerify { coordinator.followSeason(newYearAlbum) }
    }

    @Test fun `a sync cancelled mid-download keeps the photos it already fetched`() = runTest {
        seasonal.photos[winterAlbum] = 5
        unsplash.results = (0 until 5).map { photo("p$it") }
        unsplash.cancelAtDownload = 3

        assertTrue(runCatching { sync.sync(force = false) }.exceptionOrNull() is CancellationException)

        assertEquals(listOf("p0", "p1"), seasonal.added.getValue(newYearAlbum).map { it.credit.unsplashId })
    }

    @Test fun `an album that already holds photos is never searched again`() = runTest {
        seasonal.photos[newYearAlbum] = 3
        seasonal.photos[winterAlbum] = 5

        sync.sync(force = true)

        assertEquals(0, unsplash.searches)
    }

    @Test fun `a failed search waits six hours unless forced`() = runTest {
        seasonal.photos[winterAlbum] = 5
        unsplash.failure = UnsplashHttpException(401, rateLimited = false)

        sync.sync(force = false)
        now = now.plusSeconds(TimeUnit.HOURS.toSeconds(1))
        sync.sync(force = false)
        assertEquals(1, unsplash.searches)
        assertEquals(SeasonalStatus(SeasonalOutcome.HTTP_ERROR, "new year fireworks", 401, seasonal.status!!.at), seasonal.status)

        sync.sync(force = true)
        assertEquals(2, unsplash.searches)
    }

    @Test fun `albums of rules that ended over a week ago are pruned unless a screen shows them`() = runTest {
        now = Instant.parse("2027-01-02T12:00:00Z")
        val christmas = seasonal.rule("christmas lights").albumId
        val autumn = seasonal.rule("autumn foliage").albumId
        seasonal.photos[winterAlbum] = 5
        seasonal.photos[christmas] = 5
        seasonal.photos[autumn] = 5
        seasonal.albums += listOf(christmas, autumn, winterAlbum, "seasonal-deleted-rule")

        sync.sync(force = false)

        assertEquals(listOf(christmas, winterAlbum), seasonal.albums)
        assertTrue("seasonal-deleted-rule" in seasonal.deleted)
    }

    private fun photo(id: String) = UnsplashPhoto(id, "https://images/$id", "https://api/$id", "Ana", "https://u/ana", "https://u/$id")
}

private class FakeUnsplash : UnsplashSource {
    var results: List<UnsplashPhoto> = listOf(
        UnsplashPhoto("x", "https://images/x", "https://api/x", "Ana", "https://u/ana", "https://u/x")
    )
    var remaining: Int? = null
    var failure: Exception? = null
    var searches = 0
    var pings = 0
    var cancelAtDownload = Int.MAX_VALUE
    private var downloads = 0

    override suspend fun searchPortrait(key: String, query: String, perPage: Int): UnsplashSearch {
        searches++
        failure?.let { throw it }
        return UnsplashSearch(results.take(perPage), remaining)
    }

    override suspend fun download(url: String, target: File) {
        if (++downloads == cancelAtDownload) throw CancellationException("worker stopped")
    }

    override suspend fun trackDownload(key: String, downloadLocation: String) {
        pings++
    }
}

private class FakeSeasonalRepository : SeasonalRepository {
    private var nextId = 0
    val rules = defaultSeasonalRules { "r${nextId++}" }
    var key: String? = "key"
    var status: SeasonalStatus? = null
    val photos = mutableMapOf<String, Int>()
    val knownIds = mutableMapOf<String, Set<String>>()
    val added = mutableMapOf<String, List<SavedPhoto>>()
    val albums = mutableListOf<String>()
    val deleted = mutableListOf<String>()
    private val lastSearch = mutableMapOf<String, Long>()
    private val statusFlow = MutableStateFlow<SeasonalStatus?>(null)

    fun rule(query: String) = rules.first { it.query == query }

    override fun getRules(): Flow<List<SeasonalRule>> = flowOf(rules)
    override suspend fun seedDefaultRulesOnce() = Unit
    override suspend fun saveRule(rule: SeasonalRule) = Unit
    override suspend fun deleteRule(id: String) = Unit
    override suspend fun replaceRules(rules: List<SeasonalRule>) = Unit
    override fun getCredit(wallpaperId: String): Flow<PhotoCredit?> = flowOf(null)
    override fun getUserKey(): Flow<String?> = flowOf(key)
    override suspend fun setUserKey(key: String?) = Unit
    override suspend fun getEffectiveKey(): String? = key
    override fun getStatus(): Flow<SeasonalStatus?> = statusFlow
    override suspend fun setStatus(status: SeasonalStatus) {
        this.status = status
        statusFlow.value = status
    }
    override suspend fun getLastSearchAt(albumId: String): Long = lastSearch[albumId] ?: 0L
    override suspend fun setLastSearchAt(albumId: String, at: Long) {
        lastSearch[albumId] = at
    }
    override suspend fun countPhotos(albumId: String): Int = photos[albumId] ?: 0
    override suspend fun getUnsplashIds(albumId: String): Set<String> = knownIds[albumId].orEmpty()
    override suspend fun getSeasonalAlbumIds(): List<String> = albums.toList()
    override fun photoFile(albumId: String, unsplashId: String) = File("$albumId/$unsplashId.jpg")
    override fun photoUri(file: File) = "content://test/${file.path}"
    override suspend fun addPhotos(rule: SeasonalRule, photos: List<SavedPhoto>) {
        added[rule.albumId] = photos
        this.photos[rule.albumId] = countPhotos(rule.albumId) + photos.size
    }
    override suspend fun deleteAlbum(albumId: String) {
        albums.remove(albumId)
        deleted += albumId
    }
}
