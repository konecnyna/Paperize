package com.anthonyla.paperize.service.worker

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.Operation
import androidx.work.WorkManager
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.RotationCadence
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.platform.ScheduleUpdate
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class WallpaperSchedulerTest {
    private val context = mockk<Context>()
    private val workManager = mockk<WorkManager>()
    private val operation = mockk<Operation>()
    private val enqueued = mutableListOf<Pair<String, ExistingPeriodicWorkPolicy>>()
    private val cancelled = mutableListOf<String>()
    private val oneTime = mutableListOf<Pair<String, ExistingWorkPolicy>>()
    private val requests = mutableListOf<OneTimeWorkRequest>()
    private val slots = ScreenType.entries.map { WORK_NAME_SLOT_PREFIX + it.name.lowercase() }.toSet()
    private val seasonalHome = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "seasonal-x")
    private lateinit var scheduler: WallpaperScheduler

    @Before
    fun setUp() {
        mockkObject(WorkManager.Companion)
        every { WorkManager.getInstance(context) } returns workManager
        every { workManager.enqueueUniquePeriodicWork(any(), any(), any()) } answers {
            enqueued += firstArg<String>() to secondArg<ExistingPeriodicWorkPolicy>()
            operation
        }
        every { workManager.enqueueUniqueWork(any(), any(), any<OneTimeWorkRequest>()) } answers {
            oneTime += firstArg<String>() to secondArg<ExistingWorkPolicy>()
            requests += thirdArg<OneTimeWorkRequest>()
            operation
        }
        every { workManager.cancelUniqueWork(any()) } answers {
            cancelled += firstArg<String>()
            operation
        }
        scheduler = WallpaperScheduler(context)
    }

    @After
    fun tearDown() = unmockkAll()

    @Test
    fun `a screen without an album leaves the other screen on its own schedule`() {
        scheduler.updateSchedules(
            ScheduleSettings(
                enableChanger = true, separateSchedules = true, homeEnabled = true, lockEnabled = true, lockAlbumId = "lock",
                homeIntervalMinutes = 30, lockIntervalMinutes = 90
            ),
            WallpaperMode.STATIC
        )
        assertEquals(listOf(WORK_NAME_LOCK, WORK_NAME_REFRESH), enqueued.map { it.first })
        assertEquals(setOf(WORK_NAME_HOME, WORK_NAME_BOTH, WORK_NAME_LIVE) + slots, cancelled.toSet())
    }

    @Test
    fun `no selected album cancels every schedule including refresh`() {
        scheduler.updateSchedules(
            ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true),
            WallpaperMode.STATIC
        )
        assertTrue(enqueued.isEmpty())
        assertEquals(setOf(WORK_NAME_HOME, WORK_NAME_LOCK, WORK_NAME_BOTH,
            WORK_NAME_LIVE, WORK_NAME_REFRESH) + slots, cancelled.toSet())
    }

    @Test
    fun `short live intervals cancel static jobs and keep only library refresh`() {
        scheduler.updateSchedules(
            ScheduleSettings(enableChanger = true, liveAlbumId = "live", liveIntervalMinutes = 1),
            WallpaperMode.LIVE, ScheduleUpdate.Resume
        )
        assertEquals(WORK_NAME_REFRESH, enqueued.single().first)
        assertEquals(ExistingPeriodicWorkPolicy.KEEP, enqueued.single().second)
        assertEquals(setOf(WORK_NAME_HOME, WORK_NAME_LOCK, WORK_NAME_BOTH,
            WORK_NAME_LIVE) + slots, cancelled.toSet())
    }

    @Test
    fun `a new job waits a full interval unless asked to run now`() {
        assertEquals(0L, ScheduleUpdate.ChangerToggled.initialDelayMinutes(60))
        assertEquals(60L, ScheduleUpdate.Resume.initialDelayMinutes(60))
        assertEquals(60L, ScheduleUpdate.Edit().initialDelayMinutes(60))
    }

    @Test
    fun `names and input stored in already scheduled work keep their values`() {
        val screens = mapOf(
            ScreenType.HOME to "HOME", ScreenType.LOCK to "LOCK",
            ScreenType.BOTH to "BOTH", ScreenType.LIVE to "LIVE"
        )
        for ((screen, value) in screens) {
            scheduler.scheduleWallpaperChange(screen, 60)
            assertEquals("wallpaper_change_${value.lowercase()}", enqueued.last().first)
            assertEquals(value, WallpaperChangeWorker.inputFor(screen).getString("screen_type"))
        }
        scheduler.refreshAlbumsNow()
        assertEquals("album_refresh", WORK_NAME_REFRESH)
        assertEquals("album_refresh_on_foreground", oneTime.single().first)
    }

    @Test
    fun `an edit updates scheduled work in place and opening the app keeps it`() {
        val settings = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        scheduler.updateSchedules(settings, WallpaperMode.STATIC)
        assertEquals(setOf(ExistingPeriodicWorkPolicy.UPDATE), enqueued.map { it.second }.toSet())
        enqueued.clear()
        scheduler.updateSchedules(settings, WallpaperMode.STATIC, ScheduleUpdate.Resume)
        assertEquals(setOf(ExistingPeriodicWorkPolicy.KEEP), enqueued.map { it.second }.toSet())
    }

    @Test
    fun `returning to the app again joins the album scan already queued`() {
        scheduler.refreshAlbumsNow()
        assertEquals(ExistingWorkPolicy.KEEP, oneTime.single().second)
    }

    @Test
    fun `a seasonal screen on two changes a day gets one change at the next slot and no interval job`() {
        scheduler.updateSchedules(seasonalHome, WallpaperMode.STATIC)

        assertEquals(listOf(WORK_NAME_REFRESH), enqueued.map { it.first })
        assertEquals(listOf("wallpaper_slot_home" to ExistingWorkPolicy.REPLACE), oneTime)
        assertTrue(WORK_NAME_HOME in cancelled)
        val spec = requests.single().workSpec
        assertTrue(spec.input.getBoolean("slot", false))
        assertTrue(spec.initialDelay in 1..TimeUnit.HOURS.toMillis(14))
    }

    @Test
    fun `opening the app keeps the pending slot instead of restarting it`() {
        scheduler.updateSchedules(seasonalHome, WallpaperMode.STATIC, ScheduleUpdate.Resume)
        assertEquals(ExistingWorkPolicy.KEEP, oneTime.single().second)
    }

    @Test
    fun `a manual change re-plans the slot and the worker chains the next one after itself`() {
        scheduler.resetAfterManualChange(ScreenType.HOME, seasonalHome, WallpaperMode.STATIC)
        scheduler.scheduleNextSlot(ScreenType.HOME, seasonalHome)

        assertEquals(
            listOf(
                "wallpaper_slot_home" to ExistingWorkPolicy.REPLACE,
                "wallpaper_slot_home" to ExistingWorkPolicy.APPEND_OR_REPLACE
            ),
            oneTime
        )
        assertTrue(enqueued.isEmpty())
    }

    @Test
    fun `interval cadence keeps seasonal albums and other albums on the periodic job`() {
        scheduler.updateSchedules(seasonalHome.copy(seasonalCadence = RotationCadence.INTERVAL), WallpaperMode.STATIC)
        scheduler.updateSchedules(seasonalHome.copy(homeAlbumId = "family"), WallpaperMode.STATIC)

        assertEquals(listOf(WORK_NAME_HOME, WORK_NAME_REFRESH, WORK_NAME_HOME, WORK_NAME_REFRESH), enqueued.map { it.first })
        assertTrue(oneTime.isEmpty())
        assertTrue("wallpaper_slot_home" in cancelled)
    }
}
