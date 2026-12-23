package com.asmahood.sous.ui.suggest

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.semantics.contentDescription
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.ui.recipes.RecipeFormFields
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
import androidx.compose.foundation.layout.widthIn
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
import com.asmahood.sous.ai.IdeaKind
import com.asmahood.sous.ai.SidesWanted
import com.asmahood.sous.ui.components.AiWaitHintText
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
    val onKindChange: (IdeaKind) -> Unit = {},
    val onSidesChange: (SidesWanted) -> Unit = {},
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
    /** The open meal's Cook now, Add to plan, Save recipes only and Add missing to grocery (#399). */
    val onCookMeal: () -> Unit = {},
    val onPlanMeal: () -> Unit = {},
    val onSaveMeal: () -> Unit = {},
    val onAddMissing: () -> Unit = {},
    /** The saved list's Cook now or Pick a day, Done, Back, and a saved dish's Edit. */
    val onContinue: () -> Unit = {},
    val onBackToMeal: () -> Unit = {},
    val onEditRecipe: (Long) -> Unit = {},
)

/**
 * Shows [viewModel]'s Suggest something new sheet while it's open, with the cloud AI's data notice
 * over it when it asks, and opens the recipe form with the token of an idea saved ([onOpenForm]).
 * A saved meal idea (#399) goes on with [onMealAction]: cook it, plan it, or edit one of its recipes.
 */
@Composable
fun SuggestRecipeHost(viewModel: SuggestRecipeViewModel, onOpenForm: (String) -> Unit, onMealAction: (MealAction) -> Unit = {}) {
    val sheet by viewModel.sheet.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val currentOnOpenForm by rememberUpdatedState(onOpenForm)
    val currentOnMealAction by rememberUpdatedState(onMealAction)
    LaunchedEffect(viewModel) { viewModel.openForm.collect { currentOnOpenForm(it) } }
    LaunchedEffect(viewModel) { viewModel.mealActions.collect { currentOnMealAction(it) } }
    sheet?.let {
        SuggestRecipeSheetView(
            it,
            notice,
            SuggestRecipeActions(
                onKindChange = viewModel::onKindChange,
                onSidesChange = viewModel::onSidesChange,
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
                onCookMeal = viewModel::onCookMeal,
                onPlanMeal = viewModel::onPlanMeal,
                onSaveMeal = viewModel::onSaveMeal,
                onAddMissing = viewModel::onAddMissing,
                onContinue = viewModel::onContinue,
                onBackToMeal = viewModel::onBackToMeal,
                onEditRecipe = viewModel::onEditRecipe,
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
        if (sheet !is SuggestRecipeSheet.Idea && sheet !is SuggestRecipeSheet.Meal && sheet !is SuggestRecipeSheet.Saved) {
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
                        AiWaitHintText(sheet.hint)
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
            is SuggestRecipeSheet.Meals -> {
                sheet.meals.forEachIndexed { index, meal -> MealCard(meal, onClick = { actions.onOpenIdea(index) }) }
                Disclaimer()
                Buttons {
                    TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.suggest_new_discard)) }
                    TextButton(onClick = actions.onCancel) { Text(stringResource(R.string.suggest_new_change)) }
                    TextButton(onClick = actions.onSuggest) { Text(stringResource(R.string.recipe_ai_substitute_try_again)) }
                }
            }
            is SuggestRecipeSheet.Meal -> MealDetail(sheet, actions)
            is SuggestRecipeSheet.Saved -> SavedList(sheet, actions)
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
    val kinds = listOf(
        IdeaKind.MEAL to R.string.suggest_new_kind_meal,
        IdeaKind.SNACK to R.string.recipe_type_snack,
        IdeaKind.DESSERT to R.string.recipe_type_dessert,
    )
    // Chips, like Cuisine (#371).
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        kinds.forEach { (kind, label) -> Choice(stringResource(label), sheet.kind == kind) { actions.onKindChange(kind) } }
    }
    if (sheet.kind == IdeaKind.MEAL) {
        Label(stringResource(R.string.suggest_new_sides))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag(SUGGEST_SIDES_TAG)) {
            Choice("1", sheet.sides == SidesWanted.ONE) { actions.onSidesChange(SidesWanted.ONE) }
            Choice("2", sheet.sides == SidesWanted.TWO) { actions.onSidesChange(SidesWanted.TWO) }
            Choice(stringResource(R.string.recipe_ai_rub_any), sheet.sides == SidesWanted.ANY) { actions.onSidesChange(SidesWanted.ANY) }
        }
    }
    if (sheet.cuisines.isNotEmpty()) {
        Label(stringResource(R.string.recipe_ai_rub_cuisine))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice(stringResource(R.string.recipe_ai_rub_any), sheet.cuisine == null) { actions.onCuisineChange(null) }
            sheet.cuisines.forEach { cuisine -> Choice(cuisine, sheet.cuisine == cuisine) { actions.onCuisineChange(cuisine) } }
        }
    }
    Label(stringResource(if (sheet.kind == IdeaKind.MEAL) R.string.suggest_new_max_time_meal else R.string.suggest_new_max_time))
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
private fun Facts(idea: RecipeIdeaView) = Facts(idea.bucket, idea.minutes, idea.portions)

