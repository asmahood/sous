package com.asmahood.sous.ui.plan

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.week.SkipReason
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.ui.recipes.AskAiSeasoning
import com.asmahood.sous.ui.recipes.RecipeBucketBadge
import com.asmahood.sous.ui.recipes.SeasoningPickerSheet
import com.asmahood.sous.ui.recipes.SeasoningPickerView
import com.asmahood.sous.ui.recipes.seasoningSlotAction
import com.asmahood.sous.ui.recipes.words
import com.asmahood.sous.ui.suggest.ReasonChips
import java.time.LocalDate

/** What the slot detail can do; the screen wires these to the view model and navigation. */
internal data class SlotDetailActions(
    val onDismiss: () -> Unit = {},
    val onCookNow: (mealId: Long) -> Unit = {},
    /** Start cooking: cook mode for the planned meal. */
    val onStartCooking: (mealId: Long) -> Unit = {},
    /** [mealId] is the planned meal the recipe is cooked for; null for a cooked meal. */
    val onOpenRecipe: (recipeId: Long, mealId: Long?) -> Unit = { _, _ -> },
    val onOpenSlot: (SlotRef) -> Unit = {},
    val onPickSwap: (dishId: Long) -> Unit = {},
    val onPickerQueryChange: (String) -> Unit = {},
    val onDismissPicker: () -> Unit = {},
    val onSwap: (recipeId: Long) -> Unit = {},
    val onMove: (SlotRef) -> Unit = {},
    val onSetPortions: (Int) -> Unit = {},
    val onSkipMeal: () -> Unit = {},
    val onRemove: () -> Unit = {},
    val onSkipSlot: () -> Unit = {},
    val onClearSkip: () -> Unit = {},
    val onUnassign: () -> Unit = {},
    val onAddMeal: (SlotRef) -> Unit = {},
    /** Compose a meal (#34) for the open empty [SlotRef]. */
    val onComposeMeal: (SlotRef) -> Unit = {},
    /** Fills the open empty slot with meal [mealId]'s leftovers. */
    val onAssignLeftovers: (mealId: Long) -> Unit = {},
    /** Opens Add meal for [slot] with suggested main [recipeId]. */
    val onSuggest: (slot: SlotRef, recipeId: Long) -> Unit = { _, _ -> },
    /** Buys original [ingredientId] for the open meal instead of its substitute ([buy]), or goes back. */
    val onSetBuyOriginal: (ingredientId: Long, buy: Boolean) -> Unit = { _, _ -> },
    /** A pairing row's Change: opens the seasoning picker for that meal dish (its main or a side). */
    val onOpenSeasoningPicker: (dishId: Long) -> Unit = {},
    /** The seasoning picker's choice: a rub or marinade, or null for "None this time". */
    val onChooseSeasoning: (recipeId: Long?) -> Unit = {},
    /** Ask AI in the seasoning picker (#390); null hides it (no cloud AI set up). */
    val onAskAi: ((AskAiSeasoning) -> Unit)? = null,
    val onDismissSeasoningPicker: () -> Unit = {},
    /** Keep it on the too-late warning, or its Another day once the Move dialog takes over. */
    val onDismissTooLate: () -> Unit = {},
    /** Another marinade on the too-late warning. */
    val onTooLateOtherMarinade: () -> Unit = {},
    /** The portions eaten at the open slot (#39 AC1), or back to the default when null. */
    val onSetSlotPortions: (Int?) -> Unit = {},
    /** Cook what's eaten, on the scale prompt (#39 AC2). */
    val onScaleCook: () -> Unit = {},
    /** Keep the portions cooked, or OK on the leftovers warning. */
    val onDismissSlotPortionsPrompt: () -> Unit = {},
)

/** The most portions the stepper offers. */
private const val MAX_PORTIONS = 99

