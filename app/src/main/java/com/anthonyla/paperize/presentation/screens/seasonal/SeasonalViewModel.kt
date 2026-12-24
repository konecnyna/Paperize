package com.anthonyla.paperize.presentation.screens.seasonal

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.anthonyla.paperize.BuildConfig
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.data.seasonal.decodeRules
import com.anthonyla.paperize.data.seasonal.encodeRules
import com.anthonyla.paperize.domain.model.DEFAULT_BUFFER_TARGET
import com.anthonyla.paperize.domain.model.DailyPair
import com.anthonyla.paperize.domain.model.NightSettings
import com.anthonyla.paperize.domain.model.NightWindow
import com.anthonyla.paperize.domain.model.RotationCadence
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.SeasonalRule
import com.anthonyla.paperize.domain.model.parseClockTime
import com.anthonyla.paperize.domain.model.parseRuleDay
import com.anthonyla.paperize.domain.model.winnerOn
import com.anthonyla.paperize.domain.repository.SeasonalRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.presentation.common.stateWhileSubscribed
import com.anthonyla.paperize.service.theme.ThemeEventLog
import com.anthonyla.paperize.service.worker.WallpaperScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class SeasonalViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val seasonal: SeasonalRepository,
    private val scheduler: WallpaperScheduler,
    private val coordinator: SettingsCoordinator,
    settingsRepository: SettingsRepository,
    themeEventLog: ThemeEventLog,
    clock: Clock
) : ViewModel() {
    private val today = LocalDate.now(clock)

    val rules = seasonal.getRules().stateWhileSubscribed(viewModelScope, emptyList())
    val todayRule = seasonal.getRules().map { it.winnerOn(today) }.stateWhileSubscribed(viewModelScope, null)
    val userKey = seasonal.getUserKey().stateWhileSubscribed(viewModelScope, null)
    val status = seasonal.getStatus().stateWhileSubscribed(viewModelScope, null)
    val nightSettings = seasonal.getNightSettings().stateWhileSubscribed(viewModelScope, NightSettings())
    val cadence = settingsRepository.getScheduleSettingsFlow().stateWhileSubscribed(viewModelScope, ScheduleSettings())
    val bufferTarget = seasonal.getBufferTarget().stateWhileSubscribed(viewModelScope, DEFAULT_BUFFER_TARGET)
    val lastThemeEvent = themeEventLog.last.stateWhileSubscribed(viewModelScope, null)
    val hasBuildKey = BuildConfig.UNSPLASH_KEY.isNotBlank()

    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    init {
        viewModelScope.launch { seasonal.seedDefaultRulesOnce() }
    }

    fun saveKey(key: String) {
        viewModelScope.launch {
            seasonal.setUserKey(key)
            scheduler.syncSeasonsNow(force = true)
        }
    }

    fun downloadNow() = scheduler.syncSeasonsNow(force = true)

    /** Returns false, saving nothing, for a blank search, a bad MM-DD day or a non-number priority. */
    fun saveRule(id: String?, query: String, from: String, to: String, priority: String, enabled: Boolean): Boolean {
        val fromDay = parseRuleDay(from)
        val toDay = parseRuleDay(to)
        val rank = priority.trim().toIntOrNull()
        if (query.isBlank() || fromDay == null || toDay == null || rank == null) return false
        edit { seasonal.saveRule(SeasonalRule(id ?: UUID.randomUUID().toString(), query.trim(), fromDay, toDay, rank, enabled)) }
        return true
    }

    fun setEnabled(rule: SeasonalRule, enabled: Boolean) = edit { seasonal.saveRule(rule.copy(enabled = enabled)) }

    fun deleteRule(id: String) = edit { seasonal.deleteRule(id) }

    fun exportRules(uri: Uri) {
        viewModelScope.launch {
            runCatchingCancellable {
                val text = encodeRules(seasonal.getRules().first())
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(text.toByteArray()) }
                }
            }.onSuccess { _message.value = context.getString(R.string.rules_exported) }
                .onFailure {
                    Log.e(TAG, "Could not export rules", it)
                    _message.value = context.getString(R.string.rules_export_failed)
                }
        }
    }

    fun importRules(uri: Uri) {
        viewModelScope.launch {
            runCatchingCancellable {
                val text = withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openInputStream(uri)).use { it.reader().readText() }
                }
                seasonal.replaceRules(decodeRules(text, seasonal.getRules().first(), { UUID.randomUUID().toString() }))
                scheduler.syncSeasonsNow()
            }.onSuccess { _message.value = context.getString(R.string.rules_imported) }
                .onFailure {
                    Log.e(TAG, "Could not import rules", it)
                    _message.value = context.getString(R.string.rules_import_failed, it.message.orEmpty())
                }
        }
    }

    fun setNightAware(enabled: Boolean) = editNight { it.copy(nightAware = enabled) }

    fun setKeepSeasonalUnaltered(enabled: Boolean) = editNight { it.copy(keepSeasonalUnaltered = enabled) }

    fun setWindowCountsAsNight(enabled: Boolean) = editNight { it.copy(windowCountsAsNight = enabled) }

    fun setNightWindow(start: String, end: String): Boolean {
        val window = NightWindow(parseClockTime(start) ?: return false, parseClockTime(end) ?: return false)
        editNight { it.copy(window = window) }
        return true
    }

    fun setTwoChangesADay(enabled: Boolean) = editSchedule {
        it.copy(seasonalCadence = if (enabled) RotationCadence.DAILY_PAIR else RotationCadence.INTERVAL)
    }

    fun setChangeTimes(day: String, night: String): Boolean {
        val pair = DailyPair(parseClockTime(day) ?: return false, parseClockTime(night) ?: return false)
        if (pair.dayAt == pair.nightAt) return false
        editSchedule { it.copy(dailyPair = pair) }
        return true
    }

    fun setBufferTarget(target: Int) {
        viewModelScope.launch {
            seasonal.setBufferTarget(target)
            scheduler.syncSeasonsNow()
        }
    }

    private fun editSchedule(edit: (ScheduleSettings) -> ScheduleSettings) {
        viewModelScope.launch { coordinator.updateScheduleSettings(edit) }
    }

    private fun editNight(change: (NightSettings) -> NightSettings) {
        viewModelScope.launch { seasonal.setNightSettings(change(seasonal.getNightSettings().first())) }
    }

    fun messageShown() {
        _message.value = null
    }

    private fun edit(block: suspend () -> Unit) {
        viewModelScope.launch {
            block()
            scheduler.syncSeasonsNow()
        }
    }

    private companion object {
        const val TAG = "SeasonalViewModel"
    }
}
