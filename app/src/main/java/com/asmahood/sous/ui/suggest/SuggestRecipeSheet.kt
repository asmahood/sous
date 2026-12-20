package com.asmahood.sous.ui.suggest

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.ai.gemini.GeminiNoticeDialog
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.recipes.DraftLine
import com.asmahood.sous.ui.recipes.DraftLineRow
import com.asmahood.sous.ui.recipes.DraftLineStatus
import com.asmahood.sous.ui.recipes.RecipeBucketBadge
import com.asmahood.sous.ui.recipes.inSentence
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.theme.extendedColors
import com.asmahood.sous.ui.today.formatDuration

/** What the Suggest something new sheet's controls do. */
internal data class SuggestRecipeActions(
    val onTypeChange: (RecipeType) -> Unit = {},
    val onCuisineChange: (String?) -> Unit = {},
    val onMaxMinutesChange: (Int?) -> Unit = {},
    val onPortionsChange: (Int) -> Unit = {},
    val onAddMustUse: (String) -> Unit = {},
    val onRemoveMustUse: (String) -> Unit = {},
    /** Suggest, and Try again. */
    val onSuggest: () -> Unit = {},
    /** Cancel while asking, and Change on the ideas: back to the constraints. */
    val onCancel: () -> Unit = {},
    /** Discard, Close, or the sheet dismissed. */
    val onDismiss: () -> Unit = {},
    val onOpenIdea: (Int) -> Unit = {},
    val onBackToIdeas: () -> Unit = {},
    /** An idea's Save: its index. */
    val onSave: (Int) -> Unit = {},
    val onNoticeAccept: () -> Unit = {},
    val onNoticeDismiss: () -> Unit = {},
)

/**
 * Shows [viewModel]'s Suggest something new sheet while it's open, with the cloud AI's data notice
 * over it when it asks, and opens the recipe form with the token of an idea saved ([onOpenForm]).
 */
@Composable
fun SuggestRecipeHost(viewModel: SuggestRecipeViewModel, onOpenForm: (String) -> Unit) {
    val sheet by viewModel.sheet.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val currentOnOpenForm by rememberUpdatedState(onOpenForm)
    LaunchedEffect(viewModel) { viewModel.openForm.collect { currentOnOpenForm(it) } }
    sheet?.let {
        SuggestRecipeSheetView(
            it,
            notice,
            SuggestRecipeActions(
                onTypeChange = viewModel::onTypeChange,
                onCuisineChange = viewModel::onCuisineChange,
                onMaxMinutesChange = viewModel::onMaxMinutesChange,
                onPortionsChange = viewModel::onPortionsChange,
                onAddMustUse = viewModel::onAddMustUse,
                onRemoveMustUse = viewModel::onRemoveMustUse,
                onSuggest = viewModel::onSuggest,
                onCancel = viewModel::onCancel,
                onDismiss = viewModel::onDismiss,
                onOpenIdea = viewModel::onOpenIdea,
                onBackToIdeas = viewModel::onBackToIdeas,
                onSave = viewModel::onSave,
                onNoticeAccept = viewModel::onNoticeAccept,
                onNoticeDismiss = viewModel::onNoticeDismiss,
            ),
        )
    }
}

/** The Suggest something new entry (#49 AC1): a tonal button with the AI mark. */
@Composable
fun SuggestRecipeButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilledTonalButton(onClick = onClick, modifier = modifier.testTag(SUGGEST_RECIPE_BUTTON_TAG)) {
        Icon(painterResource(R.drawable.ic_auto_awesome), contentDescription = null, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.suggest_new_entry), modifier = Modifier.padding(start = 8.dp))
    }
}

const val SUGGEST_RECIPE_BUTTON_TAG = "suggest_recipe_button"