/**
 * The tapped slot's sheet (#35 AC7), or the recipe picker in it while a swap is picked. The
 * [seasoningPicker] opens over it while set, the [tooLate] warning on a planned meal, and the
 * [slotPortionsPrompt] after the slot's portions change.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SlotDetailSheet(
    detail: SlotDetailUi,
    picker: RecipePickerUi?,
    today: LocalDate,
    actions: SlotDetailActions,
    seasoningPicker: SeasoningPickerView? = null,
    tooLate: TooLateUi? = null,
    slotPortionsPrompt: SlotPortionsPrompt? = null,
) {
    val sheetState = rememberModalBottomSheetState()
    ModalBottomSheet(onDismissRequest = actions.onDismiss, sheetState = sheetState) {
        SheetContent(detail, picker, today, actions, tooLate)
    }
    slotPortionsPrompt?.let { SlotPortionsPromptDialog(it, today, actions) }
    seasoningPicker?.let {
        SeasoningPickerSheet(
            picker = it,
            onChoose = actions.onChooseSeasoning,
            onDismiss = actions.onDismissSeasoningPicker,
            onAskAi = actions.onAskAi,
        )
    }
}

@Composable
private fun SheetContent(
    detail: SlotDetailUi,
    picker: RecipePickerUi?,
    today: LocalDate,
    actions: SlotDetailActions,
    tooLate: TooLateUi?,
) {
    if (picker != null) {
        RecipePicker(picker, actions)
    } else {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp),
        ) {
            Text(
                stringResource(
                    R.string.plan_detail_title,
                    dayLabel(detail.ref.date, today),
                    stringResource(if (detail.ref.mealType == MealType.LUNCH) R.string.meal_type_lunch else R.string.meal_type_dinner),
                ),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            when (detail) {
                is SlotDetailUi.Cook -> CookDetail(detail, today, actions, tooLate)
                is SlotDetailUi.Leftovers -> LeftoversDetail(detail, today, actions)
                is SlotDetailUi.Skip -> {
                    Headline(stringResource(R.string.plan_skipped))
                    Action(R.drawable.ic_close, stringResource(R.string.plan_detail_clear_skip), actions.onClearSkip)
                }
                is SlotDetailUi.Empty -> EmptyDetail(detail, actions)
            }
        }
    }
}

@Composable
private fun Headline(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp).semantics { heading() },
    )
}

@Composable
private fun Detail(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(horizontal = 24.dp),
    )
}

@Composable
private fun Action(icon: Int, label: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        leadingContent = { Icon(painterResource(icon), contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp),
    )
}

@Composable
private fun ColumnScope.EmptyDetail(detail: SlotDetailUi.Empty, actions: SlotDetailActions) {
    Headline(stringResource(R.string.plan_detail_nothing_planned))
    Action(R.drawable.ic_add, stringResource(R.string.plan_detail_add_meal)) { actions.onAddMeal(detail.ref) }
    Action(R.drawable.ic_restaurant, stringResource(R.string.compose_meal_entry)) { actions.onComposeMeal(detail.ref) }
    Action(R.drawable.ic_remove, stringResource(R.string.plan_detail_skip_slot), actions.onSkipSlot)
    SlotPortionsRow(detail.slotPortions, R.string.plan_slot_portions, actions)

    if (detail.leftovers.isNotEmpty()) {
        SectionTitle(stringResource(R.string.plan_leftovers))
        detail.leftovers.forEach { option ->
            val facts = buildList {
                option.lastDate?.let { add(stringResource(R.string.plan_detail_good_until, shortDate(it))) }
                if (option.frozen) add(stringResource(R.string.plan_detail_frozen))
                if (option.toCook) add(stringResource(R.string.plan_detail_to_cook))
            }
            ListItem(
                headlineContent = { Text(option.name) },
                supportingContent = if (facts.isEmpty()) null else { { Text(facts.joinToString(" · ")) } },
                trailingContent = {
                    Text(
                        pluralStringResource(R.plurals.plan_portions, option.portions, option.portions),
                        style = MaterialTheme.typography.labelLarge,
                    )
                },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.clickable { actions.onAssignLeftovers(option.mealId) }.padding(horizontal = 8.dp),
            )
        }
    }

    if (detail.suggestions.isNotEmpty()) {
        SectionTitle(pluralStringResource(R.plurals.plan_detail_suggestions, detail.portions, detail.portions))
        detail.suggestions.forEach { suggestion ->
            ListItem(
                headlineContent = { Text(suggestion.name) },
                supportingContent = if (suggestion.reasons.isEmpty() && suggestion.badges.isEmpty()) {
                    null
                } else {
                    { ReasonChips(suggestion.reasons, Modifier.padding(top = 4.dp), badges = suggestion.badges) }
                },
                trailingContent = { RecipeBucketBadge(suggestion.bucket) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.clickable { actions.onSuggest(detail.ref, suggestion.recipeId) }.padding(horizontal = 8.dp),
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    HorizontalDivider(Modifier.padding(top = 8.dp))
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
    )
}

@Composable
private fun ColumnScope.CookDetail(detail: SlotDetailUi.Cook, today: LocalDate, actions: SlotDetailActions, tooLate: TooLateUi?) {
    var dialog by rememberSaveable { mutableStateOf<CookDialog?>(null) }
    val name = dishesText(detail.dishes.map { it.name })

    Headline(name)
    val portions = buildList {
        val cooks = if (detail.cooked) R.plurals.plan_cooked_portions else R.plurals.plan_cooks_portions
        add(pluralStringResource(cooks, detail.portions, detail.portions))
        detail.eatsHere?.let { add(pluralStringResource(R.plurals.plan_eats_here, it, it)) }
    }
    Detail(portions.joinToString(" · "))
    if (detail.leftoverSlots.isNotEmpty()) {
        Detail(stringResource(R.string.plan_leftovers_to, slotsText(detail.leftoverSlots, today)))
    }
    if (detail.unassigned > 0) {
        Detail(pluralStringResource(R.plurals.plan_unassigned, detail.unassigned, detail.unassigned))
    }

    detail.bucket?.let { bucket ->
        RecipeBucketBadge(bucket, Modifier.padding(start = 24.dp, top = 12.dp))
    }
    if (detail.missing.isNotEmpty()) {
        Text(
            stringResource(R.string.plan_detail_missing),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp),
        )
        detail.missing.forEach { missing ->
            Detail(
                when (missing) {
                    is MissingUi.Short -> stringResource(R.string.plan_detail_missing_short, missing.name, missing.amount)
                    is MissingUi.Out -> stringResource(R.string.plan_detail_missing_out, missing.name)
                },
            )
        }
    }
    if (detail.substitutes.isNotEmpty()) {
        Text(
            stringResource(R.string.plan_detail_substitutes),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp),
        )
        detail.substitutes.forEach { substitute -> SubstituteRow(substitute, actions) }
    }

    Spacer(Modifier.padding(top = 8.dp))
    // Each dish, with its rub, marinade, seasoning, glaze or dressing right under it (#364).
    detail.dishes.forEach { dish ->
        DishRow(dish, plannedMealId = detail.mealId.takeUnless { detail.cooked }, actions)
        detail.pairings.firstOrNull { it.dishId == dish.id }?.let { pairing ->
            PairingRow(pairing, canChange = !detail.cooked, onChange = { actions.onOpenSeasoningPicker(pairing.dishId) })
        }
    }
    // A pairing whose dish isn't listed (never expected) still shows, after the dishes.
    detail.pairings.filter { pairing -> detail.dishes.none { it.id == pairing.dishId } }.forEach { pairing ->
        PairingRow(pairing, canChange = !detail.cooked, onChange = { actions.onOpenSeasoningPicker(pairing.dishId) })
    }

    if (detail.cooked) {
        Detail(stringResource(R.string.plan_detail_cooked), Modifier.padding(top = 8.dp))
        return
    }
    if (detail.canCookNow) {
        Row(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(onClick = { actions.onStartCooking(detail.mealId) }, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.plan_detail_start_cooking))
            }
            Button(onClick = { actions.onCookNow(detail.mealId) }, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.plan_detail_cook_now))
            }
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 4.dp))
    detail.slotPortions?.let { SlotPortionsRow(it, R.string.plan_slot_eaten_here, actions) }
    Action(R.drawable.ic_edit, stringResource(R.string.plan_detail_change_portions)) { dialog = CookDialog.PORTIONS }
    Action(R.drawable.ic_calendar_month, stringResource(R.string.plan_detail_move)) { dialog = CookDialog.MOVE }
    Action(R.drawable.ic_remove, stringResource(R.string.plan_detail_skip)) { dialog = CookDialog.SKIP }
    Action(R.drawable.ic_delete, stringResource(R.string.plan_detail_remove)) { dialog = CookDialog.REMOVE }

    val dismiss = { dialog = null }
    when (dialog) {
        CookDialog.PORTIONS -> PortionsDialog(stringResource(R.string.plan_portions_title), detail.portions, onDismiss = dismiss) {
            dialog = null
            actions.onSetPortions(it)
        }
        CookDialog.MOVE -> MoveDialog(detail.moveTargets, today, onDismiss = dismiss) {
            dialog = null
            actions.onMove(it)
        }
        CookDialog.SKIP -> ConfirmDialog(
            title = stringResource(R.string.plan_skip_title, slotRefLabel(detail.ref, today)),
            message = stringResource(R.string.plan_skip_message, name),
            leftovers = detail.leftoverSlots,
            today = today,
            confirm = stringResource(R.string.plan_detail_skip),
            onDismiss = dismiss,
        ) {
            dialog = null
            actions.onSkipMeal()
        }
        CookDialog.REMOVE -> ConfirmDialog(
            title = stringResource(R.string.plan_remove_title, name),
            message = stringResource(R.string.plan_remove_message),
            leftovers = detail.leftoverSlots,
            today = today,
            confirm = stringResource(R.string.plan_detail_remove),
            onDismiss = dismiss,
        ) {
            dialog = null
            actions.onRemove()
        }
        null -> Unit
    }
    if (tooLate != null && dialog == null) {
        TooLateDialog(
            tooLate = tooLate,
            today = today,
            onMove = {
                actions.onDismissTooLate()
                dialog = CookDialog.MOVE
            },
            onOtherMarinade = actions.onTooLateOtherMarinade,
            onKeep = actions.onDismissTooLate,
        )
    }
}

/**
 * "Rub: Cajun rub" and so on, with Change on a planned meal (#38 AC2, #364); a planned meal with
 * none reads "No rub" with Choose (#389), a cooked one "Rub: None this time".
 */
