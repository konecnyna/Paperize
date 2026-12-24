package com.anthonyla.paperize.service.worker

import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeLock
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeOutcome
import com.anthonyla.paperize.service.wallpaper.WallpaperController
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class WallpaperChangeWorkerTest {
    private val settings = ScheduleSettings(homeAlbumId = "a")
    private val coordinator = mockk<SettingsCoordinator>(relaxed = true)

    @Test fun `an album found empty by a scheduled change is deselected`() = runTest {
        assertEquals(Result.success(), resultOf(WallpaperChangeOutcome(emptyAlbums = setOf("a"))))
        coVerify(exactly = 1) { coordinator.clearEmptyAlbums(setOf("a")) }
    }

    @Test fun `a failed change is retried`() = runTest {
        assertEquals(Result.retry(), resultOf(WallpaperChangeOutcome(failed = true)))
    }

    @Test fun `a failure on one screen does not change the other again`() = runTest {
        assertEquals(Result.success(), resultOf(WallpaperChangeOutcome(changed = true, failed = true)))
    }

    @Test fun `a change that keeps failing stops retrying`() = runTest {
        assertEquals(Result.failure(), resultOf(WallpaperChangeOutcome(failed = true), attempt = 3))
    }

    @Test fun `a slot change plans the next slot once it is done`() = runTest {
        assertEquals(Result.success(), resultOf(WallpaperChangeOutcome(changed = true), slot = true))
        coVerify(exactly = 1) { coordinator.scheduleNextSlot(ScreenType.HOME) }
    }

    @Test fun `a slot change being retried does not plan a second slot`() = runTest {
        assertEquals(Result.retry(), resultOf(WallpaperChangeOutcome(failed = true), slot = true))
        coVerify(exactly = 0) { coordinator.scheduleNextSlot(any()) }
    }

    @Test fun `a slot change that keeps failing still plans the next slot so the chain survives`() = runTest {
        assertEquals(Result.success(), resultOf(WallpaperChangeOutcome(failed = true), attempt = 3, slot = true))
        coVerify(exactly = 1) { coordinator.scheduleNextSlot(ScreenType.HOME) }
    }

    @Test fun `an interval change never plans a slot`() = runTest {
        resultOf(WallpaperChangeOutcome(changed = true))
        coVerify(exactly = 0) { coordinator.scheduleNextSlot(any()) }
    }

    private suspend fun resultOf(outcome: WallpaperChangeOutcome, attempt: Int = 0, slot: Boolean = false): Result {
        val settingsRepository = mockk<SettingsRepository> { coEvery { getScheduleSettings() } returns settings }
        val controller = mockk<WallpaperController> { coEvery { change(ScreenType.HOME, settings) } returns outcome }
        val parameters = mockk<WorkerParameters>(relaxed = true) {
            every { inputData } returns WallpaperChangeWorker.inputFor(ScreenType.HOME, slot)
            every { runAttemptCount } returns attempt
        }
        val result = WallpaperChangeWorker(
            mockk(), parameters, settingsRepository, coordinator, WallpaperChangeLock(controller)
        ).doWork()
        coVerify(exactly = 1) { controller.change(ScreenType.HOME, settings) }
        return result
    }
}
