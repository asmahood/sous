package com.asmahood.sous.ui.setup

import android.Manifest
import android.content.res.Configuration
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import com.asmahood.sous.R
import com.asmahood.sous.ui.settings.DayDialog
import com.asmahood.sous.ui.settings.StepperRow
import com.asmahood.sous.ui.settings.dayName
import com.asmahood.sous.ui.theme.SousTheme
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * First-launch setup (#54 AC2, #19 AC5), shown until setup is completed or skipped: dinner
 * portions, the daily digest and weekly nudge, then stocking the kitchen with bulk add ([onSetUp]). Skipping at
 * any step calls [onSkipped] once it's saved.
 */
@Composable
fun SetupScreen(
    onSetUp: () -> Unit,
    onSkipped: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SetupViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val currentOnSkipped by rememberUpdatedState(onSkipped)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state.isSkipped) {
        if (!state.isSkipped) return@LaunchedEffect
        lifecycle.withResumed {}
        currentOnSkipped()
    }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.onNotificationsAnswered(granted)
    }
    LaunchedEffect(viewModel) {
        viewModel.askNotifications.collect { askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }
    // Back walks back through the steps; on the first, it leaves the app.
    BackHandler(enabled = state.step != SetupStep.PORTIONS) { viewModel.back() }
    SetupScreen(
        state = state,
        actions = SetupActions(
            onStepPortions = viewModel::stepPortions,
            onDigestEnabledChange = viewModel::setDigestEnabled,
            onDigestTimeChange = viewModel::setDigestTime,
            onNudgeEnabledChange = viewModel::setNudgeEnabled,
            onNudgeDayChange = viewModel::setNudgeDay,
            onNudgeTimeChange = viewModel::setNudgeTime,
            onNext = viewModel::next,
            onSetUp = onSetUp,
            onSkip = viewModel::skip,
        ),
        modifier = modifier,
    )
}

/** What setup's controls do. */
internal data class SetupActions(
    val onStepPortions: (Int) -> Unit = {},
    val onDigestEnabledChange: (Boolean) -> Unit = {},
    val onDigestTimeChange: (LocalTime) -> Unit = {},
    val onNudgeEnabledChange: (Boolean) -> Unit = {},
    val onNudgeDayChange: (DayOfWeek) -> Unit = {},
    val onNudgeTimeChange: (LocalTime) -> Unit = {},
    val onNext: () -> Unit = {},
    /** Stock the kitchen with bulk add. */
    val onSetUp: () -> Unit = {},
    val onSkip: () -> Unit = {},
)

@Composable
internal fun SetupScreen(state: SetupUiState, actions: SetupActions, modifier: Modifier = Modifier) {
    val leaving = state.isSkipping || state.isSkipped
    Scaffold(modifier = modifier) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            Text(
                text = stringResource(R.string.setup_step, state.step.ordinal + 1, SetupStep.entries.size),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                when (state.step) {
                    SetupStep.PORTIONS -> PortionsStep(state, actions)
                    SetupStep.DIGEST -> DigestStep(state, actions)
                    SetupStep.KITCHEN -> StepHeader(R.drawable.ic_kitchen, R.string.setup_kitchen_title, R.string.setup_body)
                }
            }
            if (state.step == SetupStep.KITCHEN) {
                Button(onClick = actions.onSetUp, enabled = !leaving, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.setup_action_set_up))
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = actions.onSkip, enabled = !leaving, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.setup_action_skip))
                }
                Hint(R.string.setup_skip_hint)
            } else {
                Button(onClick = actions.onNext, enabled = state.canAct, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.setup_action_next))
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = actions.onSkip, enabled = !leaving, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.setup_action_skip_setup))
                }
                Hint(R.string.setup_skip_setup_hint)
            }
        }
    }
}

@Composable
private fun ColumnScope.PortionsStep(state: SetupUiState, actions: SetupActions) {
    StepHeader(R.drawable.ic_nutrition, R.string.setup_title, R.string.setup_portions_body)
    Spacer(Modifier.height(16.dp))
    StepperRow(
        label = stringResource(R.string.settings_dinner_portions),
        value = state.portions,
        valueText = state.portions.toString(),
        range = SetupViewModel.PORTIONS_RANGE,
        onStep = actions.onStepPortions,
    )
}

/** Which picker the digest step has open, if any. */
private enum class DigestStepPick { DIGEST_TIME, NUDGE_DAY, NUDGE_TIME }