@Composable
private fun PairingRow(pairing: PairingUi, canChange: Boolean, onChange: () -> Unit) {
    val words = pairing.kind.words
    val headline = when {
        pairing.name != null -> stringResource(words.named, pairing.name)
        canChange -> stringResource(words.unset)
        else -> stringResource(words.named, stringResource(R.string.recipe_seasoning_none_this_time))
    }
    ListItem(
        headlineContent = { Text(headline) },
        trailingContent = if (canChange) {
            {
                val description = stringResource(words.change)
                TextButton(onClick = onChange, modifier = Modifier.semantics { contentDescription = description }) {
                    Text(seasoningSlotAction(pairing.name, noneChosen = false))
                }
            }
        } else {
            null
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.padding(horizontal = 8.dp),
    )
}

private enum class CookDialog { PORTIONS, MOVE, SKIP, REMOVE }

/** "Use onion instead of shallot" with Buy shallot instead, or what's bought with the way back. */
@Composable
private fun SubstituteRow(substitute: SubstituteUi, actions: SlotDetailActions) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val text = if (substitute.boughtOriginal) {
            stringResource(R.string.plan_detail_buying_original, substitute.original, substitute.use)
        } else {
            stringResource(R.string.today_substitute, substitute.use, substitute.original)
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { actions.onSetBuyOriginal(substitute.ingredientId, !substitute.boughtOriginal) }) {
            Text(
                if (substitute.boughtOriginal) {
                    stringResource(R.string.substitute_use_instead, substitute.use)
                } else {
                    stringResource(R.string.substitute_buy_original, substitute.original)
                },
            )
        }
    }
}