/**
 * The Suggest something new sheet (#49 AC2-AC7): the constraints, then the request running with
 * Cancel, then up to 3 ideas with the app's bucket and what's missing, one opened with its
 * ingredients, stock status and steps to Save; or none, or what went wrong, with Try again. With
 * [notice], the cloud AI's one-time data notice shows over it. Dismissing it cancels a running request.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SuggestRecipeSheetView(sheet: SuggestRecipeSheet, notice: Boolean, actions: SuggestRecipeActions) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = actions.onDismiss, sheetState = sheetState) {
        SuggestRecipeContent(sheet, actions)
    }
    if (notice) GeminiNoticeDialog(onTurnOn = actions.onNoticeAccept, onNotNow = actions.onNoticeDismiss)
}

@Composable
private fun SuggestRecipeContent(sheet: SuggestRecipeSheet, actions: SuggestRecipeActions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (sheet !is SuggestRecipeSheet.Idea) {
            Text(
                stringResource(R.string.suggest_new_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
        }
        when (sheet) {
            is SuggestRecipeSheet.Setup -> Setup(sheet, actions)
            is SuggestRecipeSheet.Asking -> {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            sheet.model?.let { stringResource(R.string.suggest_new_asking, it) }
                                ?: stringResource(R.string.suggest_new_asking_ai),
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
            is SuggestRecipeSheet.Ideas -> {
                sheet.ideas.forEachIndexed { index, idea -> IdeaCard(idea, onClick = { actions.onOpenIdea(index) }) }
                Disclaimer()
                Buttons {
                    TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.suggest_new_discard)) }
                    TextButton(onClick = actions.onCancel) { Text(stringResource(R.string.suggest_new_change)) }
                    TextButton(onClick = actions.onSuggest) { Text(stringResource(R.string.recipe_ai_substitute_try_again)) }
                }
            }
            is SuggestRecipeSheet.Idea -> IdeaDetail(sheet, actions)
            SuggestRecipeSheet.NoIdeas -> Retry(stringResource(R.string.recipe_ai_rub_none), actions)
            SuggestRecipeSheet.Failed -> Retry(stringResource(R.string.recipe_ai_rub_failed), actions)
            is SuggestRecipeSheet.Unavailable -> {
                Text(stringResource(sheet.reason ?: R.string.suggest_new_unavailable), style = MaterialTheme.typography.bodyLarge)
                Buttons { TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.recipe_ai_substitute_close)) } }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun Setup(sheet: SuggestRecipeSheet.Setup, actions: SuggestRecipeActions) {
    Label(stringResource(R.string.suggest_new_type))
    val types = listOf(RecipeType.MAIN to R.string.recipe_type_main, RecipeType.SIDE to R.string.recipe_type_side)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        types.forEachIndexed { index, (type, label) ->
            SegmentedButton(
                selected = sheet.type == type,
                onClick = { actions.onTypeChange(type) },
                shape = SegmentedButtonDefaults.itemShape(index, types.size),
            ) { Text(stringResource(label)) }
        }
    }
    if (sheet.cuisines.isNotEmpty()) {
        Label(stringResource(R.string.recipe_ai_rub_cuisine))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice(stringResource(R.string.recipe_ai_rub_any), sheet.cuisine == null) { actions.onCuisineChange(null) }
            sheet.cuisines.forEach { cuisine -> Choice(cuisine, sheet.cuisine == cuisine) { actions.onCuisineChange(cuisine) } }
        }
    }
    Label(stringResource(R.string.suggest_new_max_time))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Choice(stringResource(R.string.recipe_ai_rub_any), sheet.maxMinutes == null) { actions.onMaxMinutesChange(null) }
        SuggestRecipeViewModel.MAX_MINUTES.forEach { minutes ->
            Choice(formatDuration(minutes), sheet.maxMinutes == minutes) { actions.onMaxMinutesChange(minutes) }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.suggest_new_portions),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { actions.onPortionsChange(sheet.portions - 1) }, enabled = sheet.portions > 1) {
            Icon(painterResource(R.drawable.ic_remove), contentDescription = stringResource(R.string.plan_portions_decrease))
        }
        Text("${sheet.portions}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag(SUGGEST_PORTIONS_TAG))
        IconButton(
            onClick = { actions.onPortionsChange(sheet.portions + 1) },
            enabled = sheet.portions < SuggestRecipeViewModel.MAX_PORTIONS,
        ) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.plan_portions_increase))
        }
    }
    Label(stringResource(R.string.suggest_new_must_use))
    if (sheet.mustUse.isEmpty()) {
        Text(
            stringResource(R.string.suggest_new_must_use_none),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        sheet.mustUse.forEach { name ->
            InputChip(
                selected = true,
                onClick = { actions.onRemoveMustUse(name) },
                label = { Text(name) },
                trailingIcon = {
                    Icon(
                        painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.suggest_new_remove, name),
                        modifier = Modifier.size(FilterChipDefaults.IconSize),
                    )
                },
            )
        }
        if (sheet.canAdd.isNotEmpty()) AddMustUse(sheet.canAdd, actions.onAddMustUse)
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
private fun AddMustUse(names: List<String>, onAdd: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = false,
            onClick = { open = true },
            label = { Text(stringResource(R.string.suggest_new_add)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 320.dp)) {
            names.forEach { name ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = {
                        open = false
                        onAdd(name)
                    },
                )
            }
        }
    }
}

@Composable
private fun IdeaCard(idea: RecipeIdeaView, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(idea.name, style = MaterialTheme.typography.titleMedium)
            idea.description?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Facts(idea)
            Readiness(idea)
        }
    }
}

@Composable
private fun Facts(idea: RecipeIdeaView) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RecipeBucketBadge(idea.bucket)
        Text(
            idea.minutes?.let { pluralStringResource(R.plurals.suggest_new_time_portions, idea.portions, formatDuration(it), idea.portions) }
                ?: pluralStringResource(R.plurals.suggest_new_portions_only, idea.portions, idea.portions),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Readiness(idea: RecipeIdeaView) {
    Text(
        if (idea.missing.isEmpty()) {
            stringResource(R.string.recipe_ai_rub_ready)
        } else {
            pluralStringResource(R.plurals.recipe_ai_rub_missing, idea.missing.size, idea.missing.size, idea.missing.joinToString(", ") { it.inSentence() })
        },
        style = MaterialTheme.typography.labelLarge,
        color = if (idea.missing.isEmpty()) MaterialTheme.extendedColors.ready.color else MaterialTheme.colorScheme.error,
    )
}

@Composable
private fun IdeaDetail(sheet: SuggestRecipeSheet.Idea, actions: SuggestRecipeActions) {
    val idea = sheet.idea
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = actions.onBackToIdeas) {
            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
        }
        Text(
            idea.name,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
    }
    idea.description?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    Facts(idea)
    Readiness(idea)
    Label(stringResource(R.string.suggest_new_ingredients))
    idea.lines.forEach { DraftLineRow(it) }
    if (idea.steps.isNotEmpty()) {
        Label(stringResource(R.string.suggest_new_steps))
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
    }
    Disclaimer()
    Buttons {
        TextButton(onClick = actions.onBackToIdeas) { Text(stringResource(R.string.action_back)) }
        Button(onClick = { actions.onSave(sheet.index) }) { Text(stringResource(R.string.recipe_ai_rub_save)) }
    }
}

@Composable
private fun Disclaimer() {
    Text(
        stringResource(R.string.recipe_ai_rub_disclaimer),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun Label(text: String) {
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
private fun Retry(text: String, actions: SuggestRecipeActions) {
    Text(text, style = MaterialTheme.typography.bodyLarge)
    Buttons {
        TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.suggest_new_discard)) }
        TextButton(onClick = actions.onCancel) { Text(stringResource(R.string.suggest_new_change)) }
        TextButton(onClick = actions.onSuggest) { Text(stringResource(R.string.recipe_ai_substitute_try_again)) }
    }
}

@Composable
private fun Buttons(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) { content() }
}

internal const val SUGGEST_PORTIONS_TAG = "suggest_portions"

private val PREVIEW_IDEA = RecipeIdeaView(
    name = "Smoky black bean tacos",
    description = "Charred tortillas with spiced beans and quick-pickled onion.",
    minutes = 30,
    portions = 2,
    bucket = Bucket.ALMOST,
    missing = listOf("lime"),
    lines = listOf(
        DraftLine("400 g black beans", DraftLineStatus.InStock),
        DraftLine("1 tsp smoked paprika", DraftLineStatus.Low),
        DraftLine("1 lime", DraftLineStatus.Missing),
    ),
    steps = listOf("Warm the beans with the paprika.", "Fill the tortillas."),
)

@Preview
@Composable
private fun SuggestRecipeIdeasPreview() {
    SousTheme(darkTheme = true) {
        Column { SuggestRecipeContent(SuggestRecipeSheet.Ideas(listOf(PREVIEW_IDEA)), SuggestRecipeActions()) }
    }
}

@Preview
@Composable
private fun SuggestRecipeIdeaPreview() {
    SousTheme(darkTheme = true) {
        Column { SuggestRecipeContent(SuggestRecipeSheet.Idea(0, PREVIEW_IDEA), SuggestRecipeActions()) }
    }
}