@Composable
private fun Facts(bucket: Bucket, minutes: Int?, portions: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RecipeBucketBadge(bucket)
        Text(
            minutes?.let { pluralStringResource(R.plurals.suggest_new_time_portions, portions, formatDuration(it), portions) }
                ?: pluralStringResource(R.plurals.suggest_new_portions_only, portions, portions),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Readiness(idea: RecipeIdeaView) = Readiness(idea.missing)

@Composable
private fun Readiness(missing: List<String>) {
    Text(
        if (missing.isEmpty()) {
            stringResource(R.string.recipe_ai_rub_ready)
        } else {
            pluralStringResource(R.plurals.recipe_ai_rub_missing, missing.size, missing.size, missing.joinToString(", ") { it.inSentence() })
        },
        style = MaterialTheme.typography.labelLarge,
        color = if (missing.isEmpty()) MaterialTheme.extendedColors.ready.color else MaterialTheme.colorScheme.error,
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
        Steps(idea.steps)
    }
    Disclaimer()
    Buttons {
        TextButton(onClick = actions.onBackToIdeas) { Text(stringResource(R.string.action_back)) }
        Button(onClick = { actions.onSave(sheet.index) }) { Text(stringResource(R.string.recipe_ai_rub_save)) }
    }
}

/** A meal idea in the list (#399): its bucket and time, each dish marked New or Yours, why, and what's missing. */
@Composable
private fun MealCard(meal: MealIdeaView, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Facts(meal.bucket, meal.minutes, meal.portions)
            meal.dishes.forEach { dish ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        dish.name,
                        style = if (dish.main) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    DishMark(dish.yours)
                }
                SeasoningLine(dish)
            }
            if (meal.noSide) {
                Text(
                    stringResource(R.string.suggest_new_no_side),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            meal.why?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            Readiness(meal.missing)
        }
    }
}

/** "New" or "Yours" beside a dish (#399). */
@Composable
private fun DishMark(yours: Boolean) {
    val color = if (yours) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.tertiaryContainer
    val onColor = if (yours) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onTertiaryContainer
    Text(
        stringResource(if (yours) R.string.suggest_new_yours else R.string.suggest_new_new),
        style = MaterialTheme.typography.labelSmall,
        color = onColor,
        modifier = Modifier
            .background(color, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** How a dish is seasoned, and with what, in small text; nothing when it isn't. */
@Composable
private fun SeasoningLine(dish: DishView) {
    val name = dish.seasoning ?: return
    val style = dish.seasoningKind?.let { stringResource(seasonedLabel(it)) }
    val text = when {
        style == null -> name
        dish.seasoningNew -> stringResource(R.string.suggest_new_seasoning_new, style, name)
        else -> stringResource(R.string.suggest_new_seasoning, style, name)
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** How a dish seasoned with [kind] is described ("Marinated"). */
private fun seasonedLabel(kind: SeasoningKind): Int = when (kind) {
    SeasoningKind.RUB -> R.string.recipe_seasoning_rubbed
    SeasoningKind.MARINADE -> R.string.recipe_seasoning_marinated
    SeasoningKind.SEASONING -> R.string.recipe_seasoning_seasoned
    SeasoningKind.GLAZE -> R.string.recipe_seasoning_glazed
    SeasoningKind.DRESSING -> R.string.recipe_seasoning_dressed
    SeasoningKind.SAUCE -> R.string.recipe_seasoning_sauced
}

/** A meal idea opened (#399): every dish in full, then Cook now, Add to plan, Save recipes only and Add missing. */
@Composable
private fun MealDetail(sheet: SuggestRecipeSheet.Meal, actions: SuggestRecipeActions) {
    val meal = sheet.meal
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = actions.onBackToIdeas, enabled = !sheet.busy) {
            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
        }
        Text(meal.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
    }
    meal.why?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    Facts(meal.bucket, meal.minutes, meal.portions)
    Readiness(meal.missing)
    meal.dishes.forEach { dish -> DishSection(dish) }
    if (meal.noSide) {
        Text(stringResource(R.string.suggest_new_no_side), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (meal.dishes.any { !it.yours }) {
        Text(
            stringResource(R.string.suggest_new_new_dishes_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
    Disclaimer()
    when {
        sheet.failed -> Text(stringResource(R.string.suggest_new_action_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        sheet.groceryAdded == 0 -> Text(stringResource(R.string.suggest_new_grocery_none), style = MaterialTheme.typography.bodyMedium)
        sheet.groceryAdded != null -> Text(
            pluralStringResource(R.plurals.suggest_new_grocery_added, sheet.groceryAdded, sheet.groceryAdded),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.extendedColors.ready.color,
        )
    }
    if (sheet.busy) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp) }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(onClick = actions.onCookMeal, enabled = !sheet.busy, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.suggest_new_cook_now))
        }
        OutlinedButton(onClick = actions.onPlanMeal, enabled = !sheet.busy, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.suggest_new_add_to_plan))
        }
        OutlinedButton(onClick = actions.onSaveMeal, enabled = !sheet.busy, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.suggest_new_save_recipes))
        }
        if (meal.missing.isNotEmpty() && sheet.groceryAdded == null) {
            TextButton(onClick = actions.onAddMissing, enabled = !sheet.busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.suggest_new_add_missing))
            }
        }
    }
}

/** One dish of an opened meal: a new one's lines, seasoning and steps; one of the user's, why and what it's missing. */
@Composable
private fun DishSection(dish: DishView) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 12.dp),
    ) {
        Text(dish.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false).semantics { heading() })
        DishMark(dish.yours)
    }
    dish.reason?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    dish.description?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    dish.minutes?.let {
        Text(formatDuration(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SeasoningLine(dish)
    dish.marinateHours?.let { hours ->
        Text(
            stringResource(R.string.suggest_new_marinate_hours, RecipeFormFields.formatHours(hours)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (dish.yours) {
        Readiness(dish.missing)
        return
    }
    Label(stringResource(R.string.suggest_new_ingredients))
    dish.lines.forEach { DraftLineRow(it) }
    if (dish.seasoningLines.isNotEmpty()) {
        Label(dish.seasoning.orEmpty())
        dish.seasoningLines.forEach { DraftLineRow(it) }
    }
    if (dish.steps.isNotEmpty()) {
        Label(stringResource(R.string.suggest_new_steps))
        Steps(dish.steps)
    }
}

/** What a meal idea's save saved (#399), each with Edit and what was left out, then the next step. */
@Composable
private fun SavedList(sheet: SuggestRecipeSheet.Saved, actions: SuggestRecipeActions) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = actions.onBackToMeal) {
            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
        }
        Text(
            stringResource(R.string.suggest_new_saved_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
    }
    if (sheet.dishes.isEmpty()) {
        Text(stringResource(R.string.suggest_new_saved_none), style = MaterialTheme.typography.bodyMedium)
    }
    sheet.dishes.forEach { dish ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(dish.name, style = MaterialTheme.typography.titleMedium)
                if (dish.trial) {
                    Text(stringResource(R.string.suggest_new_saved_trial), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (dish.recipeId == null) {
                    Text(stringResource(R.string.suggest_new_saved_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                } else if (dish.leftOut.isNotEmpty()) {
                    Text(
                        stringResource(R.string.suggest_new_saved_left_out, dish.leftOut.joinToString(", ")),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            dish.recipeId?.let { id ->
                val description = stringResource(R.string.suggest_new_saved_edit_description, dish.name)
                TextButton(onClick = { actions.onEditRecipe(id) }, modifier = Modifier.semantics { contentDescription = description }) {
                    Text(stringResource(R.string.suggest_new_saved_edit))
                }
            }
        }
    }
    if (!sheet.canContinue && sheet.next != SavedNext.DONE) {
        Text(stringResource(R.string.suggest_new_saved_no_main), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    }
    Buttons {
        when (sheet.next) {
            SavedNext.DONE -> Button(onClick = actions.onDismiss) { Text(stringResource(R.string.suggest_new_done)) }
            SavedNext.COOK, SavedNext.PLAN -> {
                TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.suggest_new_done)) }
                Button(onClick = actions.onContinue, enabled = sheet.canContinue) {
                    Text(stringResource(if (sheet.next == SavedNext.COOK) R.string.suggest_new_cook_now else R.string.suggest_new_pick_a_day))
                }
            }
        }
    }
}

@Composable
private fun Steps(steps: List<String>) {
    steps.forEachIndexed { index, step ->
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
        // At least a touch target wide, so a one-digit chip ("1") isn't padded out of line.
        modifier = Modifier.widthIn(min = 48.dp),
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
internal const val SUGGEST_SIDES_TAG = "suggest_sides"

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

private val PREVIEW_MEAL = MealIdeaView(
    name = "Gochujang pork bulgogi",
    why = "A Korean classic, ready with a quick shop.",
    minutes = 40,
    portions = 2,
    bucket = Bucket.ALMOST,
    missing = listOf("gochujang", "scallions"),
    dishes = listOf(
        DishView(
            name = "Gochujang pork bulgogi",
            main = true,
            yours = false,
            minutes = 40,
            seasoning = "Gochujang marinade",
            seasoningKind = SeasoningKind.MARINADE,
            seasoningNew = true,
            marinateHours = 2.0,
            lines = listOf(DraftLine("500 g pork shoulder", DraftLineStatus.InStock), DraftLine("2 tbsp gochujang", DraftLineStatus.NotInCatalog)),
            steps = listOf("Marinate the pork.", "Sear it hot."),
        ),
        DishView(name = "Steamed rice", main = false, yours = true, reason = "Soaks up the sauce.", minutes = 20),
        DishView(name = "Cucumber kimchi", main = false, yours = false, minutes = 15, lines = listOf(DraftLine("2 cucumbers", DraftLineStatus.Missing))),
    ),
    noSide = false,
)

@Preview
@Composable
private fun SuggestMealsPreview() {
    SousTheme(darkTheme = true) {
        Column { SuggestRecipeContent(SuggestRecipeSheet.Meals(listOf(PREVIEW_MEAL)), SuggestRecipeActions()) }
    }
}

@Preview(heightDp = 1400)
@Composable
private fun SuggestMealPreview() {
    SousTheme(darkTheme = true) {
        Column { SuggestRecipeContent(SuggestRecipeSheet.Meal(0, PREVIEW_MEAL, groceryAdded = 3), SuggestRecipeActions()) }
    }
}

@Preview
@Composable
private fun SuggestMealSavedPreview() {
    SousTheme(darkTheme = true) {
        Column {
            SuggestRecipeContent(
                SuggestRecipeSheet.Saved(
                    listOf(
                        SavedDish("Gochujang marinade", 3, trial = true),
                        SavedDish("Gochujang pork bulgogi", 4, leftOut = listOf("2 tbsp gochujang")),
                        SavedDish("Cucumber kimchi", null, leftOut = listOf("2 cucumbers")),
                    ),
                    SavedNext.COOK,
                    canContinue = true,
                ),
                SuggestRecipeActions(),
            )
        }
    }
}