@Composable
private fun DishRow(dish: DishUi, plannedMealId: Long?, actions: SlotDetailActions) {
    val canSwap = plannedMealId != null
    val recipeId = dish.recipeId
    ListItem(
        headlineContent = { Text(dish.name) },
        overlineContent = {
            Text(stringResource(if (dish.role == DishRole.MAIN) R.string.recipe_type_main else R.string.recipe_type_side))
        },
        supportingContent = if (recipeId == null) {
            { Text(stringResource(R.string.plan_detail_recipe_deleted)) }
        } else {
            null
        },
        trailingContent = if (canSwap) {
            {
                val description = stringResource(R.string.plan_detail_swap_description, dish.name)
                TextButton(
                    onClick = { actions.onPickSwap(dish.id) },
                    modifier = Modifier.semantics { contentDescription = description },
                ) {
                    Text(stringResource(R.string.plan_detail_swap))
                }
            }
        } else {
            null
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier
            .then(if (recipeId != null) Modifier.clickable { actions.onOpenRecipe(recipeId, plannedMealId) } else Modifier)
            .padding(horizontal = 8.dp),
    )
}

@Composable
private fun ColumnScope.LeftoversDetail(detail: SlotDetailUi.Leftovers, today: LocalDate, actions: SlotDetailActions) {
    Text(
        stringResource(R.string.plan_leftovers),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp),
    )
    Headline(dishesText(detail.dishes))
    val session = detail.from
    val from = when (session) {
        is SessionRef.Slot -> stringResource(R.string.plan_leftovers_from, slotRefLabel(session.slot, today))
        is SessionRef.CookedOn -> stringResource(R.string.plan_leftovers_cooked_on, shortDate(session.date))
        SessionRef.Unknown -> stringResource(R.string.plan_leftovers_from_unknown)
    }
    if (session is SessionRef.Slot) {
        ListItem(
            headlineContent = { Text(from) },
            trailingContent = { Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null) },
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            modifier = Modifier.clickable { actions.onOpenSlot(session.slot) }.padding(horizontal = 8.dp),
        )
    } else {
        Detail(from)
    }
    Detail(pluralStringResource(R.plurals.plan_portions, detail.portions, detail.portions))
    if (detail.unassigned > 0) {
        Detail(pluralStringResource(R.plurals.plan_unassigned, detail.unassigned, detail.unassigned))
    }
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    detail.slotPortions?.let { SlotPortionsRow(it, R.string.plan_slot_portions, actions) }
    Action(R.drawable.ic_close, stringResource(R.string.plan_detail_unassign), actions.onUnassign)
}

