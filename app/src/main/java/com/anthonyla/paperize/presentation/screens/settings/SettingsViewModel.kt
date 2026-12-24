package com.anthonyla.paperize.presentation.screens.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.AppSettings
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.usecase.ModeSwitch
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.presentation.common.launchBusy
import com.anthonyla.paperize.presentation.common.launchWrite
import com.anthonyla.paperize.presentation.common.stateWhileSubscribed
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val coordinator: SettingsCoordinator
) : ViewModel() {

    val appSettings: StateFlow<AppSettings?> =
        settingsRepository.getAppSettingsFlow().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val wallpaperMode: StateFlow<WallpaperMode?> =
        settingsRepository.getWallpaperModeFlow().stateWhileSubscribed(viewModelScope, null)

    private val _isResetting = MutableStateFlow(false)
    val isResetting = _isResetting.asStateFlow()
    private val _resetFailed = MutableStateFlow(false)
    val resetFailed = _resetFailed.asStateFlow()

    fun updateDarkMode(enabled: Boolean) = launchWrite { settingsRepository.updateDarkMode(enabled) }

    fun updateDynamicTheming(enabled: Boolean) = launchWrite { settingsRepository.updateDynamicTheming(enabled) }

    fun updateAnimate(enabled: Boolean) = launchWrite { settingsRepository.updateAnimate(enabled) }

    fun completeFirstLaunch() = launchWrite { settingsRepository.completeFirstLaunch() }

    private val _livePickerNeeded = MutableStateFlow(false)
    val livePickerNeeded = _livePickerNeeded.asStateFlow()

    fun livePickerOpened() {
        _livePickerNeeded.value = false
    }

    fun switchWallpaperMode(newMode: WallpaperMode, onSuccess: () -> Unit = {}) = runExclusively {
        if (coordinator.switchMode(newMode) == ModeSwitch.NeedsLiveWallpaper) _livePickerNeeded.value = true
        currentCoroutineContext().ensureActive()
        onSuccess()
    }

    fun resetAllData() = runExclusively { coordinator.resetAllData() }

    private fun runExclusively(block: suspend () -> Unit) {
        if (_isResetting.value) return
        _resetFailed.value = false
        launchBusy(_isResetting) {
            runCatchingCancellable { block() }.onFailure { e ->
                Log.e(TAG, "Could not finish the mode switch or reset", e)
                _resetFailed.value = true
            }
        }
    }

    private companion object {
        const val TAG = "SettingsViewModel"
    }
}
