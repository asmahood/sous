package com.asmahood.sous.ui.settings

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.asmahood.sous.BuildConfig
import com.asmahood.sous.R
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.gemini.GeminiNoticeDialog
import com.asmahood.sous.ai.gemini.GeminiProblem
import com.asmahood.sous.ai.gemini.GeminiState
import com.asmahood.sous.ai.gemini.GeminiUsage

/**
 * Which model answers (#352): "Last answered by …", or "Daily limit reached on …, using …" while a
 * model is out for the day. Null before anything answered and nothing is out.
 */
@Composable
private fun usageLine(usage: GeminiUsage): String? {
    val limited = usage.dailyLimited.map { it.label }
    val answered = usage.answeredBy?.takeIf { it !in usage.dailyLimited }?.label
    if (limited.isEmpty()) return answered?.let { stringResource(R.string.gemini_last_model, it) }
    val names = limited.dropLast(1).takeIf { it.isNotEmpty() }
        ?.let { stringResource(R.string.gemini_models_and, it.joinToString(", "), limited.last()) }
        ?: limited.single()
    return if (answered != null) {
        stringResource(R.string.gemini_daily_limit_using, names, answered)
    } else {
        stringResource(R.string.gemini_daily_limit, names)
    }
}

/** What Gemini's rows can do; the screen wires each to [SettingsViewModel]. */
internal data class GeminiActions(
    /** Choose google-services.json: the system open picker. */
    val onChooseFile: () -> Unit = {},
    /** Save on Enter the values. */
    val onValues: (projectId: String, appId: String, apiKey: String) -> Unit = { _, _, _ -> },
    val onSetupErrorDismiss: () -> Unit = {},
    /** Turn on: shows the notice. */
    val onTurnOn: () -> Unit = {},
    val onNoticeAccept: () -> Unit = {},
    val onNoticeDismiss: () -> Unit = {},
    val onTurnOff: () -> Unit = {},
    val onRemove: () -> Unit = {},
    /** Debug builds: one test request to Gemini. */
    val onTest: () -> Unit = {},
)

/**
 * Gemini's rows (#341): its status with the one action that fits (Set up, Turn on, Turn off, or Set
 * up again after the project refused a request); once set up, this phone's App Check token to copy
 * into the Firebase console, and Remove setup. Set up asks for a google-services.json or the values,
 * then shows the one-time notice.
 */