@Composable
private fun RecipePicker(picker: RecipePickerUi, actions: SlotDetailActions) {
    RecipeSearch(
        title = stringResource(if (picker.role == DishRole.MAIN) R.string.plan_picker_title_main else R.string.plan_picker_title_side),
        query = picker.query,
        candidates = picker.candidates,
        onQueryChange = actions.onPickerQueryChange,
        onPick = actions.onSwap,
        onBack = actions.onDismissPicker,
        modifier = Modifier.navigationBarsPadding(),
        listModifier = Modifier.heightIn(max = 480.dp),
    )
}

/**
 * A recipe search: back and [title], the search field, then [candidates] with their bucket badges.
 * The swap picker in the slot sheet and Add meal's main and side pickers.
 */
@Composable
internal fun RecipeSearch(
    title: String,
    query: String,
    candidates: List<RecipeOptionUi>,
    onQueryChange: (String) -> Unit,
    onPick: (recipeId: Long) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    listModifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
) {
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
            }
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        }
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            label = { Text(stringResource(R.string.plan_picker_search)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        )
        if (candidates.isEmpty()) {
            Detail(stringResource(R.string.plan_picker_none), Modifier.padding(vertical = 16.dp))
        }
        LazyColumn(listModifier) {
            items(candidates, key = { it.id }) { recipe ->
                ListItem(
                    headlineContent = { Text(recipe.name) },
                    trailingContent = recipe.bucket?.let { bucket -> { RecipeBucketBadge(bucket) } },
                    colors = ListItemDefaults.colors(containerColor = containerColor),
                    modifier = Modifier.clickable { onPick(recipe.id) }.padding(horizontal = 8.dp),
                )
            }
        }
    }
}

/**
 * A portions stepper titled [title], from [current]. With [defaultPortions] it says what the default
 * is, and offers Reset to default ([onReset]) when [current] overrides it.
 */
