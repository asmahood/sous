package com.asmahood.sous.ui.recipes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.theme.extendedColors

/** What the Suggest a rub sheet's controls do. */
internal data class SuggestRubActions(
    val onProteinChange: (Protein?) -> Unit = {},
    val onCuisineChange: (String?) -> Unit = {},
    /** Suggest, and Try again. */
    val onSuggest: () -> Unit = {},
    /** The running request's Cancel: back to the setup. */
    val onCancel: () -> Unit = {},
    /** Close, or the sheet dismissed. */
    val onDismiss: () -> Unit = {},
    /** An idea's Save: its index. */
    val onSave: (Int) -> Unit = {},
)

/**
 * Shows [viewModel]'s Suggest a rub sheet while it's open, and opens the recipe form with the token
 * of an idea saved ([onOpenForm]).
 */
@Composable
internal fun SuggestRubHost(viewModel: SuggestRubViewModel, onOpenForm: (String) -> Unit) {
    val sheet by viewModel.sheet.collectAsStateWithLifecycle()
    val currentOnOpenForm by rememberUpdatedState(onOpenForm)
    LaunchedEffect(viewModel) { viewModel.openForm.collect { currentOnOpenForm(it) } }
    sheet?.let {
        SuggestRubSheetView(
            it,
            SuggestRubActions(
                onProteinChange = viewModel::onProteinChange,
                onCuisineChange = viewModel::onCuisineChange,
                onSuggest = viewModel::onSuggest,
                onCancel = viewModel::onCancel,
                onDismiss = viewModel::onDismiss,
                onSave = viewModel::onSave,
            ),
        )
    }
}

