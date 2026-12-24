package com.anthonyla.paperize.presentation.screens.seasonal

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.annotation.StringRes
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anthonyla.paperize.R
import com.anthonyla.paperize.domain.model.BUFFER_TARGET_RANGE
import com.anthonyla.paperize.domain.model.POOL_FLOOR
import com.anthonyla.paperize.domain.model.RotationCadence
import com.anthonyla.paperize.domain.model.SeasonalRule
import com.anthonyla.paperize.domain.model.toClockText
import com.anthonyla.paperize.domain.model.toRuleText
import com.anthonyla.paperize.presentation.common.components.BackTopAppBar
import com.anthonyla.paperize.presentation.common.components.SettingSwitchItem
import com.anthonyla.paperize.presentation.common.components.SettingText
import com.anthonyla.paperize.presentation.common.components.SettingsGroup
import com.anthonyla.paperize.presentation.common.components.SettingsRow
import com.anthonyla.paperize.presentation.common.theme.AppSpacing
import com.anthonyla.paperize.service.theme.themeEventText
import java.time.LocalTime
import java.time.MonthDay
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

@Composable
fun SeasonalScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SeasonalViewModel = hiltViewModel()
) {
    val rules by viewModel.rules.collectAsStateWithLifecycle()
    val todayRule by viewModel.todayRule.collectAsStateWithLifecycle()
    val userKey by viewModel.userKey.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val lastThemeEvent by viewModel.lastThemeEvent.collectAsStateWithLifecycle()
    val nightSettings by viewModel.nightSettings.collectAsStateWithLifecycle()
    val cadence by viewModel.cadence.collectAsStateWithLifecycle()
    val bufferTarget by viewModel.bufferTarget.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var editing by remember { mutableStateOf<RuleDraft?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        it?.let(viewModel::exportRules)
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let(viewModel::importRules)
    }

    LaunchedEffect(message) {
        message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.messageShown()
        }
    }

    Scaffold(
        topBar = { BackTopAppBar(title = stringResource(R.string.seasonal_wallpapers), onNavigateBack = onNavigateBack) },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { paddingValues ->
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(AppSpacing.medium),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.extraLarge)
        ) {
            SettingsGroup {
                SettingsRow(verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                    Text(
                        text = todayRule?.let { stringResource(R.string.seasonal_today, it.query) }
                            ?: stringResource(R.string.seasonal_no_rule),
                        style = MaterialTheme.typography.titleMedium
                    )
                    status?.let {
                        Text(statusText(context, it), style = MaterialTheme.typography.bodyMedium)
                    }
                    lastThemeEvent?.let {
                        Text(themeEventText(context, it), style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(
                        text = stringResource(R.string.seasonal_how_to),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            SettingsGroup(title = stringResource(R.string.unsplash_access_key)) {
                SettingsRow(verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                    UnsplashKeyEditor(
                        savedKey = userKey.orEmpty(),
                        hasBuildKey = viewModel.hasBuildKey,
                        onSave = viewModel::saveKey,
                        onDownloadNow = viewModel::downloadNow
                    )
                }
            }

            SettingsGroup(title = stringResource(R.string.seasonal_changes)) {
                SettingSwitchItem(
                    title = stringResource(R.string.two_changes_a_day),
                    description = stringResource(R.string.two_changes_a_day_description),
                    checked = cadence.seasonalCadence == RotationCadence.DAILY_PAIR,
                    onCheckedChange = viewModel::setTwoChangesADay
                )
                if (cadence.seasonalCadence == RotationCadence.DAILY_PAIR) {
                    SettingsRow(verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                        TimePairEditor(
                            title = R.string.change_times,
                            firstLabel = R.string.day_change,
                            secondLabel = R.string.night_change,
                            first = cadence.dailyPair.dayAt,
                            second = cadence.dailyPair.nightAt,
                            onSave = viewModel::setChangeTimes
                        )
                    }
                }
                SettingsRow(verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                    BufferSizeSlider(target = bufferTarget, onChange = viewModel::setBufferTarget)
                }
            }

            SettingsGroup(title = stringResource(R.string.seasonal_night)) {
                SettingSwitchItem(
                    title = stringResource(R.string.night_aware),
                    description = stringResource(R.string.night_aware_description),
                    checked = nightSettings.nightAware,
                    onCheckedChange = viewModel::setNightAware
                )
                SettingSwitchItem(
                    title = stringResource(R.string.window_counts_as_night),
                    description = stringResource(R.string.window_counts_as_night_description),
                    checked = nightSettings.windowCountsAsNight,
                    onCheckedChange = viewModel::setWindowCountsAsNight
                )
                if (nightSettings.windowCountsAsNight) {
                    SettingsRow(verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                        TimePairEditor(
                            title = R.string.night_window,
                            firstLabel = R.string.night_starts,
                            secondLabel = R.string.night_ends,
                            first = nightSettings.window.start,
                            second = nightSettings.window.end,
                            onSave = viewModel::setNightWindow
                        )
                    }
                }
                SettingSwitchItem(
                    title = stringResource(R.string.keep_seasonal_unaltered),
                    description = stringResource(R.string.keep_seasonal_unaltered_description),
                    checked = nightSettings.keepSeasonalUnaltered,
                    onCheckedChange = viewModel::setKeepSeasonalUnaltered
                )
            }

            SettingsGroup(title = stringResource(R.string.seasonal_rules)) {
                SettingsRow {
                    Text(
                        text = stringResource(R.string.seasonal_rules_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                rules.forEach { rule ->
                    SettingsRow(onClick = { editing = RuleDraft.of(rule) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SettingText(
                                title = rule.query,
                                description = stringResource(
                                    R.string.rule_window, rule.from.label(), rule.to.label(), rule.priority
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            Switch(checked = rule.enabled, onCheckedChange = { viewModel.setEnabled(rule, it) })
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                Button(onClick = { editing = RuleDraft() }) { Text(stringResource(R.string.add_rule)) }
                OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain")) }) {
                    Text(stringResource(R.string.import_rules))
                }
                OutlinedButton(onClick = { exportLauncher.launch("paperize-seasonal-rules.json") }) {
                    Text(stringResource(R.string.export_rules))
                }
            }
        }
    }

    editing?.let { draft ->
        RuleDialog(
            initial = draft,
            onSave = { edited ->
                viewModel.saveRule(edited.id, edited.query, edited.from, edited.to, edited.priority, edited.enabled)
                    .also { saved -> if (saved) editing = null }
            },
            onDelete = draft.id?.let { id -> { viewModel.deleteRule(id); editing = null } },
            onDismiss = { editing = null }
        )
    }
}

@Composable
private fun ColumnScope.UnsplashKeyEditor(
    savedKey: String,
    hasBuildKey: Boolean,
    onSave: (String) -> Unit,
    onDownloadNow: () -> Unit
) {
    val draft = rememberSaveable(savedKey, saver = TextFieldState.Saver) { TextFieldState(savedKey) }
    OutlinedSecureTextField(
        state = draft,
        label = { Text(stringResource(R.string.unsplash_access_key)) },
        modifier = Modifier.fillMaxWidth()
    )
    Text(
        text = stringResource(
            when {
                savedKey.isNotBlank() -> R.string.unsplash_key_source_app
                hasBuildKey -> R.string.unsplash_key_source_build
                else -> R.string.unsplash_key_missing
            }
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Row(horizontalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
        FilledTonalButton(onClick = { onSave(draft.text.toString()) }, enabled = draft.text.toString() != savedKey) {
            Text(stringResource(R.string.save))
        }
        OutlinedButton(onClick = onDownloadNow) { Text(stringResource(R.string.download_now)) }
    }
}

@Composable
private fun ColumnScope.TimePairEditor(
    @StringRes title: Int,
    @StringRes firstLabel: Int,
    @StringRes secondLabel: Int,
    first: LocalTime,
    second: LocalTime,
    onSave: (first: String, second: String) -> Boolean
) {
    val savedFirst = first.toClockText()
    val savedSecond = second.toClockText()
    var firstText by rememberSaveable(savedFirst) { mutableStateOf(savedFirst) }
    var secondText by rememberSaveable(savedSecond) { mutableStateOf(savedSecond) }
    var invalid by rememberSaveable(savedFirst, savedSecond) { mutableStateOf(false) }
    Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
        RuleField(firstText, firstLabel, Modifier.weight(1f)) { firstText = it }
        RuleField(secondText, secondLabel, Modifier.weight(1f)) { secondText = it }
    }
    if (invalid) {
        Text(stringResource(R.string.night_window_invalid), color = MaterialTheme.colorScheme.error)
    }
    FilledTonalButton(
        onClick = { invalid = !onSave(firstText, secondText) },
        enabled = firstText != savedFirst || secondText != savedSecond
    ) {
        Text(stringResource(R.string.save))
    }
}

@Composable
private fun ColumnScope.BufferSizeSlider(target: Int, onChange: (Int) -> Unit) {
    val state = remember(target) {
        SliderState(
            target.toFloat(),
            BUFFER_TARGET_RANGE.last - BUFFER_TARGET_RANGE.first - 1,
            BUFFER_TARGET_RANGE.first.toFloat()..BUFFER_TARGET_RANGE.last.toFloat()
        )
    }
    SettingText(
        title = stringResource(R.string.buffer_size),
        description = pluralStringResource(
            R.plurals.buffer_size_description, state.value.roundToInt(), state.value.roundToInt(), POOL_FLOOR
        )
    )
    Slider(
        state = state,
        onValueChange = { state.value = it },
        onValueChangeFinished = { onChange(state.value.roundToInt()) },
        modifier = Modifier.fillMaxWidth()
    )
}

private data class RuleDraft(
    val id: String? = null,
    val query: String = "",
    val from: String = "",
    val to: String = "",
    val priority: String = "10",
    val enabled: Boolean = true
) {
    companion object {
        fun of(rule: SeasonalRule) = RuleDraft(
            rule.id, rule.query, rule.from.toRuleText(), rule.to.toRuleText(), rule.priority.toString(), rule.enabled
        )
    }
}

/** [onSave] returns false when the draft is invalid, keeping the dialog open. */
@Composable
private fun RuleDialog(
    initial: RuleDraft,
    onSave: (RuleDraft) -> Boolean,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var invalid by remember(initial) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initial.id == null) R.string.add_rule else R.string.edit_rule)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                RuleField(draft.query, R.string.rule_query) { draft = draft.copy(query = it) }
                Row(horizontalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                    RuleField(draft.from, R.string.rule_from, Modifier.weight(1f)) { draft = draft.copy(from = it) }
                    RuleField(draft.to, R.string.rule_to, Modifier.weight(1f)) { draft = draft.copy(to = it) }
                }
                RuleField(draft.priority, R.string.rule_priority, keyboardType = KeyboardType.Number) {
                    draft = draft.copy(priority = it)
                }
                if (invalid) {
                    Text(stringResource(R.string.rule_invalid), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { invalid = !onSave(draft) }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text(stringResource(R.string.delete_rule), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        }
    )
}

@Composable
private fun RuleField(
    value: String,
    label: Int,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = modifier.fillMaxWidth()
    )
}

private val dayLabel = DateTimeFormatter.ofPattern("MMM d")

private fun MonthDay.label(): String = format(dayLabel)