@Composable
private fun PortionsDialog(
    title: String,
    current: Int,
    onDismiss: () -> Unit,
    defaultPortions: Int? = null,
    onReset: (() -> Unit)? = null,
    onSave: (Int) -> Unit,
) {
    var portions by rememberSaveable { mutableIntStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                    IconButton(onClick = { portions-- }, enabled = portions > 1) {
                        Icon(painterResource(R.drawable.ic_remove), contentDescription = stringResource(R.string.plan_portions_decrease))
                    }
                    Text("$portions", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(horizontal = 16.dp))
                    IconButton(onClick = { portions++ }, enabled = portions < MAX_PORTIONS) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.plan_portions_increase))
                    }
                }
                defaultPortions?.let {
                    Text(
                        stringResource(R.string.plan_portions_default, it),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                onReset?.let { reset ->
                    TextButton(onClick = reset) { Text(stringResource(R.string.plan_portions_reset)) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(portions) }, enabled = portions != current) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/**
 * "Portions here: 6 · Default 4" (#39 AC1): [label] takes the portions. Tapping it opens the
 * stepper with the default and, when overridden, Reset to default.
 */
@Composable
private fun SlotPortionsRow(portions: SlotPortionsUi, label: Int, actions: SlotDetailActions) {
    var editing by rememberSaveable { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(stringResource(label, portions.portions)) },
        supportingContent = {
            Text(
                if (portions.overridden) {
                    stringResource(R.string.plan_slot_portions_default_is, portions.default)
                } else {
                    stringResource(R.string.plan_slot_portions_default)
                },
            )
        },
        leadingContent = { Icon(painterResource(R.drawable.ic_edit), contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.clickable { editing = true }.padding(horizontal = 8.dp),
    )
    if (editing) {
        PortionsDialog(
            title = stringResource(R.string.plan_slot_portions_title),
            current = portions.portions,
            onDismiss = { editing = false },
            defaultPortions = portions.default,
            onReset = if (portions.overridden) {
                {
                    editing = false
                    actions.onSetSlotPortions(null)
                }
            } else {
                null
            },
        ) {
            editing = false
            actions.onSetSlotPortions(it)
        }
    }
}

/** After a slot's portions change: cook more to match (#39 AC2), or the leftovers no longer cover slots (AC3). */
@Composable
private fun SlotPortionsPromptDialog(prompt: SlotPortionsPrompt, today: LocalDate, actions: SlotDetailActions) {
    when (prompt) {
        is SlotPortionsPrompt.ScaleCook -> AlertDialog(
            onDismissRequest = actions.onDismissSlotPortionsPrompt,
            title = { Text(pluralStringResource(R.plurals.plan_scale_title, prompt.eaten, prompt.eaten, prompt.cooks)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(pluralStringResource(R.plurals.plan_scale_message, prompt.eaten, prompt.eaten))
                    if (prompt.uncovered.isNotEmpty()) {
                        Text(stringResource(R.string.plan_scale_uncovered, slotsText(prompt.uncovered, today)))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = actions.onScaleCook) { Text(stringResource(R.string.plan_scale_confirm, prompt.eaten)) }
            },
            dismissButton = {
                TextButton(onClick = actions.onDismissSlotPortionsPrompt) { Text(stringResource(R.string.plan_scale_keep, prompt.cooks)) }
            },
        )
        is SlotPortionsPrompt.Uncovered -> AlertDialog(
            onDismissRequest = actions.onDismissSlotPortionsPrompt,
            title = { Text(stringResource(R.string.plan_uncovered_title)) },
            text = { Text(stringResource(R.string.plan_uncovered_message, dishesText(prompt.dishes), slotsText(prompt.uncovered, today))) },
            confirmButton = {
                TextButton(onClick = actions.onDismissSlotPortionsPrompt) { Text(stringResource(R.string.action_ok)) }
            },
        )
    }
}

@Composable
internal fun MoveDialog(targets: List<SlotRef>, today: LocalDate, onDismiss: () -> Unit, onMove: (SlotRef) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.plan_move_title)) },
        text = {
            if (targets.isEmpty()) {
                Text(stringResource(R.string.plan_move_none))
            } else {
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(targets, key = { "${it.date}-${it.mealType}" }) { target ->
                        Text(
                            stringResource(
                                R.string.plan_detail_title,
                                dayLabel(target.date, today),
                                stringResource(if (target.mealType == MealType.LUNCH) R.string.meal_type_lunch else R.string.meal_type_dinner),
                            ),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onMove(target) }
                                .padding(vertical = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun ConfirmDialog(
    title: String,
    message: String,
    leftovers: List<SlotRef>,
    today: LocalDate,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(message)
                if (leftovers.isNotEmpty()) Text(stringResource(R.string.plan_confirm_leftovers, slotsText(leftovers, today)))
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** "Thu lunch, Fri dinner and Sat lunch". */
@Composable
internal fun slotsText(slots: List<SlotRef>, today: LocalDate): String = listText(slots.map { slotRefLabel(it, today) })

/** The snackbar text for [message]. */
@Composable
internal fun messageText(message: PlanMessage, today: LocalDate): String {
    fun withCleared(text: String, cleared: List<SlotRef>) = text to cleared
    val (text, cleared) = when (message) {
        is PlanMessage.Moved -> withCleared(stringResource(R.string.plan_msg_moved, slotRefLabel(message.to, today)), message.cleared)
        is PlanMessage.PortionsChanged ->
            withCleared(pluralStringResource(R.plurals.plan_msg_portions, message.portions, message.portions), message.cleared)
        is PlanMessage.Swapped -> withCleared(stringResource(R.string.plan_msg_swapped, message.recipe), message.cleared)
        is PlanMessage.SeasoningChanged -> withCleared(stringResource(R.string.plan_msg_seasoning), message.cleared)
        is PlanMessage.Removed -> withCleared(stringResource(R.string.plan_msg_removed), message.cleared)
        is PlanMessage.MealSkipped -> withCleared(stringResource(R.string.plan_msg_meal_skipped), message.cleared)
        PlanMessage.SlotSkipped -> withCleared(stringResource(R.string.plan_msg_slot_skipped), emptyList())
        PlanMessage.SkipCleared -> withCleared(stringResource(R.string.plan_msg_skip_cleared), emptyList())
        PlanMessage.Unassigned -> withCleared(stringResource(R.string.plan_msg_unassigned), emptyList())
        is PlanMessage.LeftoversAssigned -> withCleared(
            stringResource(R.string.plan_msg_leftovers_assigned, message.name, slotRefLabel(message.slot, today)),
            emptyList(),
        )
        PlanMessage.LeftoversUnavailable -> withCleared(stringResource(R.string.plan_msg_leftovers_unavailable), emptyList())
        PlanMessage.MealGone -> withCleared(stringResource(R.string.plan_msg_meal_gone), emptyList())
        PlanMessage.RecipeGone -> withCleared(stringResource(R.string.plan_msg_recipe_gone), emptyList())
        PlanMessage.SlotTaken -> withCleared(stringResource(R.string.plan_msg_slot_taken), emptyList())
        PlanMessage.SaveFailed -> withCleared(stringResource(R.string.plan_msg_save_failed), emptyList())
        is PlanMessage.MealAdded -> {
            val dishes = dishesText(message.dishes)
            val slot = slotRefLabel(message.slot, today)
            val text = if (message.leftoverSlots.isEmpty()) {
                stringResource(R.string.plan_msg_meal_added, dishes, slot)
            } else {
                stringResource(R.string.plan_msg_meal_added_leftovers, dishes, slot, slotsText(message.leftoverSlots, today))
            }
            withCleared(text, emptyList())
        }
        is PlanMessage.WeekAccepted -> withCleared(weekAcceptedText(message.accepted, today), emptyList())
    }
    return if (cleared.isEmpty()) text else stringResource(R.string.plan_msg_cleared, text, slotsText(cleared, today))
}

/** "Added 3 cook sessions to your plan · skipped Fri dinner (already planned) · kept 2 slots already planned". */
@Composable
private fun weekAcceptedText(accepted: WeekAccepted, today: LocalDate): String {
    var text = if (accepted.sessions == 0) {
        stringResource(R.string.plan_msg_week_none)
    } else {
        pluralStringResource(R.plurals.plan_msg_week_added, accepted.sessions, accepted.sessions)
    }
    if (accepted.skipped.isNotEmpty()) {
        val skipped = accepted.skipped.map { session ->
            val slot = slotRefLabel(SlotRef(session.date, MealType.DINNER), today)
            when (session.reason) {
                SkipReason.DINNER_TAKEN -> stringResource(R.string.plan_msg_week_skip_taken, slot)
                SkipReason.PAST -> stringResource(R.string.plan_msg_week_skip_past, slot)
                SkipReason.RECIPE_GONE -> stringResource(R.string.plan_msg_week_skip_recipe_gone, slot)
            }
        }
        text = stringResource(R.string.plan_msg_week_skipped, text, listText(skipped))
    }
    val kept = accepted.keptSlots.size
    if (kept > 0) text = pluralStringResource(R.plurals.plan_msg_week_kept, kept, text, kept)
    return text
}