/** The daily digest, and the weekly nudge offered off (#53 AC4); one permission prompt covers both. */
@Composable
private fun ColumnScope.DigestStep(state: SetupUiState, actions: SetupActions) {
    var choosing by rememberSaveable { mutableStateOf<DigestStepPick?>(null) }
    StepHeader(R.drawable.ic_notification, R.string.setup_digest_title, R.string.setup_digest_body)
    Spacer(Modifier.height(16.dp))
    val transparent = ListItemDefaults.colors(containerColor = Color.Transparent)
    ListItem(
        headlineContent = { Text(stringResource(R.string.setup_digest_switch)) },
        trailingContent = { Switch(checked = state.digestEnabled, onCheckedChange = null) },
        colors = transparent,
        modifier = Modifier.toggleable(
            value = state.digestEnabled,
            enabled = state.canAct,
            role = Role.Switch,
            onValueChange = actions.onDigestEnabledChange,
        ),
    )
    if (state.digestEnabled) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.setup_digest_time)) },
            supportingContent = { Text(formatTime(state.digestTime)) },
            colors = transparent,
            modifier = Modifier.clickable(enabled = state.canAct, role = Role.Button) { choosing = DigestStepPick.DIGEST_TIME },
        )
    }
    Spacer(Modifier.height(8.dp))
    ListItem(
        headlineContent = { Text(stringResource(R.string.setup_nudge_switch)) },
        supportingContent = { Text(stringResource(R.string.setup_nudge_hint)) },
        trailingContent = { Switch(checked = state.nudgeEnabled, onCheckedChange = null) },
        colors = transparent,
        modifier = Modifier.toggleable(
            value = state.nudgeEnabled,
            enabled = state.canAct,
            role = Role.Switch,
            onValueChange = actions.onNudgeEnabledChange,
        ),
    )
    if (state.nudgeEnabled) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.setup_nudge_day)) },
            supportingContent = { Text(dayName(state.nudgeDay)) },
            colors = transparent,
            modifier = Modifier.clickable(enabled = state.canAct, role = Role.Button) { choosing = DigestStepPick.NUDGE_DAY },
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.setup_digest_time)) },
            supportingContent = { Text(formatTime(state.nudgeTime)) },
            colors = transparent,
            modifier = Modifier.clickable(enabled = state.canAct, role = Role.Button) { choosing = DigestStepPick.NUDGE_TIME },
        )
    }
    val declined = when {
        !state.notificationsDeclined -> null
        state.digestEnabled -> R.string.setup_digest_declined
        state.nudgeEnabled -> R.string.setup_nudge_declined
        else -> null
    }
    if (declined != null) {
        Text(
            text = stringResource(declined),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
    when (choosing) {
        DigestStepPick.DIGEST_TIME -> TimeDialog(
            title = stringResource(R.string.setup_digest_time_title),
            initial = state.digestTime,
            onDismiss = { choosing = null },
            onConfirm = {
                choosing = null
                actions.onDigestTimeChange(it)
            },
        )
        DigestStepPick.NUDGE_DAY -> DayDialog(
            title = stringResource(R.string.setup_nudge_day),
            current = state.nudgeDay,
            onDismiss = { choosing = null },
            onChoose = {
                choosing = null
                actions.onNudgeDayChange(it)
            },
        )
        DigestStepPick.NUDGE_TIME -> TimeDialog(
            title = stringResource(R.string.setup_nudge_time_title),
            initial = state.nudgeTime,
            onDismiss = { choosing = null },
            onConfirm = {
                choosing = null
                actions.onNudgeTimeChange(it)
            },
        )
        null -> Unit
    }
}

/** A step's icon, title and explanation. */
@Composable
private fun StepHeader(@DrawableRes icon: Int, @StringRes title: Int, @StringRes body: Int) {
    Box(
        modifier = Modifier
            .size(96.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
    Spacer(Modifier.height(24.dp))
    Text(
        text = stringResource(title),
        style = MaterialTheme.typography.headlineMedium,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { heading() },
    )
    Spacer(Modifier.height(12.dp))
    Text(
        text = stringResource(body),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun Hint(@StringRes text: Int) {
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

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

/** [time] as the phone shows times: 18:00 with the 24-hour clock on, else 6:00 PM. */
@Composable
private fun formatTime(time: LocalTime): String {
    val pattern = if (DateFormat.is24HourFormat(LocalContext.current)) "H:mm" else "h:mm a"
    return time.format(DateTimeFormatter.ofPattern(pattern, LocalConfiguration.current.locales[0]))
}

@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Light", uiMode = Configuration.UI_MODE_NIGHT_NO)
@Composable
private fun SetupScreenPreview() {
    SousTheme {
        SetupScreen(SetupUiState(isLoading = false), SetupActions())
    }
}

@Preview(name = "Digest and nudge on", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SetupNudgePreview() {
    SousTheme {
        SetupScreen(SetupUiState(step = SetupStep.DIGEST, isLoading = false, nudgeEnabled = true), SetupActions())
    }
}

@Preview(name = "Digest, declined", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SetupDigestPreview() {
    SousTheme {
        SetupScreen(SetupUiState(step = SetupStep.DIGEST, isLoading = false, notificationsDeclined = true), SetupActions())
    }
}
