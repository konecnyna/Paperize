package com.anthonyla.paperize.domain.usecase

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.DailyPair
import com.anthonyla.paperize.domain.model.SEASONAL_ALBUM_PREFIX
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.platform.RotationScheduler
import com.anthonyla.paperize.domain.platform.ScheduleUpdate
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import io.mockk.Called
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.LocalTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsCoordinatorTest {
    private val settings = mockk<SettingsRepository>()
    private val scheduler = mockk<RotationScheduler>(relaxed = true)
    private val albums = mockk<AlbumRepository>(relaxed = true)
    private val actions = mockk<WallpaperActions>(relaxed = true)
    private val wallpapers = mockk<WallpaperRepository>(relaxed = true)
    private var mode = WallpaperMode.STATIC
    private val history = mutableListOf<ScheduleSettings>()
    private val stored get() = history.last()
    private val coordinator = SettingsCoordinator(settings, wallpapers, albums, scheduler, actions)

    @Before fun setUp() {
        coEvery { settings.getWallpaperMode() } answers { mode }
        coEvery { settings.getScheduleSettings() } answers { stored }
        coEvery { settings.updateScheduleSettings(any()) } answers {
            history += firstArg<(ScheduleSettings) -> ScheduleSettings>()(stored)
            stored
        }
        coEvery { settings.clearAllSettings() } answers { history += ScheduleSettings() }
        coEvery { settings.switchWallpaperMode(any(), any()) } answers {
            mode = firstArg()
            history += secondArg<(ScheduleSettings) -> ScheduleSettings>()(stored)
            stored
        }
    }

    @Test fun `deselecting the last album stops rotation in the same edit`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "home", lockAlbumId = "lock")
        coordinator.selectAlbum(ScreenType.LOCK, null)
        assertTrue(stored.isRotating(mode))

        coordinator.selectAlbum(ScreenType.HOME, null)
        assertEquals(ScheduleSettings(homeEnabled = true, lockEnabled = true), stored)
        assertTrue(history.none { it.enableChanger && it.activeScreens(mode).isEmpty() })
        verify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
    }

    @Test fun `turning off the only screen with an album stops rotation for good`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "a")
        coordinator.updateScheduleSettings { it.copy(homeEnabled = false) }
        assertEquals(ScheduleSettings(lockEnabled = true), stored)
        verify { scheduler.updateSchedules(stored, mode) }

        coordinator.selectAlbum(ScreenType.LOCK, "b")
        assertFalse(stored.isRotating(mode))
        verify(exactly = 0) { actions.change(any()) }
    }

    @Test fun `an edit restarts the countdowns of exactly the screens whose interval it changes`() = runTest {
        val separate = ScheduleSettings(
            enableChanger = true, separateSchedules = true, homeEnabled = true, lockEnabled = true,
            homeAlbumId = "a", lockAlbumId = "b", homeIntervalMinutes = 30, lockIntervalMinutes = 90
        )
        val combined = separate.copy(separateSchedules = false)
        val home = setOf(ScreenType.HOME, ScreenType.BOTH)
        val lock = setOf(ScreenType.LOCK)
        listOf<Triple<ScheduleSettings, Set<ScreenType>, (ScheduleSettings) -> ScheduleSettings>>(
            Triple(separate, home) { it.copy(homeIntervalMinutes = 15) },
            Triple(separate, lock) { it.copy(lockIntervalMinutes = 15) },
            Triple(combined, home + lock) { it.copy(homeIntervalMinutes = 15, lockIntervalMinutes = 15) },
            Triple(combined, lock) { it.copy(separateSchedules = true) },
            Triple(separate, lock) { it.copy(separateSchedules = false) },
            Triple(separate, setOf(ScreenType.LIVE)) { it.copy(liveIntervalMinutes = 15) },
            Triple(combined, emptySet()) { it.copy(lockEnabled = false) }
        ).forEach { (initial, restarted, edit) ->
            history += initial
            coordinator.updateScheduleSettings(edit)
            verify { scheduler.updateSchedules(stored, mode, ScheduleUpdate.Edit(restarted)) }
        }
    }

    @Test fun `an edit waits until the one before it is scheduled`() = runTest {
        val initial = ScheduleSettings(homeEnabled = true, homeAlbumId = "old")
        history += initial
        val firstSaved = CompletableDeferred<Unit>()
        val scheduled = mutableListOf<ScheduleSettings>()
        coEvery { settings.updateScheduleSettings(any()) } coAnswers {
            val updated = firstArg<(ScheduleSettings) -> ScheduleSettings>()(stored)
            history += updated
            firstSaved.await()
            updated
        }
        every { scheduler.updateSchedules(any(), any(), any()) } answers { scheduled += firstArg<ScheduleSettings>() }
        launch { coordinator.reconcileOnOpen() }
        launch { coordinator.updateScheduleSettings { it.copy(homeIntervalMinutes = 45) } }
        launch { coordinator.setChangerEnabled(true) }
        launch { coordinator.selectAlbum(ScreenType.HOME, "new") }
        runCurrent()
        assertEquals(listOf(initial, initial), history)

        firstSaved.complete(Unit)
        advanceUntilIdle()
        assertEquals(initial.copy(enableChanger = true, homeAlbumId = "new", homeIntervalMinutes = 45), stored)
        assertEquals(history.drop(1), scheduled)
    }

    @Test fun `a manual change resets schedules with the settings edited meanwhile`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        val saving = CompletableDeferred<Unit>()
        coEvery { settings.updateScheduleSettings(any()) } coAnswers {
            saving.await()
            history += firstArg<(ScheduleSettings) -> ScheduleSettings>()(stored)
            stored
        }
        launch { coordinator.updateScheduleSettings { it.copy(enableChanger = false) } }
        launch { coordinator.resetAfterManualChange(ScreenType.HOME) }
        runCurrent()
        saving.complete(Unit)
        advanceUntilIdle()

        assertFalse(stored.enableChanger)
        verify(exactly = 1) { scheduler.resetAfterManualChange(any(), any(), any()) }
        verify { scheduler.resetAfterManualChange(ScreenType.HOME, stored, mode) }
    }

    @Test fun `leaving mid-edit still stops the jobs it turned off`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        lateinit var job: Job
        coEvery { settings.updateScheduleSettings(any()) } coAnswers {
            history += firstArg<(ScheduleSettings) -> ScheduleSettings>()(stored)
            job.cancel()
            currentCoroutineContext().ensureActive()
            stored
        }
        job = launch { coordinator.setChangerEnabled(false) }
        job.join()
        assertFalse(stored.enableChanger)
        verify { scheduler.updateSchedules(stored, mode, ScheduleUpdate.ChangerToggled) }
    }

    @Test fun `turning the changer on with nothing to rotate leaves it off`() = runTest {
        history += ScheduleSettings(homeEnabled = true, lockEnabled = true)
        coordinator.setChangerEnabled(true)
        assertFalse(stored.enableChanger)
        coordinator.selectAlbum(ScreenType.HOME, "a")
        assertFalse(stored.isRotating(mode))
    }

    @Test fun `only turning the changer on runs its new jobs at once`() = runTest {
        history += ScheduleSettings(homeEnabled = true, lockEnabled = true, homeAlbumId = "a")
        coordinator.setChangerEnabled(true)
        verify { scheduler.updateSchedules(stored, mode, ScheduleUpdate.ChangerToggled) }

        coordinator.selectAlbum(ScreenType.LOCK, "b")
        coordinator.updateScheduleSettings { it.copy(separateSchedules = true) }
        coordinator.selectAlbum(ScreenType.HOME, null)
        verify(exactly = 1) { scheduler.updateSchedules(any(), any(), ScheduleUpdate.ChangerToggled) }
    }

    @Test fun `selecting the first of two albums changes only that screen`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true)
        coordinator.selectAlbum(ScreenType.LOCK, "a")
        verify(exactly = 1) { actions.change(any()) }
        verify { actions.change(ScreenType.LOCK) }
    }

    @Test fun `selecting an album reschedules and changes the screens it now shares`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "a", lockAlbumId = "b")
        coordinator.selectAlbum(ScreenType.LOCK, "a")
        assertEquals("a", stored.lockAlbumId)
        verify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
        verify { actions.change(ScreenType.BOTH) }
    }

    @Test fun `replaced live wallpaper stops rotation but keeps the album`() = runTest {
        mode = WallpaperMode.LIVE
        val initial = ScheduleSettings(enableChanger = true, liveAlbumId = "live")
        history += initial
        coordinator.reconcileOnOpen()
        assertEquals(listOf(initial, initial.copy(enableChanger = false)), history)
        verify { scheduler.updateSchedules(stored, WallpaperMode.LIVE, ScheduleUpdate.Resume) }
    }

    @Test fun `opening the app schedules missing jobs without changing a wallpaper`() = runTest {
        val initial = ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "a")
        history += initial
        coordinator.reconcileOnOpen()
        assertEquals(initial, stored)
        verify { scheduler.updateSchedules(initial, mode, ScheduleUpdate.Resume) }
        verify(exactly = 0) { actions.change(any()) }
    }

    @Test fun `deleting the selected album clears it before deletion and stops rotation`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "a", lockAlbumId = "a")
        val cleared = ScheduleSettings(homeEnabled = true, lockEnabled = true)
        coEvery { albums.deleteAlbum("a") } answers { assertEquals(cleared, stored) }
        coordinator.deleteAlbum("a")
        assertEquals(cleared, stored)
        coVerify { albums.deleteAlbum("a") }
        verify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
    }

    @Test fun `an empty album leaves only the screens that still have it`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "new", lockAlbumId = "b", homeIntervalMinutes = 75)
        val initial = stored
        coordinator.clearEmptyAlbums(setOf("old"))
        assertEquals(initial, stored)
        verify(exactly = 0) { scheduler.updateSchedules(any(), any(), any()) }

        coordinator.clearEmptyAlbums(setOf("new"))
        assertEquals(initial.copy(homeAlbumId = null), stored)
        verify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }

        coordinator.clearEmptyAlbums(setOf("b"))
        assertEquals(initial.copy(homeAlbumId = null, lockAlbumId = null, enableChanger = false), stored)
        verify { scheduler.updateSchedules(stored, WallpaperMode.STATIC) }
    }

    @Test fun `deleting an unselected album leaves settings and schedules alone`() = runTest {
        val initial = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        history += initial
        coordinator.deleteAlbum("b")
        assertEquals(initial, stored)
        coVerify { albums.deleteAlbum("b") }
        verify(exactly = 0) { scheduler.updateSchedules(any(), any(), any()) }
    }

    @Test fun `reset all data stops rotation before deleting and clears settings after`() = runTest {
        val initial = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        history += initial
        coEvery { albums.deleteAllAlbums() } answers { assertEquals(initial.copy(enableChanger = false), stored) }
        coordinator.resetAllData()
        assertEquals(ScheduleSettings(), stored)
        coVerifyOrder {
            scheduler.cancelAll()
            albums.deleteAllAlbums()
            settings.clearAllSettings()
        }
    }

    @Test fun `failed deletion keeps schedule settings`() = runTest {
        val initial = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        history += initial
        coEvery { albums.deleteAllAlbums() } throws IllegalStateException("Database unavailable")
        assertTrue(runCatching { coordinator.resetAllData() }.exceptionOrNull() is IllegalStateException)
        assertEquals(initial.copy(enableChanger = false), stored)
        coVerify(exactly = 0) { settings.clearAllSettings() }
    }

    @Test fun `leaving mid-reset still finishes it`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        coEvery { albums.deleteAllAlbums() } coAnswers { currentCoroutineContext().ensureActive() }
        lateinit var job: Job
        every { scheduler.cancelAll() } answers { job.cancel() }
        job = launch { coordinator.resetAllData() }
        job.join()
        coVerify { settings.clearAllSettings() }
    }

    @Test fun `switching static to live keeps every album and setting and paints once`() = runTest {
        every { actions.isLiveWallpaperActive() } returns true
        val initial = ScheduleSettings(
            enableChanger = true, shuffleEnabled = true, homeEnabled = true, lockEnabled = true,
            homeAlbumId = "a", lockAlbumId = "a", homeIntervalMinutes = 45, liveIntervalMinutes = 30
        )
        history += initial
        assertEquals(ModeSwitch.Applied, coordinator.switchMode(WallpaperMode.LIVE))
        assertEquals(WallpaperMode.LIVE, mode)
        assertEquals(initial.copy(liveAlbumId = "a"), stored)
        verify(exactly = 1) { actions.change(any()) }
        verify { actions.change(ScreenType.LIVE) }
        verify { scheduler.updateSchedules(stored, WallpaperMode.LIVE, ScheduleUpdate.Resume) }
        verify(exactly = 0) { scheduler.cancelAll() }
        verify { albums wasNot Called }
        verify { wallpapers wasNot Called }
    }

    @Test fun `switching live to static keeps every album and setting and repaints both screens once`() = runTest {
        mode = WallpaperMode.LIVE
        val initial = ScheduleSettings(
            enableChanger = true, separateSchedules = true, homeEnabled = true, lockEnabled = true,
            homeAlbumId = "a", lockAlbumId = "b", liveAlbumId = "c", liveParallax = true
        )
        history += initial
        assertEquals(ModeSwitch.Applied, coordinator.switchMode(WallpaperMode.STATIC))
        assertEquals(WallpaperMode.STATIC, mode)
        assertEquals(initial, stored)
        verify(exactly = 1) { actions.change(any()) }
        verify { actions.change(ScreenType.BOTH) }
        verify { scheduler.updateSchedules(initial, WallpaperMode.STATIC, ScheduleUpdate.Resume) }
        verify { albums wasNot Called }
        verify { wallpapers wasNot Called }
    }

    @Test fun `switching carries the shown album into an empty slot and leaves a set one alone`() = runTest {
        every { actions.isLiveWallpaperActive() } returns true
        val staticOnly = ScheduleSettings(homeEnabled = true, homeAlbumId = "a")
        history += staticOnly
        coordinator.switchMode(WallpaperMode.LIVE)
        assertEquals(staticOnly.copy(liveAlbumId = "a"), stored)

        history += ScheduleSettings(homeEnabled = true, homeAlbumId = "a", liveAlbumId = "x")
        coordinator.switchMode(WallpaperMode.LIVE)
        assertEquals("x", stored.liveAlbumId)

        mode = WallpaperMode.LIVE
        history += ScheduleSettings(enableChanger = true, liveAlbumId = "x")
        coordinator.switchMode(WallpaperMode.STATIC)
        assertEquals(
            ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "x", lockAlbumId = "x", liveAlbumId = "x"),
            stored
        )

        mode = WallpaperMode.LIVE
        history += ScheduleSettings(homeEnabled = true, lockEnabled = true, lockAlbumId = "b", liveAlbumId = "x")
        coordinator.switchMode(WallpaperMode.STATIC)
        assertEquals("x", stored.homeAlbumId)
        assertEquals("b", stored.lockAlbumId)
    }

    @Test fun `switching to an inactive live wallpaper asks for the picker instead of painting`() = runTest {
        every { actions.isLiveWallpaperActive() } returns false
        val initial = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        history += initial
        assertEquals(ModeSwitch.NeedsLiveWallpaper, coordinator.switchMode(WallpaperMode.LIVE))
        assertEquals(WallpaperMode.LIVE, mode)
        assertEquals(initial.copy(liveAlbumId = "a"), stored)
        verify(exactly = 0) { actions.change(any()) }
    }

    @Test fun `switching rebuilds a two-a-day schedule with the same times`() = runTest {
        every { actions.isLiveWallpaperActive() } returns true
        val pair = DailyPair(LocalTime.of(6, 30), LocalTime.of(22, 15))
        val seasonal = SEASONAL_ALBUM_PREFIX + "winter"
        val initial = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = seasonal, dailyPair = pair)
        history += initial
        coordinator.switchMode(WallpaperMode.LIVE)
        assertEquals(pair, stored.dailyPair)
        assertTrue(stored.usesDailyPair(ScreenType.LIVE))
        verify { scheduler.updateSchedules(stored, WallpaperMode.LIVE, ScheduleUpdate.Resume) }
        verify(exactly = 0) { scheduler.cancelAll() }
        verify(exactly = 1) { actions.change(ScreenType.LIVE) }
    }

    @Test fun `switching with no album anywhere flips the mode and paints nothing`() = runTest {
        history += ScheduleSettings()
        assertEquals(ModeSwitch.NothingToShow, coordinator.switchMode(WallpaperMode.LIVE))
        assertEquals(WallpaperMode.LIVE, mode)
        verify(exactly = 0) { actions.change(any()) }
    }

    @Test fun `switching shuffle drops the queues built in the old order`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        coordinator.updateScheduleSettings { it.copy(homeIntervalMinutes = 30) }
        coVerify(exactly = 0) { wallpapers.clearAllQueues() }

        coordinator.updateScheduleSettings { it.copy(shuffleEnabled = !it.shuffleEnabled) }
        coVerify(exactly = 1) { wallpapers.clearAllQueues() }
    }

    @Test fun `selecting a live album while rotating shows a photo from it straight away, once`() = runTest {
        mode = WallpaperMode.LIVE
        history += ScheduleSettings(enableChanger = true, liveAlbumId = "old")

        coordinator.selectAlbum(ScreenType.LIVE, "seasonal-new")

        verify(exactly = 1) { actions.change(any()) }
        verify(exactly = 1) { actions.change(ScreenType.LIVE) }
    }

    @Test fun `selecting a live album while the changer is off changes nothing`() = runTest {
        mode = WallpaperMode.LIVE
        history += ScheduleSettings()

        coordinator.selectAlbum(ScreenType.LIVE, "seasonal-new")

        verify(exactly = 0) { actions.change(any()) }
    }

    @Test fun `switching the changer on for a two-a-day screen applies one wallpaper now`() = runTest {
        mode = WallpaperMode.LIVE
        every { actions.isLiveWallpaperActive() } returns true
        history += ScheduleSettings(liveAlbumId = "seasonal-x")

        coordinator.setChangerEnabled(true)

        verify(exactly = 1) { actions.change(ScreenType.LIVE) }
        verify { scheduler.updateSchedules(stored, WallpaperMode.LIVE, ScheduleUpdate.ChangerToggled) }
    }

    @Test fun `switching the changer on for an interval screen leaves the immediate change to the job`() = runTest {
        history += ScheduleSettings(homeEnabled = true, homeAlbumId = "family")

        coordinator.setChangerEnabled(true)

        verify(exactly = 0) { actions.change(any()) }
    }

    @Test fun `the next slot is planned only while the screen still rotates on two changes a day`() = runTest {
        history += ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "seasonal-x")
        coordinator.scheduleNextSlot(ScreenType.HOME)
        verify(exactly = 1) { scheduler.scheduleNextSlot(ScreenType.HOME, stored) }

        history += stored.copy(enableChanger = false)
        coordinator.scheduleNextSlot(ScreenType.HOME)
        history += stored.copy(enableChanger = true, homeAlbumId = "family")
        coordinator.scheduleNextSlot(ScreenType.HOME)
        verify(exactly = 1) { scheduler.scheduleNextSlot(any(), any()) }
    }
}
