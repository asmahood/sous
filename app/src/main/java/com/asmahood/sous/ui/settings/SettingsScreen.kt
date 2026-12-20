package com.asmahood.sous.ui.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.BuildConfig
import com.asmahood.sous.R
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiProvider
import com.asmahood.sous.ai.AiProviderStatus
import com.asmahood.sous.ai.CloudAi
import com.asmahood.sous.ai.chatgpt.SignInFailure
import com.asmahood.sous.ai.chatgpt.SignInState
import com.asmahood.sous.data.backup.ExportResult
import com.asmahood.sous.data.backup.ImportSummary
import com.asmahood.sous.data.backup.ImportValidation
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.ui.backup.BackupUiState
import com.asmahood.sous.ui.backup.BackupViewModel
import com.asmahood.sous.ui.theme.SousTheme
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the Settings screen can do. */
internal data class SettingsActions(
    val onBack: () -> Unit,
    val onStep: (StepperSetting, Int) -> Unit,
    val onDinnerTimeChange: (LocalTime) -> Unit,
    val onMaxCookWeeknightChange: (Int?) -> Unit,
    val onMaxCookWeekendChange: (Int?) -> Unit,
    val onToggleWeekendDay: (DayOfWeek) -> Unit,
    val onOpenCatalog: () -> Unit,
    val onOpenCuisinesAndTags: () -> Unit,
    val onOpenStoreOrder: () -> Unit,
    val onDigestEnabledChange: (Boolean) -> Unit = {},
    val onDigestTimeChange: (LocalTime) -> Unit = {},
    /** Exact timing on or off; on without the Alarms & reminders permission opens its system page. */
    val onExactTimingChange: (Boolean) -> Unit = {},
    /** The explanation's Allow notifications: the system permission dialog. */
    val onAllowNotifications: () -> Unit = {},
    /** The explanation's Not now. */
    val onNotificationPromptDismiss: () -> Unit = {},
    /** The system notification settings for Sous. */
    val onOpenNotificationSettings: () -> Unit = {},
    val onNudgeEnabledChange: (Boolean) -> Unit = {},
    val onNudgeDayChange: (DayOfWeek) -> Unit = {},
    val onNudgeTimeChange: (LocalTime) -> Unit = {},
    val onToggleFavourNutrient: (Nutrient) -> Unit = {},
    val onToggleGoEasyNutrient: (Nutrient) -> Unit = {},
    /** A protein threshold already checked against [SettingsViewModel.PROTEIN_THRESHOLD_RANGE]. */
    val onProteinThresholdChange: (Int) -> Unit = {},
    val onAiEnabledChange: (Boolean) -> Unit = {},
    /** Download on an AI provider's row. */
    val onAiDownload: (AiProvider) -> Unit = {},
    val onPreferredCloudAiChange: (CloudAi) -> Unit = {},
    /** Continue with ChatGPT on the notice, or Try again: starts the sign-in. */
    val onChatGptSignIn: () -> Unit = {},
    /** Cancel while the sign-in waits for the browser. */
    val onChatGptCancel: () -> Unit = {},
    val onChatGptSignOut: () -> Unit = {},
    /** Manage usage: the plan's usage page in the browser. */
    val onChatGptManageUsage: () -> Unit = {},
    /** Debug builds: one test request to ChatGPT. */
    val onChatGptTest: () -> Unit = {},
    /** The Model choice opened: fetch the plan's models again. */
    val onChatGptModelsRefresh: () -> Unit = {},
    /** A ChatGPT model chosen; null is Automatic. */
    val onChatGptModelChange: (String?) -> Unit = {},
    /** Gemini's rows (#341). */
    val gemini: GeminiActions = GeminiActions(),
    /** Export your data: the system save picker. */
    val onExport: () -> Unit = {},
    /** Import from a file: the system open picker. */
    val onImport: () -> Unit = {},
    /** Replace on the import confirmation. */
    val onConfirmImport: () -> Unit = {},
    /** Cancel on the import confirmation. */
    val onCancelImport: () -> Unit = {},
    /** Closes an export or import result or error. */
    val onDismissBackup: () -> Unit = {},
    /** OK on Import finished: restart into Today. */
    val onRestart: () -> Unit = {},
)