/**
 * The Suggest a rub (or marinade) sheet (#51 AC2, AC3): the setup (the base, a protein to pick from
 * the library, a cuisine to pick), then the request running with Cancel, then up to 3 ideas with
 * their ingredients, stock status, steps and what they suit, each to save; or none, or what went
 * wrong. Dismissing it cancels a running request.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SuggestRubSheetView(sheet: SuggestRubSheet, actions: SuggestRubActions) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val marinade = sheet.type == RecipeType.MARINADE
    ModalBottomSheet(onDismissRequest = actions.onDismiss, sheetState = sheetState) {
        SuggestRubContent(sheet, actions, marinade)
    }
}

@Composable
private fun SuggestRubContent(sheet: SuggestRubSheet, actions: SuggestRubActions, marinade: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(if (marinade) R.string.recipe_ai_rub_title_marinade else R.string.recipe_ai_rub_title_rub),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        when (sheet) {
            is SuggestRubSheet.Setup -> Setup(sheet, actions)
            is SuggestRubSheet.Asking -> {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            sheet.model?.let { stringResource(R.string.recipe_ai_rub_asking, it) }
                                ?: stringResource(R.string.recipe_ai_rub_asking_ai),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            stringResource(R.string.recipe_ai_substitute_asking_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Buttons { TextButton(onClick = actions.onCancel) { Text(stringResource(R.string.action_cancel)) } }
            }
            is SuggestRubSheet.Ideas -> {
                sheet.ideas.forEachIndexed { index, idea ->
                    if (index > 0) HorizontalDivider()
                    IdeaCard(idea, marinade, onSave = { actions.onSave(index) })
                }
                Text(
                    stringResource(R.string.recipe_ai_rub_disclaimer),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            is SuggestRubSheet.NoIdeas -> Retry(stringResource(R.string.recipe_ai_rub_none), actions)
            is SuggestRubSheet.Failed -> Retry(stringResource(R.string.recipe_ai_rub_failed), actions)
            is SuggestRubSheet.Unavailable -> {
                Text(
                    stringResource(sheet.reason ?: if (marinade) R.string.recipe_ai_rub_unavailable_marinade else R.string.recipe_ai_rub_unavailable_rub),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Buttons { TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.recipe_ai_substitute_close)) } }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Setup(sheet: SuggestRubSheet.Setup, actions: SuggestRubActions) {
    val base = listOfNotNull(
        sheet.baseProtein?.let { stringResource(proteinLabel(it)).inSentence() },
        sheet.baseCuisine,
    )
    if (base.isNotEmpty()) {
        Text(
            stringResource(R.string.recipe_ai_rub_for, base.joinToString(" · ")),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (sheet.pickProtein) {
        ChipLabel(stringResource(R.string.recipe_ai_rub_protein))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice(stringResource(R.string.recipe_ai_rub_any), sheet.protein == null) { actions.onProteinChange(null) }
            RecipeFormFields.SUITS.forEach { protein ->
                Choice(stringResource(proteinLabel(protein)), sheet.protein == protein) { actions.onProteinChange(protein) }
            }
        }
    }
    if (sheet.cuisines.isNotEmpty()) {
        ChipLabel(stringResource(R.string.recipe_ai_rub_cuisine))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice(stringResource(R.string.recipe_ai_rub_any), sheet.cuisine == null) { actions.onCuisineChange(null) }
            sheet.cuisines.forEach { cuisine ->
                Choice(cuisine, sheet.cuisine == cuisine) { actions.onCuisineChange(cuisine) }
            }
        }
    }
    Buttons {
        TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.action_cancel)) }
        Button(onClick = actions.onSuggest) {
            Icon(painterResource(R.drawable.ic_auto_awesome), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.recipe_ai_rub_suggest), modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun ChipLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = if (selected) {
            { Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
        } else {
            null
        },
    )
}

@Composable
private fun Retry(text: String, actions: SuggestRubActions) {
    Text(text, style = MaterialTheme.typography.bodyLarge)
    Buttons {
        TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.recipe_ai_substitute_close)) }
        TextButton(onClick = actions.onSuggest) { Text(stringResource(R.string.recipe_ai_substitute_try_again)) }
    }
}

@Composable
private fun Buttons(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) { content() }
}

@Composable
private fun IdeaCard(idea: RubIdeaView, marinade: Boolean, onSave: () -> Unit) {
    val ready = MaterialTheme.extendedColors.ready.color
    val bad = MaterialTheme.colorScheme.error
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(idea.name, style = MaterialTheme.typography.titleMedium)
        val kind = stringResource(if (marinade) R.string.recipe_type_marinade else R.string.recipe_type_spice_rub)
        val suits = idea.suits.map { stringResource(proteinLabel(it)).inSentence() }
        Text(
            if (suits.isEmpty()) kind else stringResource(R.string.recipe_ai_rub_suits, kind, suits.joinToString(", ")),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            FilledTonalButton(onClick = onSave) { Text(stringResource(R.string.recipe_ai_rub_save)) }
        }
    }
}

/** One line of an AI draft with its stock status: a tick, or a warning with what's wrong. */
@Composable
internal fun DraftLineRow(line: DraftLine) {
    val ready = MaterialTheme.extendedColors.ready.color
    val bad = MaterialTheme.colorScheme.error
    val warning = MaterialTheme.extendedColors.warning.color
    val (label, color) = when (val status = line.status) {
        DraftLineStatus.InStock -> null to ready
        DraftLineStatus.Low -> stringResource(R.string.recipe_ai_rub_low) to warning
        is DraftLineStatus.Substitute -> stringResource(R.string.recipe_status_substitute, status.names) to ready
        DraftLineStatus.Short -> stringResource(R.string.recipe_ai_rub_short) to bad
        DraftLineStatus.Missing -> stringResource(R.string.recipe_status_missing) to bad
        DraftLineStatus.NotInCatalog -> stringResource(R.string.recipe_ai_rub_not_in_catalog) to bad
    }
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            painterResource(if (line.status.countsAsMissing) R.drawable.ic_error else R.drawable.ic_check),
            contentDescription = null,
            tint = color,
            modifier = Modifier.padding(top = 2.dp).size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column {
            Text(line.text, style = MaterialTheme.typography.bodyMedium)
            label?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = color) }
        }
    }
}

@Preview
@Composable
private fun SuggestRubIdeasPreview() {
    SousTheme(darkTheme = true) {
        Column {
            SuggestRubContent(
                SuggestRubSheet.Ideas(
                    RecipeType.SPICE_RUB,
                    listOf(
                        RubIdeaView(
                            name = "Smoky cumin rub",
                            suits = listOf(Protein.CHICKEN, Protein.PORK),
                            lines = listOf(
                                DraftLine("1 tbsp smoked paprika", DraftLineStatus.InStock),
                                DraftLine("1 tsp cumin", DraftLineStatus.Low),
                                DraftLine("1 tsp sumac", DraftLineStatus.NotInCatalog),
                            ),
                            missing = listOf("sumac"),
                            steps = listOf("Mix and rub over the meat."),
                        ),
                    ),
                ),
                SuggestRubActions(),
                marinade = false,
            )
        }
    }
}
