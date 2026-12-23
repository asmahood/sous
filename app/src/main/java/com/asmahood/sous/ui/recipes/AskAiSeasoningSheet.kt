package com.asmahood.sous.ui.recipes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.ui.components.AiWaitHintText
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.theme.extendedColors

/** What the Ask AI sheet does on the user's taps (#390). */
data class AskAiSeasoningActions(
    val onUse: (Int) -> Unit = {},
    val onTryAgain: () -> Unit = {},
    val onDismiss: () -> Unit = {},
    val onConfirmHours: (Double) -> Unit = {},
    val onSkipHours: () -> Unit = {},
    val onDismissHours: () -> Unit = {},
)

/**
 * Ask AI for a dish's seasoning (#390), for a host showing the seasoning picker: its picker's
 * `onAskAi` is [AskAiSeasoningViewModel.open] while [AskAiSeasoningViewModel.available]. This shows
 * the sheet over the picker while it's open, and hands the recipe id chosen to [onChoose], the same
 * choice the picker makes.
 */
@Composable
internal fun AskAiSeasoningHost(viewModel: AskAiSeasoningViewModel, onChoose: (Long?) -> Unit) {
    val sheet by viewModel.sheet.collectAsStateWithLifecycle()
    val currentOnChoose by rememberUpdatedState(onChoose)
    LaunchedEffect(viewModel) { viewModel.chosen.collect { currentOnChoose(it) } }
    sheet?.let {
        AskAiSeasoningSheet(
            it,
            AskAiSeasoningActions(
                onUse = viewModel::onUse,
                onTryAgain = viewModel::onTryAgain,
                onDismiss = viewModel::onDismiss,
                onConfirmHours = viewModel::onConfirmHours,
                onSkipHours = viewModel::onSkipHours,
                onDismissHours = viewModel::onDismissHours,
            ),
        )
    }
}

/**
 * The Ask AI sheet (#390, design section 6): the request running with Cancel, then up to 3 ideas,
 * each from the library or new (with its ingredients, stock status, steps and suggested marinate
 * time) and a reason, each with Use this; or none, or what went wrong, with Try again. A new
 * marinade on a dish with no time first asks "Marinate <dish> for N hours?".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AskAiSeasoningSheet(sheet: AskAiSheet, actions: AskAiSeasoningActions) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = actions.onDismiss, sheetState = sheetState) {
        AskAiSeasoningContent(sheet, actions)
    }
    (sheet as? AskAiSheet.Ideas)?.hours?.let { HoursDialog(it, actions) }
}

@Composable
internal fun AskAiSeasoningContent(sheet: AskAiSheet, actions: AskAiSeasoningActions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.recipe_ask_ai_title, stringResource(sheet.kind.words.title)),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        when (sheet) {
            is AskAiSheet.Asking -> {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            sheet.model?.let { stringResource(R.string.recipe_ask_ai_asking, it) }
                                ?: stringResource(R.string.recipe_ask_ai_asking_ai),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        AiWaitHintText(sheet.hint)
                    }
                }
                Buttons { TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.action_cancel)) } }
            }
            is AskAiSheet.Ideas -> {
                Text(sheet.dish, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                sheet.ideas.forEachIndexed { index, idea ->
                    if (index > 0) HorizontalDivider()
                    IdeaCard(idea, enabled = !sheet.busy, onUse = { actions.onUse(index) })
                }
                if (sheet.saveFailed) {
                    Text(
                        stringResource(R.string.recipe_ask_ai_save_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    stringResource(R.string.recipe_ask_ai_disclaimer),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            is AskAiSheet.NoIdeas -> Retry(
                stringResource(if (sheet.allDropped) R.string.recipe_ask_ai_all_dropped else R.string.recipe_ask_ai_none),
                actions,
            )
            is AskAiSheet.Failed -> Retry(stringResource(R.string.recipe_ask_ai_failed), actions)
            is AskAiSheet.Unavailable -> {
                Text(stringResource(sheet.reason ?: R.string.recipe_ask_ai_unavailable), style = MaterialTheme.typography.bodyLarge)
                Buttons { TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.recipe_ai_substitute_close)) } }
            }
        }
    }
}

@Composable
private fun Retry(text: String, actions: AskAiSeasoningActions) {
    Text(text, style = MaterialTheme.typography.bodyLarge)
    Buttons {
        TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.recipe_ai_substitute_close)) }
        TextButton(onClick = actions.onTryAgain) { Text(stringResource(R.string.recipe_ai_substitute_try_again)) }
    }
}

@Composable
private fun Buttons(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) { content() }
}

@Composable
private fun IdeaCard(idea: SeasoningIdeaView, enabled: Boolean, onUse: () -> Unit) {
    val ready = MaterialTheme.extendedColors.ready.color
    val bad = MaterialTheme.colorScheme.error
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(if (idea.fromLibrary) R.string.recipe_ask_ai_from_library else R.string.recipe_ask_ai_new_idea),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(idea.name, style = MaterialTheme.typography.titleMedium)
        idea.reason?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (!idea.fromLibrary) {
            Text(
                if (idea.missing.isEmpty()) {
                    stringResource(R.string.recipe_ai_rub_ready)
                } else {
                    pluralStringResource(R.plurals.recipe_ai_rub_missing, idea.missing.size, idea.missing.size, idea.missing.joinToString(", ") { it.inSentence() })
                },
                style = MaterialTheme.typography.labelLarge,
                color = if (idea.missing.isEmpty()) ready else bad,
            )
            idea.lines.forEach { line -> DraftLineRow(line) }
            idea.steps.forEachIndexed { index, step ->
                Row {
                    Text(
                        "${index + 1}.",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.width(24.dp),
                    )
                    Text(step, style = MaterialTheme.typography.bodyMedium)
                }
            }
            idea.marinateHours?.let { hours ->
                val text = hoursText(hours)
                Text(
                    stringResource(if (idea.dishHoursWin) R.string.recipe_ask_ai_hours_dish_wins else R.string.recipe_ask_ai_hours_suggested, text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            FilledTonalButton(onClick = onUse, enabled = enabled) { Text(stringResource(R.string.recipe_ask_ai_use)) }
        }
    }
}

/** "4 hours", "1.5 hours", "1 hour". */
@Composable
private fun hoursText(hours: Double): String =
    pluralStringResource(R.plurals.recipe_ask_ai_hours, if (hours == 1.0) 1 else 2, RecipeFormFields.formatHours(hours))