/** Settings (#54 AC1), opened from Today's top bar. Changes save as they're made. */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenCatalog: () -> Unit,
    onOpenCuisinesAndTags: () -> Unit,
    onOpenStoreOrder: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = hiltViewModel(),
    backupViewModel: BackupViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val backup by backupViewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val exportTo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ZIP_MIME_TYPE)) { uri ->
        uri?.let(backupViewModel::onExport)
    }
    val importFrom = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(backupViewModel::onImport)
    }
    LaunchedEffect(backupViewModel) {
        // A fresh task: every screen and the back stack reload from the imported data, on Today.
        backupViewModel.restart.collect {
            val component = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component
                ?: return@collect
            context.startActivity(Intent.makeRestartActivityTask(component))
        }
    }
    val scope = rememberCoroutineScope()
    val geminiFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val text = withContext(Dispatchers.IO) { readSmallText(context, uri) }
                viewModel.onGeminiFile(text)
            }
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.openSignIn.collect { url -> if (!openInCustomTab(context, url)) viewModel.onChatGptCancel() }
    }
    LifecycleResumeEffect(viewModel) {
        viewModel.onResume()
        onPauseOrDispose {}
    }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.onNotificationPermissionResult()
    }
    val askExactAlarms = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        viewModel.onExactPermissionResult()
    }
    SettingsContent(
        state = state,
        actions = SettingsActions(
            onBack = onBack,
            onStep = viewModel::onStep,
            onDinnerTimeChange = viewModel::onDinnerTimeChange,
            onMaxCookWeeknightChange = viewModel::onMaxCookWeeknightChange,
            onMaxCookWeekendChange = viewModel::onMaxCookWeekendChange,
            onToggleWeekendDay = viewModel::onToggleWeekendDay,
            onOpenCatalog = onOpenCatalog,
            onOpenCuisinesAndTags = onOpenCuisinesAndTags,
            onOpenStoreOrder = onOpenStoreOrder,
            onDigestEnabledChange = viewModel::onDigestEnabledChange,
            onDigestTimeChange = viewModel::onDigestTimeChange,
            onExactTimingChange = { exact ->
                if (viewModel.onExactTimingChange(exact)) {
                    val intent = Intent(
                        android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.fromParts("package", context.packageName, null),
                    )
                    try {
                        askExactAlarms.launch(intent)
                    } catch (e: ActivityNotFoundException) {
                        viewModel.onExactPermissionResult()
                    }
                }
            },
            onAllowNotifications = {
                viewModel.onNotificationPromptAllow()
                askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
            onNotificationPromptDismiss = viewModel::onNotificationPromptDismiss,
            onNudgeEnabledChange = viewModel::onNudgeEnabledChange,
            onNudgeDayChange = viewModel::onNudgeDayChange,
            onNudgeTimeChange = viewModel::onNudgeTimeChange,
            onToggleFavourNutrient = viewModel::onToggleFavourNutrient,
            onToggleGoEasyNutrient = viewModel::onToggleGoEasyNutrient,
            onProteinThresholdChange = viewModel::onProteinThresholdChange,
            onAiEnabledChange = viewModel::onAiEnabledChange,
            onAiDownload = viewModel::onAiDownload,
            onPreferredCloudAiChange = viewModel::onPreferredCloudAiChange,
            onChatGptSignIn = viewModel::onChatGptSignIn,
            onChatGptCancel = viewModel::onChatGptCancel,
            onChatGptSignOut = viewModel::onChatGptSignOut,
            onChatGptManageUsage = { openInCustomTab(context, MANAGE_USAGE_URL) },
            onChatGptTest = viewModel::onChatGptTest,
            onChatGptModelsRefresh = viewModel::onChatGptModelsRefresh,
            onChatGptModelChange = viewModel::onChatGptModelChange,
            gemini = GeminiActions(
                onChooseFile = { launchPicker(context) { geminiFile.launch(GEMINI_MIME_TYPES) } },
                onValues = viewModel::onGeminiValues,
                onSetupErrorDismiss = viewModel::onGeminiSetupErrorDismiss,
                onTurnOn = viewModel::onGeminiTurnOn,
                onNoticeAccept = viewModel::onGeminiNoticeAccept,
                onNoticeDismiss = viewModel::onGeminiNoticeDismiss,
                onTurnOff = viewModel::onGeminiTurnOff,
                onRemove = viewModel::onGeminiRemove,
                onTest = viewModel::onGeminiTest,
            ),
            onExport = { launchPicker(context) { exportTo.launch(backupViewModel.exportFileName()) } },
            onImport = { launchPicker(context) { importFrom.launch(IMPORT_MIME_TYPES) } },
            onConfirmImport = backupViewModel::onConfirmImport,
            onCancelImport = backupViewModel::onCancelImport,
            onDismissBackup = backupViewModel::onDismiss,
            onRestart = backupViewModel::onRestart,
            onOpenNotificationSettings = {
                val intent = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                try {
                    context.startActivity(intent)
                } catch (e: ActivityNotFoundException) {
                    // No settings app to open: the hints still say what notifications being off means.
                }
            },
        ),
        backup = backup,
        modifier = modifier,
    )
}

/** The MIME type of an export file. */
private const val ZIP_MIME_TYPE = "application/zip"

/** What the open picker offers: zips, however the storage provider labels them. */
private val IMPORT_MIME_TYPES = arrayOf(ZIP_MIME_TYPE, "application/x-zip-compressed", "application/octet-stream")

/** What the open picker offers for google-services.json, however the storage provider labels it. */
private val GEMINI_MIME_TYPES = arrayOf("application/json", "text/plain", "text/*", "application/octet-stream")

/** google-services.json is a few KB; anything much bigger isn't one. */
private const val GEMINI_FILE_MAX_BYTES = 256 * 1024

/** The text of a small picked file, or null when it can't be read or is too big. */
private fun readSmallText(context: Context, uri: Uri): String? = try {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val bytes = input.readNBytes(GEMINI_FILE_MAX_BYTES + 1)
        if (bytes.size > GEMINI_FILE_MAX_BYTES) null else bytes.toString(Charsets.UTF_8)
    }
} catch (e: Exception) {
    null
}

/** ChatGPT's usage page for the signed-in plan. */
private const val MANAGE_USAGE_URL = "https://chatgpt.com/settings/usage"

/**
 * Opens [url] in a Custom Tab (never a WebView), in Sous's own task so the sign-in can bring Sous
 * back. False, with a toast, when there's no browser.
 */
private fun openInCustomTab(context: Context, url: String): Boolean = try {
    CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, url.toUri())
    true
} catch (e: ActivityNotFoundException) {
    Toast.makeText(context, R.string.chatgpt_no_browser, Toast.LENGTH_LONG).show()
    false
}

/** Opens a system file picker; a phone without one gets a toast instead of a crash. */
private fun launchPicker(context: Context, launch: () -> Unit) {
    try {
        launch()
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, R.string.backup_no_file_picker, Toast.LENGTH_LONG).show()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsContent(
    state: SettingsUiState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
    backup: BackupUiState = BackupUiState.Idle,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title), modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        when (state) {
            SettingsUiState.Loading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            is SettingsUiState.Loaded -> Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                MealsSection(state.settings, actions)
                HorizontalDivider(Modifier.padding(top = 8.dp))
                KitchenSection(state.settings, actions)
                HorizontalDivider(Modifier.padding(top = 8.dp))
                PlanningSection(state.settings, actions)
                HorizontalDivider(Modifier.padding(top = 8.dp))
                NutritionSection(state.settings, actions)
                HorizontalDivider(Modifier.padding(top = 8.dp))
                NotificationsSection(state, actions)
                HorizontalDivider(Modifier.padding(top = 8.dp))
                if (state.aiProviders.isNotEmpty()) {
                    AiSection(state, actions)
                    HorizontalDivider(Modifier.padding(top = 8.dp))
                }
                YourDataSection(actions)
                Spacer(Modifier.height(24.dp))
            }
        }
    }
    BackupDialogs(backup, actions)
}

