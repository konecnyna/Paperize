package com.anthonyla.paperize.presentation.screens.settings

import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.AppSettings
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.usecase.ModeSwitch
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.presentation.ViewModelTestRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private val settings = mockk<SettingsRepository>(relaxed = true)
    private val coordinator = mockk<SettingsCoordinator>(relaxed = true)
    private lateinit var viewModel: SettingsViewModel

    @get:Rule val viewModelRule = ViewModelTestRule()

    @Before fun setUp() {
        every { settings.getAppSettingsFlow() } returns flowOf(AppSettings())
        every { settings.getWallpaperModeFlow() } returns flowOf(WallpaperMode.STATIC)
        viewModel = SettingsViewModel(settings, coordinator)
        viewModelRule.store.put("settings", viewModel)
    }

    @Test fun `mode switch navigates only after it finishes and ignores a second request`() = runTest {
        val reset = CompletableDeferred<Unit>()
        coEvery { coordinator.switchMode(WallpaperMode.LIVE) } coAnswers { reset.await(); ModeSwitch.Applied }
        var completed = false
        viewModel.switchWallpaperMode(WallpaperMode.LIVE) { completed = true }
        runCurrent()
        assertTrue(viewModel.isResetting.value)
        assertFalse(completed)
        viewModel.switchWallpaperMode(WallpaperMode.STATIC)
        reset.complete(Unit)
        advanceUntilIdle()
        assertTrue(completed)
        assertFalse(viewModel.isResetting.value)
        coVerify(exactly = 1) { coordinator.switchMode(any()) }
    }

    @Test fun `a switch that outlives its screen does not navigate`() = runTest {
        val reset = CompletableDeferred<Unit>()
        coEvery { coordinator.switchMode(WallpaperMode.LIVE) } coAnswers { withContext(NonCancellable) { reset.await() }; ModeSwitch.Applied }
        var completed = false
        viewModel.switchWallpaperMode(WallpaperMode.LIVE) { completed = true }
        runCurrent()
        viewModelRule.store.clear()
        reset.complete(Unit)
        advanceUntilIdle()
        assertFalse(completed)
    }

    @Test fun `failed switch is reported without navigating and can be retried`() = runTest {
        coEvery { coordinator.switchMode(WallpaperMode.LIVE) } throws IllegalStateException("Database unavailable")
        var completed = false
        viewModel.switchWallpaperMode(WallpaperMode.LIVE) { completed = true }
        advanceUntilIdle()
        assertTrue(viewModel.resetFailed.value)
        assertFalse(completed)

        viewModel.resetAllData()
        advanceUntilIdle()
        assertFalse(viewModel.resetFailed.value)
        coVerify(exactly = 1) { coordinator.resetAllData() }
    }

    @Test fun `a switch to an inactive live wallpaper asks for the picker once`() = runTest {
        coEvery { coordinator.switchMode(WallpaperMode.LIVE) } returns ModeSwitch.NeedsLiveWallpaper
        viewModel.switchWallpaperMode(WallpaperMode.LIVE)
        advanceUntilIdle()
        assertTrue(viewModel.livePickerNeeded.value)
        viewModel.livePickerOpened()
        assertFalse(viewModel.livePickerNeeded.value)

        coEvery { coordinator.switchMode(WallpaperMode.STATIC) } returns ModeSwitch.Applied
        viewModel.switchWallpaperMode(WallpaperMode.STATIC)
        advanceUntilIdle()
        assertFalse(viewModel.livePickerNeeded.value)
    }
}