@Composable
internal fun GeminiRows(
    name: String,
    availability: AiAvailability,
    ui: GeminiUi,
    enabled: Boolean,
    actions: GeminiActions,
) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    var entering by rememberSaveable { mutableStateOf(false) }
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    val state = ui.state
    val cloud = stringResource(R.string.ai_kind_cloud)
    val status = when (state) {
        GeminiState.Loading -> null
        GeminiState.NotSetUp -> stringResource(R.string.ai_provider_status, cloud, stringResource(R.string.ai_status_not_set_up))
        is GeminiState.SetUp -> when (state.problem) {
            GeminiProblem.KEY_REFUSED -> stringResource(R.string.gemini_problem_key_refused)
            GeminiProblem.APP_CHECK_REFUSED -> stringResource(R.string.gemini_problem_app_check)
            GeminiProblem.NOT_ENABLED -> stringResource(R.string.gemini_problem_not_enabled)
            null -> if (state.accepted && availability == AiAvailability.Available) {
                stringResource(R.string.gemini_status_free)
            } else {
                stringResource(R.string.ai_provider_status, cloud, aiStatus(availability))
            }
        }
    }
    val action: Pair<Int, () -> Unit>? = when (state) {
        GeminiState.Loading -> null
        GeminiState.NotSetUp -> R.string.gemini_set_up to { choosing = true }
        is GeminiState.SetUp -> when {
            state.problem != null -> R.string.gemini_set_up to { choosing = true }
            state.accepted -> R.string.gemini_turn_off to actions.onTurnOff
            else -> R.string.gemini_turn_on to actions.onTurnOn
        }
    }
    val usage = if (state is GeminiState.SetUp && state.problem == null && state.accepted &&
        availability == AiAvailability.Available
    ) {
        usageLine(ui.usage)
    } else {
        null
    }
    ListItem(
        headlineContent = { Text(name) },
        supportingContent = status?.let {
            {
                Column {
                    Text(it)
                    usage?.let { line -> Text(line) }
                }
            }
        },
        trailingContent = action?.takeIf { enabled }?.let { (label, onClick) ->
            { TextButton(onClick = onClick) { Text(stringResource(label)) } }
        },
        modifier = if (enabled) Modifier else Modifier.alpha(DIMMED),
    )
    if (state is GeminiState.SetUp && enabled) {
        AppCheckRow(ui.appCheckSecret)
        ListItem(
            headlineContent = { Text(stringResource(R.string.gemini_remove)) },
            modifier = Modifier.clickable(role = Role.Button) { confirmRemove = true },
        )
        if (BuildConfig.DEBUG && state.accepted) {
            // Debug builds only: the router tries the on-device model first, so this reaches Gemini directly.
            ListItem(
                headlineContent = { Text("Test Gemini (debug)") },
                supportingContent = ui.test?.let { { Text(it) } },
                modifier = Modifier.clickable(role = Role.Button, onClick = actions.onTest),
            )
        }
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.gemini_setup_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.gemini_setup_body))
                    TextButton(onClick = {
                        choosing = false
                        actions.onChooseFile()
                    }) { Text(stringResource(R.string.gemini_setup_choose_file)) }
                    TextButton(onClick = {
                        choosing = false
                        entering = true
                    }) { Text(stringResource(R.string.gemini_setup_enter_values)) }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (entering) {
        ValuesDialog(
            onDismiss = { entering = false },
            onSave = { projectId, appId, apiKey ->
                entering = false
                actions.onValues(projectId, appId, apiKey)
            },
        )
    }
    ui.setupError?.let { error ->
        AlertDialog(
            onDismissRequest = actions.onSetupErrorDismiss,
            title = { Text(stringResource(R.string.gemini_setup_error_title)) },
            text = { Text(setupErrorText(error)) },
            confirmButton = { TextButton(onClick = actions.onSetupErrorDismiss) { Text(stringResource(R.string.action_ok)) } },
        )
    }
    if (ui.askingNotice) {
        GeminiNoticeDialog(onTurnOn = actions.onNoticeAccept, onNotNow = actions.onNoticeDismiss)
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.gemini_remove_title)) },
            text = { Text(stringResource(R.string.gemini_remove_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    actions.onRemove()
                }) { Text(stringResource(R.string.gemini_remove_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** This phone's App Check token, with Copy; marked sensitive so the clipboard preview hides it. */
@Composable
private fun AppCheckRow(secret: String?) {
    val context = LocalContext.current
    ListItem(
        headlineContent = { Text(stringResource(R.string.gemini_app_check_token)) },
        supportingContent = {
            Column {
                Text(secret ?: stringResource(R.string.gemini_app_check_unavailable))
                Text(stringResource(R.string.gemini_app_check_hint))
            }
        },
        trailingContent = secret?.let {
            { TextButton(onClick = { copySensitive(context, it) }) { Text(stringResource(R.string.gemini_copy)) } }
        },
    )
}

/** The three values, typed in; the API key is hidden as it's typed. None of them is offered to autofill. */
@Composable
private fun ValuesDialog(onDismiss: () -> Unit, onSave: (String, String, String) -> Unit) {
    var projectId by rememberSaveable { mutableStateOf("") }
    var appId by rememberSaveable { mutableStateOf("") }
    var apiKey by rememberSaveable { mutableStateOf("") }
    val filled = projectId.isNotBlank() && appId.isNotBlank() && apiKey.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gemini_setup_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ValueField(R.string.gemini_values_project_id, projectId, { projectId = it }, PROJECT_TAG)
                ValueField(R.string.gemini_values_app_id, appId, { appId = it }, APP_TAG)
                ValueField(R.string.gemini_values_api_key, apiKey, { apiKey = it }, KEY_TAG, secret = true)
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(projectId, appId, apiKey) }, enabled = filled) {
                Text(stringResource(R.string.gemini_values_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun ValueField(label: Int, value: String, onChange: (String) -> Unit, tag: String, secret: Boolean = false) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.trim()) },
        label = { Text(stringResource(label)) },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = if (secret) KeyboardType.Password else KeyboardType.Ascii,
            imeAction = ImeAction.Next,
        ),
        // Not for autofill: a password manager must never offer to save (or fill) these values.
        modifier = Modifier.fillMaxWidth().testTag(tag).semantics { contentDataType = ContentDataType.None },
    )
}

@Composable
private fun setupErrorText(error: GeminiSetupError): String = when (error) {
    GeminiSetupError.UNREADABLE -> stringResource(R.string.gemini_setup_error_unreadable)
    GeminiSetupError.NOT_GOOGLE_SERVICES -> stringResource(R.string.gemini_setup_error_not_file)
    GeminiSetupError.NO_APP_FOR_PACKAGE -> stringResource(R.string.gemini_setup_error_no_app, BuildConfig.APPLICATION_ID)
    GeminiSetupError.PROJECT_ID -> stringResource(R.string.gemini_setup_error_project_id)
    GeminiSetupError.APP_ID -> stringResource(R.string.gemini_setup_error_app_id)
    GeminiSetupError.API_KEY -> stringResource(R.string.gemini_setup_error_api_key)
}

private fun copySensitive(context: Context, text: String) {
    val clip = ClipData.newPlainText("App Check token", text)
    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
}

/** The disabled look while AI is off: Material's 38% content alpha. */
private const val DIMMED = 0.38f

internal const val PROJECT_TAG = "gemini_project_id"
internal const val APP_TAG = "gemini_app_id"
internal const val KEY_TAG = "gemini_api_key"