// ---- Sections ----

@Composable
private fun MealsSection(settings: Settings, actions: SettingsActions) {
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    SettingsSection(stringResource(R.string.settings_section_meals)) {
        StepperRow(
            label = stringResource(R.string.settings_dinner_portions),
            supporting = stringResource(R.string.settings_dinner_portions_hint),
            value = settings.dinnerPortions,
            valueText = settings.dinnerPortions.toString(),
            range = StepperSetting.DINNER_PORTIONS.range,
            onStep = { actions.onStep(StepperSetting.DINNER_PORTIONS, it) },
        )
        StepperRow(
            label = stringResource(R.string.settings_lunch_portions),
            value = settings.lunchPortions,
            valueText = settings.lunchPortions.toString(),
            range = StepperSetting.LUNCH_PORTIONS.range,
            onStep = { actions.onStep(StepperSetting.LUNCH_PORTIONS, it) },
        )
        ValueRow(
            label = stringResource(R.string.settings_dinner_time),
            value = formatTime(settings.dinnerTime),
            onClick = { pickingTime = true },
        )
    }
    if (pickingTime) {
        TimeDialog(
            title = stringResource(R.string.settings_dinner_time),
            initial = settings.dinnerTime,
            onDismiss = { pickingTime = false },
            onConfirm = {
                pickingTime = false
                actions.onDinnerTimeChange(it)
            },
        )
    }
}

@Composable
private fun KitchenSection(settings: Settings, actions: SettingsActions) {
    SettingsSection(stringResource(R.string.settings_section_kitchen)) {
        StepperRow(
            label = stringResource(R.string.settings_use_soon_window),
            supporting = stringResource(R.string.settings_use_soon_window_hint),
            value = settings.useSoonWindowDays,
            valueText = days(settings.useSoonWindowDays),
            range = StepperSetting.USE_SOON_WINDOW.range,
            onStep = { actions.onStep(StepperSetting.USE_SOON_WINDOW, it) },
        )
        StepperRow(
            label = stringResource(R.string.settings_max_leftover_days),
            supporting = stringResource(R.string.settings_max_leftover_days_hint),
            value = settings.maxLeftoverDays,
            valueText = days(settings.maxLeftoverDays),
            range = StepperSetting.MAX_LEFTOVER_DAYS.range,
            onStep = { actions.onStep(StepperSetting.MAX_LEFTOVER_DAYS, it) },
        )
        LinkRow(label = stringResource(R.string.settings_catalog), onClick = actions.onOpenCatalog)
        LinkRow(
            label = stringResource(R.string.settings_cuisines_tags),
            supporting = stringResource(R.string.settings_cuisines_tags_hint),
            onClick = actions.onOpenCuisinesAndTags,
        )
        LinkRow(
            label = stringResource(R.string.settings_store_order),
            supporting = stringResource(R.string.settings_store_order_hint),
            onClick = actions.onOpenStoreOrder,
        )
    }
}

/** Which cook-time limit is being picked, if any. */
private enum class CookTimePick { WEEKNIGHT, WEEKEND }

@Composable
private fun PlanningSection(settings: Settings, actions: SettingsActions) {
    var picking by rememberSaveable { mutableStateOf<CookTimePick?>(null) }
    val weeknightLabel = stringResource(R.string.settings_max_cook_weeknights)
    val weekendLabel = stringResource(R.string.settings_max_cook_weekends)
    SettingsSection(stringResource(R.string.settings_section_planning)) {
        ValueRow(weeknightLabel, cookTime(settings.maxCookMinutesWeeknight), onClick = { picking = CookTimePick.WEEKNIGHT })
        ValueRow(weekendLabel, cookTime(settings.maxCookMinutesWeekend), onClick = { picking = CookTimePick.WEEKEND })
        WeekendDays(settings.weekendDays, actions.onToggleWeekendDay)
    }
    when (picking) {
        CookTimePick.WEEKNIGHT -> CookTimeDialog(weeknightLabel, settings.maxCookMinutesWeeknight, onDismiss = { picking = null }) {
            picking = null
            actions.onMaxCookWeeknightChange(it)
        }
        CookTimePick.WEEKEND -> CookTimeDialog(weekendLabel, settings.maxCookMinutesWeekend, onDismiss = { picking = null }) {
            picking = null
            actions.onMaxCookWeekendChange(it)
        }
        null -> Unit
    }
}

@Composable
private fun WeekendDays(selected: Set<DayOfWeek>, onToggle: (DayOfWeek) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    ChipGroupRow(
        label = stringResource(R.string.settings_weekend_days),
        supporting = stringResource(R.string.settings_weekend_days_hint),
        options = DayOfWeek.entries,
        selected = selected,
        optionLabel = { it.getDisplayName(TextStyle.SHORT, locale) },
        onToggle = onToggle,
    )
}

/**
 * Nutrition preferences (#69 AC1): nutrients to favour and to go easy on, nothing picked by
 * default, and the "High in protein" threshold. They nudge suggestions and Plan my week; there
 * is no intake tracking.
 */