/** "Marinate <dish> for N hours?" with the hours to edit, OK and Skip (#390). */
@Composable
private fun HoursDialog(prompt: HoursPrompt, actions: AskAiSeasoningActions) {
    var text by rememberSaveable(prompt) { mutableStateOf(RecipeFormFields.formatHours(prompt.hours)) }
    val hours = RecipeFormFields.parseHours(text)?.takeIf { it > 0 }
    AlertDialog(
        onDismissRequest = actions.onDismissHours,
        title = { Text(stringResource(R.string.recipe_ask_ai_hours_title, prompt.dish, hoursText(hours ?: prompt.hours))) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.recipe_ask_ai_hours_body))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = RecipeFormFields.hoursText(it) },
                    label = { Text(stringResource(R.string.recipe_ask_ai_hours_field)) },
                    singleLine = true,
                    isError = hours == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { hours?.let(actions.onConfirmHours) }, enabled = hours != null) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = { TextButton(onClick = actions.onSkipHours) { Text(stringResource(R.string.recipe_ask_ai_hours_skip)) } },
    )
}

@Preview
@Composable
private fun AskAiSeasoningIdeasPreview() {
    SousTheme {
        AskAiSeasoningContent(
            AskAiSheet.Ideas(
                kind = Seasoning.MARINATED,
                dish = "Chicken thighs",
                ideas = listOf(
                    SeasoningIdeaView("Lemon herb marinade", "Bright and quick for thighs on the grill.", fromLibrary = true),
                    SeasoningIdeaView(
                        "Smoky paprika marinade",
                        "Uses your paprika and garlic; good on a hot grill.",
                        fromLibrary = false,
                        lines = listOf(DraftLine("2 tbsp olive oil", DraftLineStatus.InStock)),
                        steps = listOf("Mix everything."),
                        marinateHours = 4.0,
                    ),
                ),
            ),
            AskAiSeasoningActions(),
        )
    }
}