@Composable
private fun NutritionSection(settings: Settings, actions: SettingsActions) {
    var editingThreshold by rememberSaveable { mutableStateOf(false) }
    SettingsSection(stringResource(R.string.settings_section_nutrition)) {
        Text(
            text = stringResource(R.string.settings_nutrition_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        ChipGroupRow(
            label = stringResource(R.string.settings_nutrition_favour),
            supporting = stringResource(R.string.settings_nutrition_favour_hint),
            options = Settings.FAVOURABLE_NUTRIENTS,
            selected = settings.favourNutrients,
            optionLabel = { nutrientName(it) },
            onToggle = actions.onToggleFavourNutrient,
        )
        ChipGroupRow(
            label = stringResource(R.string.settings_nutrition_go_easy),
            supporting = stringResource(R.string.settings_nutrition_go_easy_hint),
            options = Settings.GO_EASY_NUTRIENTS,
            selected = settings.goEasyNutrients,
            optionLabel = { nutrientName(it) },
            onToggle = actions.onToggleGoEasyNutrient,
        )
        ValueRow(
            label = stringResource(R.string.settings_nutrition_protein_threshold),
            value = stringResource(R.string.settings_nutrition_protein_threshold_value, settings.proteinThresholdGrams),
            onClick = { editingThreshold = true },
        )
    }
    if (editingThreshold) {
        ProteinThresholdDialog(
            current = settings.proteinThresholdGrams,
            onDismiss = { editingThreshold = false },
            onSave = {
                editingThreshold = false
                actions.onProteinThresholdChange(it)
            },
        )
    }
}

/** Which notification picker is open, if any. */
private enum class NotificationPick { DIGEST_TIME, NUDGE_DAY, NUDGE_TIME }

/**
 * The daily digest (#52): on/off, its time and exact timing; then the weekly nudge (#53): on/off,
 * its day and time. While notifications are blocked the digest shows on Today and the nudge can't
 * show, and a link leads to the system settings that unblock them.
 */
@Composable
private fun NotificationsSection(state: SettingsUiState.Loaded, actions: SettingsActions) {
    val settings = state.settings
    var picking by rememberSaveable { mutableStateOf<NotificationPick?>(null) }
    SettingsSection(stringResource(R.string.settings_section_notifications)) {
        SwitchRow(
            label = stringResource(R.string.settings_digest),
            checked = settings.digestEnabled,
            onCheckedChange = actions.onDigestEnabledChange,
            supporting = stringResource(if (state.digestBlocked) R.string.settings_digest_blocked else R.string.settings_digest_hint),
        )
        if (state.digestBlocked || state.nudgeBlocked) {
            LinkRow(
                label = stringResource(R.string.settings_notification_settings),
                supporting = stringResource(R.string.settings_notification_settings_hint),
                onClick = actions.onOpenNotificationSettings,
            )
        }
        ValueRow(
            label = stringResource(R.string.settings_digest_time),
            value = formatTime(settings.digestTime),
            onClick = { picking = NotificationPick.DIGEST_TIME },
            enabled = settings.digestEnabled,
        )
        SwitchRow(
            label = stringResource(R.string.settings_exact_timing),
            checked = state.exactTiming,
            onCheckedChange = actions.onExactTimingChange,
            supporting = stringResource(
                if (state.exactTiming) R.string.settings_exact_timing_on_hint else R.string.settings_exact_timing_off_hint,
            ),
            enabled = settings.digestEnabled,
        )
        SwitchRow(
            label = stringResource(R.string.settings_nudge),
            checked = settings.weeklyNudgeEnabled,
            onCheckedChange = actions.onNudgeEnabledChange,
            supporting = stringResource(if (state.nudgeBlocked) R.string.settings_nudge_blocked else R.string.settings_nudge_hint),
        )
        ValueRow(
            label = stringResource(R.string.settings_nudge_day),
            value = dayName(settings.weeklyNudgeDay),
            onClick = { picking = NotificationPick.NUDGE_DAY },
            enabled = settings.weeklyNudgeEnabled,
        )
        ValueRow(
            label = stringResource(R.string.settings_nudge_time),
            value = formatTime(settings.weeklyNudgeTime),
            onClick = { picking = NotificationPick.NUDGE_TIME },
            enabled = settings.weeklyNudgeEnabled,
        )
    }
    when (picking) {
        NotificationPick.DIGEST_TIME -> TimeDialog(
            title = stringResource(R.string.settings_digest_time),
            initial = settings.digestTime,
            onDismiss = { picking = null },
            onConfirm = {
                picking = null
                actions.onDigestTimeChange(it)
            },
        )
        NotificationPick.NUDGE_DAY -> DayDialog(
            title = stringResource(R.string.settings_nudge_day),
            current = settings.weeklyNudgeDay,
            onDismiss = { picking = null },
            onChoose = {
                picking = null
                actions.onNudgeDayChange(it)
            },
        )
        NotificationPick.NUDGE_TIME -> TimeDialog(
            title = stringResource(R.string.settings_nudge_time),
            initial = settings.weeklyNudgeTime,
            onDismiss = { picking = null },
            onConfirm = {
                picking = null
                actions.onNudgeTimeChange(it)
            },
        )
        null -> Unit
    }
    when (state.askingFor) {
        NotificationPrompt.DIGEST -> NotificationPromptDialog(
            title = stringResource(R.string.digest_prompt_title),
            body = stringResource(R.string.digest_prompt_body, formatTime(settings.digestTime)),
            onAllow = actions.onAllowNotifications,
            onNotNow = actions.onNotificationPromptDismiss,
        )
        NotificationPrompt.NUDGE -> NotificationPromptDialog(
            title = stringResource(R.string.nudge_prompt_title),
            body = stringResource(R.string.nudge_prompt_body, dayName(settings.weeklyNudgeDay), formatTime(settings.weeklyNudgeTime)),
            onAllow = actions.onAllowNotifications,
            onNotNow = actions.onNotificationPromptDismiss,
        )
        null -> Unit
    }
}

/**
 * AI (#336): the switch, on by default, then each provider with where it runs and whether it can run
 * now; ChatGPT's row (#346) adds its sign-in and Gemini's (#341) its setup. Then the Preferred
 * cloud AI, once there's a choice.
 * Shown only once a provider is installed. Rows dim while AI is off.
 */
@Composable
private fun AiSection(state: SettingsUiState.Loaded, actions: SettingsActions) {
    val enabled = state.settings.aiEnabled
    var choosingCloud by rememberSaveable { mutableStateOf(false) }
    SettingsSection(stringResource(R.string.settings_section_ai)) {
        SwitchRow(
            label = stringResource(R.string.settings_ai),
            checked = enabled,
            onCheckedChange = actions.onAiEnabledChange,
            supporting = stringResource(if (enabled) R.string.settings_ai_hint else R.string.settings_ai_off_hint),
        )
        state.aiProviders.forEach { (provider, availability) ->
            if (provider.cloud == CloudAi.CHATGPT) {
                ChatGptRows(provider.name, availability, state.chatGpt, state.settings.chatGptModel, enabled, actions)
                return@forEach
            }
            if (provider.cloud == CloudAi.GEMINI) {
                GeminiRows(provider.name, availability, state.gemini, enabled, actions.gemini)
                return@forEach
            }
            ListItem(
                headlineContent = { Text(provider.name) },
                supportingContent = {
                    Text(stringResource(R.string.ai_provider_status, aiKind(provider.kind), aiStatus(availability)))
                },
                trailingContent = if (enabled && availability == AiAvailability.NeedsDownload) {
                    { TextButton(onClick = { actions.onAiDownload(provider) }) { Text(stringResource(R.string.ai_download)) } }
                } else {
                    null
                },
                modifier = if (enabled) Modifier else Modifier.alpha(DIMMED_ALPHA),
            )
        }
        if (state.choosesCloudAi) {
            ValueRow(
                label = stringResource(R.string.settings_preferred_cloud_ai),
                value = cloudAiName(state.settings.preferredCloudAi),
                onClick = { choosingCloud = true },
                enabled = enabled,
            )
        }
    }
    if (choosingCloud) {
        CloudAiDialog(
            current = state.settings.preferredCloudAi,
            onDismiss = { choosingCloud = false },
            onChoose = {
                choosingCloud = false
                actions.onPreferredCloudAiChange(it)
            },
        )
    }
}

/**
 * ChatGPT's row: its sign-in and status, with the one action that fits (Sign in, Cancel, Try again,
 * Sign out, or Manage usage at a usage limit), then, while signed in, the Model choice (#347) and
 * Manage usage. Sign in shows the notice first; Sign out asks first.
 */
@Composable
private fun ChatGptRows(
    name: String,
    availability: AiAvailability,
    ui: ChatGptUi,
    chosenModel: String?,
    enabled: Boolean,
    actions: SettingsActions,
) {
    var notice by rememberSaveable { mutableStateOf(false) }
    var choosingModel by rememberSaveable { mutableStateOf(false) }
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    val limit = SignInState.SIGN_IN_LIMIT_MINUTES
    val signedIn = ui.signIn == SignInState.SignedIn
    val quota = signedIn && availability == AiAvailability.Unavailable(AiAvailability.Reason.Quota)
    val status = when (val signIn = ui.signIn) {
        SignInState.Loading -> stringResource(R.string.ai_provider_status, aiKind(AiProvider.Kind.CLOUD), aiStatus(availability))
        SignInState.SignedOut -> stringResource(R.string.chatgpt_status_signed_out)
        SignInState.Waiting -> pluralStringResource(R.plurals.chatgpt_status_waiting, limit, limit)
        SignInState.Finishing -> stringResource(R.string.chatgpt_status_finishing)
        SignInState.TimedOut -> pluralStringResource(R.plurals.chatgpt_status_timed_out, limit, limit)
        is SignInState.Failed -> stringResource(
            when (signIn.reason) {
                SignInFailure.Cancelled -> R.string.chatgpt_status_cancelled
                SignInFailure.Refused -> R.string.chatgpt_status_refused
                SignInFailure.NoPlan -> R.string.chatgpt_status_no_plan
                SignInFailure.Offline -> R.string.chatgpt_status_offline
                SignInFailure.Error -> R.string.chatgpt_status_error
            },
        )
        SignInState.SignedIn -> when {
            quota -> stringResource(R.string.chatgpt_status_quota)
            availability == AiAvailability.Available -> stringResource(R.string.chatgpt_status_ready)
            else -> stringResource(R.string.ai_provider_status, aiKind(AiProvider.Kind.CLOUD), aiStatus(availability))
        }
    }
    val action: Pair<Int, () -> Unit>? = when (ui.signIn) {
        SignInState.Loading, SignInState.Finishing -> null
        SignInState.SignedOut -> R.string.chatgpt_sign_in to { notice = true }
        SignInState.Waiting -> R.string.action_cancel to actions.onChatGptCancel
        SignInState.TimedOut, is SignInState.Failed -> R.string.chatgpt_try_again to actions.onChatGptSignIn
        SignInState.SignedIn -> if (quota) {
            R.string.chatgpt_manage_usage to actions.onChatGptManageUsage
        } else {
            R.string.chatgpt_sign_out to { confirmSignOut = true }
        }
    }
    ListItem(
        headlineContent = { Text(name) },
        supportingContent = {
            Column {
                Text(status)
                if (signedIn) ui.lastModel?.let { Text(stringResource(R.string.chatgpt_last_model, it.served ?: it.requested)) }
            }
        },
        trailingContent = action?.takeIf { enabled }?.let { (label, onClick) ->
            { TextButton(onClick = onClick) { Text(stringResource(label)) } }
        },
        modifier = if (enabled) Modifier else Modifier.alpha(DIMMED_ALPHA),
    )
    if (signedIn && enabled) {
        ValueRow(
            label = stringResource(R.string.chatgpt_model),
            value = when (val shown = ui.modelShown(chosenModel)) {
                ModelShown.Automatic -> stringResource(R.string.chatgpt_model_automatic_hint)
                is ModelShown.Chosen -> shown.label
                is ModelShown.Missing -> stringResource(R.string.chatgpt_model_missing, shown.label)
            },
            onClick = { choosingModel = true },
        )
        if (quota) {
            ActionRow(label = stringResource(R.string.chatgpt_sign_out), supporting = null, onClick = { confirmSignOut = true })
        } else {
            LinkRow(
                label = stringResource(R.string.chatgpt_manage_usage),
                supporting = stringResource(R.string.chatgpt_manage_usage_hint),
                onClick = actions.onChatGptManageUsage,
            )
        }
        if (BuildConfig.DEBUG) {
            // Debug builds only: the router tries the on-device model first, so this reaches ChatGPT directly.
            ActionRow(label = "Test ChatGPT (debug)", supporting = ui.test, onClick = actions.onChatGptTest)
        }
    }
    if (notice) {
        AlertDialog(
            onDismissRequest = { notice = false },
            title = { Text(stringResource(R.string.chatgpt_notice_title)) },
            text = { Text(pluralStringResource(R.plurals.chatgpt_notice_body, limit, limit)) },
            confirmButton = {
                TextButton(onClick = {
                    notice = false
                    actions.onChatGptSignIn()
                }) { Text(stringResource(R.string.chatgpt_notice_continue)) }
            },
            dismissButton = { TextButton(onClick = { notice = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (choosingModel && signedIn) {
        ChatGptModelDialog(
            ui = ui,
            chosen = chosenModel,
            onOpen = actions.onChatGptModelsRefresh,
            onDismiss = { choosingModel = false },
            onChoose = {
                choosingModel = false
                actions.onChatGptModelChange(it)
            },
        )
    }
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text(stringResource(R.string.chatgpt_sign_out_title)) },
            text = { Text(stringResource(R.string.chatgpt_sign_out_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmSignOut = false
                    actions.onChatGptSignOut()
                }) { Text(stringResource(R.string.chatgpt_sign_out)) }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/**
 * Picks the ChatGPT model: Automatic, then the plan's models in its order, fetched again as the dialog
 * opens. A chosen model the list doesn't have shows as Automatic, which is what's used. Choosing saves.
 */
@Composable
private fun ChatGptModelDialog(
    ui: ChatGptUi,
    chosen: String?,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    onChoose: (String?) -> Unit,
) {
    LaunchedEffect(Unit) { onOpen() }
    val selected = (ui.modelShown(chosen) as? ModelShown.Chosen)?.let { chosen }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chatgpt_model)) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                ChoiceRow(
                    label = stringResource(R.string.chatgpt_model_automatic),
                    supporting = stringResource(R.string.chatgpt_model_automatic_detail),
                    selected = selected == null,
                    onClick = { onChoose(null) },
                )
                ui.models?.forEach { model ->
                    ChoiceRow(label = model.label, supporting = null, selected = selected == model.slug, onClick = { onChoose(model.slug) })
                }
                when {
                    ui.modelsLoad == ModelsLoad.LOADING && ui.models == null -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(24.dp))
                        Text(stringResource(R.string.chatgpt_models_loading), modifier = Modifier.padding(start = 16.dp))
                    }
                    ui.modelsLoad == ModelsLoad.FAILED && ui.models == null -> Text(
                        stringResource(R.string.chatgpt_models_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** A radio option in a choice dialog, with an optional second line. */
@Composable
private fun ChoiceRow(label: String, supporting: String?, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 16.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            supporting?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** Picks the preferred cloud AI; choosing saves. */
@Composable
private fun CloudAiDialog(current: CloudAi, onDismiss: () -> Unit, onChoose: (CloudAi) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_preferred_cloud_ai)) },
        text = {
            Column(Modifier.selectableGroup()) {
                CloudAi.entries.forEach { cloud ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(selected = cloud == current, role = Role.RadioButton, onClick = { onChoose(cloud) }),
                    ) {
                        RadioButton(selected = cloud == current, onClick = null)
                        Text(cloudAiName(cloud), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun cloudAiName(cloud: CloudAi): String = stringResource(
    when (cloud) {
        CloudAi.GEMINI -> R.string.cloud_ai_gemini
        CloudAi.CHATGPT -> R.string.cloud_ai_chatgpt
    },
)

@Composable
private fun aiKind(kind: AiProvider.Kind): String = stringResource(
    when (kind) {
        AiProvider.Kind.ON_DEVICE -> R.string.ai_kind_on_device
        AiProvider.Kind.CLOUD -> R.string.ai_kind_cloud
    },
)

@Composable
internal fun aiStatus(availability: AiAvailability): String = when (availability) {
    AiAvailability.Available -> stringResource(R.string.ai_status_ready)
    AiAvailability.NeedsDownload -> stringResource(R.string.ai_status_needs_download)
    is AiAvailability.Downloading -> availability.progress
        ?.let { stringResource(R.string.ai_status_downloading_percent, (it.coerceIn(0f, 1f) * 100).roundToInt()) }
        ?: stringResource(R.string.ai_status_downloading)
    AiAvailability.NeedsConsent -> stringResource(R.string.ai_status_needs_consent)
    is AiAvailability.Unavailable -> stringResource(
        when (availability.reason) {
            AiAvailability.Reason.Off -> R.string.ai_status_off
            AiAvailability.Reason.Offline -> R.string.ai_status_offline
            AiAvailability.Reason.NotSupported -> R.string.ai_status_not_supported
            AiAvailability.Reason.Quota -> R.string.ai_status_quota
            AiAvailability.Reason.NotSignedIn -> R.string.ai_status_not_signed_in
            AiAvailability.Reason.NotSetUp -> R.string.ai_status_not_set_up
        },
    )
}

/** The disabled look for AI provider rows while AI is off: Material's 38% content alpha. */
private const val DIMMED_ALPHA = 0.38f

/** Export everything to a file, or replace everything with one (#56). */
@Composable
private fun YourDataSection(actions: SettingsActions) {
    SettingsSection(stringResource(R.string.settings_section_your_data)) {
        ActionRow(
            label = stringResource(R.string.backup_export),
            supporting = stringResource(R.string.backup_export_hint),
            onClick = actions.onExport,
        )
        ActionRow(
            label = stringResource(R.string.backup_import),
            supporting = stringResource(R.string.backup_import_hint),
            onClick = actions.onImport,
        )
    }
}

/** A row that does something here, rather than opening another screen. */
@Composable
private fun ActionRow(label: String, supporting: String?, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        supportingContent = supporting?.let { { Text(it) } },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    )
}

// ---- Dialogs ----

/** The dialog for where an export or import stands: progress, the import confirmation, a result or an error. */
@Composable
private fun BackupDialogs(state: BackupUiState, actions: SettingsActions) {
    when (state) {
        BackupUiState.Idle -> Unit
        BackupUiState.Exporting -> ProgressDialog(stringResource(R.string.backup_exporting))
        BackupUiState.Checking -> ProgressDialog(stringResource(R.string.backup_checking))
        BackupUiState.Importing -> ProgressDialog(stringResource(R.string.backup_importing))
        is BackupUiState.Exported -> MessageDialog(
            title = stringResource(R.string.backup_exported_title),
            lines = listOfNotNull(
                stringResource(R.string.backup_exported_body, recipeCount(state.recipes), photoCount(state.photos)),
                state.skippedPhotos.takeIf { it > 0 }?.let {
                    pluralStringResource(R.plurals.backup_exported_skipped_photos, it, it)
                },
            ),
            onOk = actions.onDismissBackup,
        )
        is BackupUiState.ExportFailed -> MessageDialog(
            title = stringResource(R.string.backup_export_failed_title),
            lines = listOf(
                stringResource(
                    when (state.reason) {
                        ExportResult.Reason.CantOpenTarget -> R.string.backup_export_failed_cant_open
                        ExportResult.Reason.WriteFailed -> R.string.backup_export_failed_write
                    },
                ),
            ),
            onOk = actions.onDismissBackup,
        )
        is BackupUiState.Confirming -> ConfirmImportDialog(state.summary, actions)
        is BackupUiState.Invalid -> MessageDialog(
            title = stringResource(R.string.backup_invalid_title),
            lines = listOf(
                stringResource(
                    when (state.reason) {
                        ImportValidation.Reason.CantOpen -> R.string.backup_invalid_cant_open
                        ImportValidation.Reason.NotAnExport -> R.string.backup_invalid_not_an_export
                        ImportValidation.Reason.NewerVersion -> R.string.backup_invalid_newer_version
                        ImportValidation.Reason.Corrupt -> R.string.backup_invalid_corrupt
                    },
                ),
                stringResource(R.string.backup_nothing_changed),
            ),
            onOk = actions.onDismissBackup,
        )
        BackupUiState.ImportFailed -> MessageDialog(
            title = stringResource(R.string.backup_import_failed_title),
            lines = listOf(stringResource(R.string.backup_import_failed_body)),
            onOk = actions.onDismissBackup,
        )
        is BackupUiState.Imported -> MessageDialog(
            title = stringResource(R.string.backup_imported_title),
            lines = listOfNotNull(
                stringResource(R.string.backup_imported_body, recipeCount(state.recipes), photoCount(state.photos)),
                stringResource(R.string.backup_imported_photos_later).takeUnless { state.photosRestored },
                stringResource(R.string.backup_imported_settings_kept).takeUnless { state.settingsRestored },
                stringResource(R.string.backup_imported_restart),
            ),
            // The data is replaced whichever way the dialog closes, so every way restarts.
            onOk = actions.onRestart,
        )
    }
}

/** Replace all your data? with what the file holds and when it was made (#56 AC3). */
@Composable
private fun ConfirmImportDialog(summary: ImportSummary, actions: SettingsActions) {
    val locale = LocalConfiguration.current.locales[0]
    val date = summary.exportedAt.atZone(ZoneId.systemDefault()).toLocalDate()
        .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
    AlertDialog(
        onDismissRequest = actions.onCancelImport,
        title = { Text(stringResource(R.string.backup_confirm_title)) },
        text = {
            Column {
                Text(
                    stringResource(
                        R.string.backup_confirm_contents,
                        date,
                        recipeCount(summary.recipes),
                        pluralStringResource(R.plurals.backup_kitchen_items, summary.inventoryItems, summary.inventoryItems),
                        pluralStringResource(R.plurals.backup_meals, summary.meals, summary.meals),
                    ),
                )
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.backup_confirm_warning))
            }
        },
        confirmButton = {
            TextButton(
                onClick = actions.onConfirmImport,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(stringResource(R.string.backup_confirm_replace)) }
        },
        dismissButton = { TextButton(onClick = actions.onCancelImport) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** A spinner with what's happening; it can't be dismissed, since the work can't be stopped half way. */
@Composable
private fun ProgressDialog(message: String) {
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(32.dp))
                Text(message, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 20.dp))
            }
        },
        confirmButton = {},
    )
}

/** A result or an error, one paragraph per line, closed with OK (or back). */
@Composable
private fun MessageDialog(title: String, lines: List<String>, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = onOk,
        title = { Text(title) },
        text = {
            Column {
                lines.forEachIndexed { i, line ->
                    if (i > 0) Spacer(Modifier.height(12.dp))
                    Text(line)
                }
            }
        },
        confirmButton = { TextButton(onClick = onOk) { Text(stringResource(R.string.action_ok)) } },
    )
}

@Composable
private fun recipeCount(count: Int): String = pluralStringResource(R.plurals.backup_recipes, count, count)

@Composable
private fun photoCount(count: Int): String = pluralStringResource(R.plurals.backup_photos, count, count)

/**
 * Explains the digest (in Today's words, #52 AC7) or the weekly nudge before the system
 * notification permission dialog.
 */
@Composable
private fun NotificationPromptDialog(title: String, body: String, onAllow: () -> Unit, onNotNow: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNotNow,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onAllow) { Text(stringResource(R.string.digest_prompt_allow)) } },
        dismissButton = { TextButton(onClick = onNotNow) { Text(stringResource(R.string.digest_prompt_not_now)) } },
    )
}

/** Picks a cook-time limit: No limit or one of [SettingsViewModel.COOK_TIME_CHOICES]. Choosing saves. */
@Composable
private fun CookTimeDialog(title: String, current: Int?, onDismiss: () -> Unit, onChoose: (Int?) -> Unit) {
    // A saved limit that isn't one of the choices is still offered, so it shows as selected.
    val choices = listOf<Int?>(null) + (SettingsViewModel.COOK_TIME_CHOICES + listOfNotNull(current)).distinct().sorted()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                choices.forEach { minutes ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(selected = minutes == current, role = Role.RadioButton, onClick = { onChoose(minutes) }),
                    ) {
                        RadioButton(selected = minutes == current, onClick = null)
                        Text(cookTime(minutes), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Picks a day of the week, Monday first; choosing saves. Setup uses it for the weekly nudge too. */
@Composable
internal fun DayDialog(title: String, current: DayOfWeek, onDismiss: () -> Unit, onChoose: (DayOfWeek) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                DayOfWeek.entries.forEach { day ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(selected = day == current, role = Role.RadioButton, onClick = { onChoose(day) }),
                    ) {
                        RadioButton(selected = day == current, onClick = null)
                        Text(dayName(day), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/**
 * Edits the "High in protein" threshold. Save stays off, and the field says why, until the text
 * is a whole number of grams in [SettingsViewModel.PROTEIN_THRESHOLD_RANGE].
 */
@Composable
private fun ProteinThresholdDialog(current: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var text by rememberSaveable { mutableStateOf(current.toString()) }
    val parsed = SettingsViewModel.parseProteinThreshold(text)
    val range = SettingsViewModel.PROTEIN_THRESHOLD_RANGE
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_nutrition_protein_threshold)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.filter(Char::isDigit).take(MAX_THRESHOLD_DIGITS) },
                label = { Text(stringResource(R.string.settings_nutrition_protein_threshold_field)) },
                suffix = { Text(stringResource(R.string.settings_nutrition_grams)) },
                isError = parsed == null,
                supportingText = if (parsed == null) {
                    { Text(stringResource(R.string.settings_nutrition_protein_threshold_error, range.first, range.last)) }
                } else {
                    null
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { parsed?.let(onSave) }),
            )
        },
        confirmButton = {
            TextButton(onClick = { parsed?.let(onSave) }, enabled = parsed != null) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Room for one digit past the largest threshold, so an out-of-range number shows its error. */
private const val MAX_THRESHOLD_DIGITS = 4

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(title: String, initial: LocalTime, onDismiss: () -> Unit, onConfirm: (LocalTime) -> Unit) {
    val state = rememberTimePickerState(
        initialHour = initial.hour,
        initialMinute = initial.minute,
        is24Hour = DateFormat.is24HourFormat(LocalContext.current),
    )
    TimePickerDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        confirmButton = {
            TextButton(onClick = { onConfirm(LocalTime.of(state.hour, state.minute)) }) { Text(stringResource(R.string.action_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    ) {
        TimePicker(state)
    }
}

// ---- Formatting ----

/** How Settings names a nutrient that can be favoured or gone easy on. */
@Composable
private fun nutrientName(nutrient: Nutrient): String = stringResource(
    when (nutrient) {
        Nutrient.FIBRE -> R.string.settings_nutrient_fibre
        Nutrient.IRON -> R.string.settings_nutrient_iron
        Nutrient.CALCIUM -> R.string.settings_nutrient_calcium
        Nutrient.PROTEIN -> R.string.settings_nutrient_protein
        Nutrient.SODIUM -> R.string.settings_nutrient_sodium
        Nutrient.SUGARS -> R.string.settings_nutrient_sugars
        Nutrient.SAT_TRANS_FAT -> R.string.settings_nutrient_sat_trans_fat
        else -> error("$nutrient can't be favoured or gone easy on")
    },
)

@Composable
private fun days(count: Int): String = pluralStringResource(R.plurals.settings_days, count, count)

@Composable
private fun cookTime(minutes: Int?): String =
    if (minutes == null) stringResource(R.string.settings_no_limit) else stringResource(R.string.settings_minutes, minutes)

/** [day]'s full name in the app's language: Sunday. */
@Composable
internal fun dayName(day: DayOfWeek): String = day.getDisplayName(TextStyle.FULL, LocalConfiguration.current.locales[0])

/** [time] as the phone shows times: 18:00 with the 24-hour clock on, else 6:00 PM. */
@Composable
private fun formatTime(time: LocalTime): String {
    val pattern = if (DateFormat.is24HourFormat(LocalContext.current)) "H:mm" else "h:mm a"
    return time.format(DateTimeFormatter.ofPattern(pattern, LocalConfiguration.current.locales[0]))
}

// ---- Previews ----

@PreviewLightDark
@Composable
private fun ConfirmImportPreview() {
    SousTheme {
        SettingsContent(
            state = SettingsUiState.Loaded(Settings(dinnerPortions = 4)),
            actions = SettingsActions({}, { _, _ -> }, {}, {}, {}, {}, {}, {}, {}),
            backup = BackupUiState.Confirming(ImportSummary(42, 18, 9, Instant.parse("2026-12-12T18:00:00Z"))),
        )
    }
}

@PreviewLightDark
@Composable
private fun SettingsPreview() {
    SousTheme {
        SettingsContent(
            state = SettingsUiState.Loaded(Settings(dinnerPortions = 4)),
            actions = SettingsActions({}, { _, _ -> }, {}, {}, {}, {}, {}, {}, {}),
        )
    }
}
