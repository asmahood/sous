package com.asmahood.sous.ui.plan

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.ui.recipes.AskAiSeasoning
import com.asmahood.sous.ui.recipes.AskAiSeasoningHost
import com.asmahood.sous.ui.recipes.AskAiSeasoningViewModel
import com.asmahood.sous.ui.recipes.RecipeBucketBadge
import com.asmahood.sous.ui.recipes.SeasoningChoiceRow
import com.asmahood.sous.ui.recipes.SeasoningPickerSheet
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/**
 * Add meal (#36 AC1-AC3), full screen: the meal for an empty slot, then its leftovers. [onClose]
 * leaves before anything is saved; [onFinished] once the meal is planned, with what was planned
 * (null if the meal went meanwhile).
 */
@Composable
fun AddMealScreen(
    onClose: () -> Unit,
    onFinished: (MealAdded?) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AddMealViewModel = hiltViewModel(),
    askAiViewModel: AskAiSeasoningViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val canAskAi by askAiViewModel.available.collectAsStateWithLifecycle()
    AskAiSeasoningHost(askAiViewModel, onChoose = viewModel::onChooseSeasoning)
    val snackbarHostState = remember { SnackbarHostState() }
    val currentOnFinished by rememberUpdatedState(onFinished)
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is AddMealEvent.Finished -> currentOnFinished(event.result)
                is AddMealEvent.Message -> launch {
                    val today = when (val current = viewModel.uiState.value) {
                        is AddMealUiState.Form -> current.today
                        is AddMealUiState.Leftovers -> current.today
                        AddMealUiState.Loading -> LocalDate.now()
                    }
                    snackbarHostState.showSnackbar(messageText(event.message, resources, today, locale), withDismissAction = true)
                }
            }
        }
    }
    AddMealScreen(
        state = state,
        actions = AddMealActions(
            onClose = onClose,
            onPickMain = viewModel::onPickMain,
            onAddSide = viewModel::onAddSide,
            onPickerQueryChange = viewModel::onPickerQueryChange,
            onDismissPicker = viewModel::onDismissPicker,
            onPick = viewModel::onPick,
            onRemoveSide = viewModel::onRemoveSide,
            onPortionsChange = viewModel::onPortionsChange,
            onSave = viewModel::onSave,
            onAcceptSuggestion = viewModel::onAcceptSuggestion,
            onPickSlots = viewModel::onPickSlots,
            onDismissPick = viewModel::onDismissPick,
            onToggleSlot = viewModel::onToggleSlot,
            onAssign = viewModel::onAssign,
            onNotNow = viewModel::onNotNow,
            onTooLateKeep = viewModel::onTooLateKeep,
            onTooLateMove = viewModel::onTooLateMove,
            onTooLateOtherMarinade = viewModel::onTooLateOtherMarinade,
            onDismissTooLateChoice = viewModel::onDismissTooLateChoice,
            onOpenSeasoningPicker = viewModel::onOpenSeasoningPicker,
            onDismissSeasoningPicker = viewModel::onDismissSeasoningPicker,
            onChooseSeasoning = viewModel::onChooseSeasoning,
            onAskAi = if (canAskAi) askAiViewModel::open else null,
            onMoveTo = viewModel::onMoveTo,
        ),
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

internal data class AddMealActions(
    val onClose: () -> Unit = {},
    val onPickMain: () -> Unit = {},
    val onAddSide: () -> Unit = {},
    val onPickerQueryChange: (String) -> Unit = {},
    val onDismissPicker: () -> Unit = {},
    val onPick: (recipeId: Long) -> Unit = {},
    val onRemoveSide: (recipeId: Long) -> Unit = {},
    val onPortionsChange: (Int) -> Unit = {},
    val onSave: () -> Unit = {},
    val onAcceptSuggestion: () -> Unit = {},
    val onPickSlots: () -> Unit = {},
    val onDismissPick: () -> Unit = {},
    val onToggleSlot: (SlotRef) -> Unit = {},
    val onAssign: () -> Unit = {},
    val onNotNow: () -> Unit = {},
    /** The too-late warning (#15 AC5): keep the marinade, move the meal, or pick another. */
    val onTooLateKeep: () -> Unit = {},
    val onTooLateMove: () -> Unit = {},
    val onTooLateOtherMarinade: () -> Unit = {},
    /** Back from the seasoning picker or the slots to move to, to the warning. */
    val onDismissTooLateChoice: () -> Unit = {},
    /** A dish's seasoning row (#389): opens the picker for it (recipe id of the main or a side). */
    val onOpenSeasoningPicker: (baseId: Long) -> Unit = {},
    /** Closes the seasoning picker (back to the too-late warning from its own). */
    val onDismissSeasoningPicker: () -> Unit = {},
    val onChooseSeasoning: (recipeId: Long?) -> Unit = {},
    /** Ask AI in the seasoning picker (#390); null hides it (no cloud AI set up). */
    val onAskAi: ((AskAiSeasoning) -> Unit)? = null,
    val onMoveTo: (SlotRef) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddMealScreen(
    state: AddMealUiState,
    actions: AddMealActions,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val form = state as? AddMealUiState.Form
    val leftovers = state as? AddMealUiState.Leftovers
    // Back closes what is open over the step first; on the leftovers step it leaves them unassigned.
    BackHandler(enabled = form?.picker != null, onBack = actions.onDismissPicker)
    BackHandler(enabled = leftovers != null && leftovers.pick != null, onBack = actions.onDismissPick)
    BackHandler(enabled = leftovers != null && leftovers.pick == null, onBack = actions.onNotNow)

    Scaffold(
        modifier = modifier,
        topBar = {
            if (form?.picker == null) {
                TopAppBar(
                    title = {
                        Column {
                            val title = if (leftovers != null) R.string.add_meal_leftovers_title else R.string.add_meal_title
                            Text(stringResource(title), modifier = Modifier.semantics { heading() })
                            when (state) {
                                is AddMealUiState.Form -> SlotSubtitle(state.slot, state.today)
                                is AddMealUiState.Leftovers -> SlotSubtitle(state.slot, state.today)
                                AddMealUiState.Loading -> Unit
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = if (leftovers != null) actions.onNotNow else actions.onClose) {
                            Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.action_close))
                        }
                    },
                    actions = {
                        if (form != null) {
                            TextButton(onClick = actions.onSave, enabled = form.canSave) {
                                Text(stringResource(R.string.action_save))
                            }
                        }
                    },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding)
        when (state) {
            AddMealUiState.Loading -> Box(contentModifier, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            is AddMealUiState.Form -> {
                val picker = state.picker
                if (picker != null) {
                    RecipeSearch(
                        title = stringResource(if (picker.role == DishRole.MAIN) R.string.add_meal_picker_main else R.string.add_meal_picker_side),
                        query = picker.query,
                        candidates = picker.candidates,
                        onQueryChange = actions.onPickerQueryChange,
                        onPick = actions.onPick,
                        onBack = actions.onDismissPicker,
                        modifier = contentModifier,
                        listModifier = Modifier.navigationBarsPadding(),
                        containerColor = MaterialTheme.colorScheme.surface,
                    )
                } else {
                    MealForm(state, actions, contentModifier)
                }
            }
            is AddMealUiState.Leftovers -> {
                val pick = state.pick
                if (pick == null) {
                    Suggestion(state, actions, contentModifier)
                } else {
                    PickSlots(state, pick, actions, contentModifier)
                }
            }
        }
    }
    if (form != null) {
        form.tooLate?.let {
            TooLateDialog(it, form.today, onMove = actions.onTooLateMove, onOtherMarinade = actions.onTooLateOtherMarinade, onKeep = actions.onTooLateKeep)
        }
        form.seasoningPicker?.let {
            SeasoningPickerSheet(it, onChoose = actions.onChooseSeasoning, onDismiss = actions.onDismissSeasoningPicker, onAskAi = actions.onAskAi)
        }
        form.moveTargets?.let { MoveDialog(it, form.today, onDismiss = actions.onDismissTooLateChoice, onMove = actions.onMoveTo) }
    }
}

@Composable
private fun SlotSubtitle(slot: SlotRef, today: LocalDate) {
    Text(
        slotTitle(slot, today),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** "Tomorrow · Dinner", "Fri 11 Dec · Lunch". */
@Composable
private fun slotTitle(slot: SlotRef, today: LocalDate): String = stringResource(
    R.string.plan_detail_title,
    dayLabel(slot.date, today),
    stringResource(if (slot.mealType == MealType.LUNCH) R.string.meal_type_lunch else R.string.meal_type_dinner),
)

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
    )
}

/** Dish [baseId]'s seasoning row, when it's seasoned (#389). */
@Composable
private fun DishSeasoning(state: AddMealUiState.Form, baseId: Long, actions: AddMealActions) {
    val seasoning = state.seasonings.firstOrNull { it.baseId == baseId } ?: return
    SeasoningChoiceRow(
        kind = seasoning.kind,
        name = seasoning.selectedName,
        noneChosen = seasoning.noneChosen,
        onOpen = { actions.onOpenSeasoningPicker(baseId) },
        modifier = Modifier.padding(start = 16.dp),
    )
}

@Composable
private fun MealForm(state: AddMealUiState.Form, actions: AddMealActions, modifier: Modifier) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        SectionLabel(stringResource(R.string.add_meal_main))
        val main = state.main
        if (main == null) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.add_meal_pick_main)) },
                leadingContent = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                modifier = Modifier.clickable(onClick = actions.onPickMain),
            )
        } else {
            val change = stringResource(R.string.add_meal_change_main)
            ListItem(
                headlineContent = { Text(main.name) },
                supportingContent = { Text(change) },
                trailingContent = main.bucket?.let { { RecipeBucketBadge(it) } },
                modifier = Modifier.clickable(onClickLabel = change, onClick = actions.onPickMain),
            )
            DishSeasoning(state, main.id, actions)
        }

        SectionLabel(stringResource(R.string.add_meal_sides))
        state.sides.forEach { side ->
            ListItem(
                headlineContent = { Text(side.name) },
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        side.bucket?.let { RecipeBucketBadge(it) }
                        IconButton(onClick = { actions.onRemoveSide(side.id) }) {
                            Icon(
                                painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.add_meal_remove_side, side.name),
                            )
                        }
                    }
                },
            )
            DishSeasoning(state, side.id, actions)
        }
        ListItem(
            headlineContent = { Text(stringResource(R.string.add_meal_add_side)) },
            leadingContent = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
            modifier = Modifier.clickable(onClick = actions.onAddSide),
        )

        SectionLabel(stringResource(R.string.add_meal_portions))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
            IconButton(onClick = { actions.onPortionsChange(state.portions - 1) }, enabled = state.portions > 1) {
                Icon(painterResource(R.drawable.ic_remove), contentDescription = stringResource(R.string.plan_portions_decrease))
            }
            Text("${state.portions}", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(horizontal = 16.dp))
            IconButton(
                onClick = { actions.onPortionsChange(state.portions + 1) },
                enabled = state.portions < AddMealViewModel.MAX_PORTIONS,
            ) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.plan_portions_increase))
            }
        }
        val eats = buildList {
            add(pluralStringResource(R.plurals.plan_eats_here, state.eatsHere, state.eatsHere))
            if (state.leftovers > 0) add(pluralStringResource(R.plurals.add_meal_left_over, state.leftovers, state.leftovers))
        }
        Text(
            eats.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        if (state.saving) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
    }
}

@Composable
private fun Suggestion(state: AddMealUiState.Leftovers, actions: AddMealActions, modifier: Modifier) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Text(
            pluralStringResource(R.plurals.add_meal_leftovers_headline, state.total, state.total),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
        )
        Text(
            stringResource(R.string.add_meal_leftovers_planned, dishesText(state.dishes), slotRefLabel(state.slot, state.today)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (state.suggestion.isEmpty()) {
            Text(
                stringResource(R.string.add_meal_no_suggestion),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(16.dp),
            )
        } else {
            SectionLabel(stringResource(R.string.add_meal_suggested))
            state.suggestion.forEach { slot ->
                ListItem(
                    headlineContent = { Text(slotTitle(slot.ref, state.today)) },
                    trailingContent = { Text(pluralStringResource(R.plurals.plan_portions, slot.portions, slot.portions)) },
                )
            }
            if (state.suggestionUnassigned > 0) {
                Text(
                    pluralStringResource(R.plurals.plan_unassigned, state.suggestionUnassigned, state.suggestionUnassigned),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        ) {
            if (state.suggestion.isNotEmpty()) {
                Button(onClick = actions.onAcceptSuggestion, enabled = !state.saving, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.add_meal_accept))
                }
            }
            OutlinedButton(onClick = actions.onPickSlots, enabled = !state.saving, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.add_meal_pick_slots))
            }
            TextButton(onClick = actions.onNotNow, enabled = !state.saving, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.add_meal_not_now))
            }
        }
    }
}

@Composable
private fun PickSlots(state: AddMealUiState.Leftovers, pick: LeftoverPickUi, actions: AddMealActions, modifier: Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
            IconButton(onClick = actions.onDismissPick) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
            }
            Text(
                stringResource(R.string.add_meal_pick_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
        }
        if (pick.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.weight(1f)) {
            items(pick.rows, key = { "${it.ref.date}-${it.ref.mealType}" }) { row -> SlotRow(row, state.today, actions) }
        }
        HorizontalDivider()
        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(
                    if (pick.unassigned > 0) {
                        pluralStringResource(R.plurals.add_meal_unassigned_of, pick.unassigned, pick.unassigned, state.total)
                    } else {
                        stringResource(R.string.add_meal_all_assigned)
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = actions.onAssign, enabled = pick.canAssign && !state.saving) {
                    Text(stringResource(R.string.add_meal_assign))
                }
            }
        }
    }
}

@Composable
private fun SlotRow(row: LeftoverRowUi, today: LocalDate, actions: AddMealActions) {
    val enabled = row.disabled == null
    val supporting = row.disabled?.let { reasonText(it, row.portions, today) }
        ?: pluralStringResource(R.plurals.plan_portions, row.portions, row.portions)
    ListItem(
        headlineContent = { Text(slotTitle(row.ref, today)) },
        supportingContent = { Text(supporting) },
        leadingContent = { Checkbox(checked = row.checked, onCheckedChange = null, enabled = enabled) },
        colors = ListItemDefaults.colors(),
        modifier = Modifier
            .clickable(enabled = enabled) { actions.onToggleSlot(row.ref) }
            .then(if (enabled) Modifier else Modifier.alpha(DISABLED_ALPHA)),
    )
}

private const val DISABLED_ALPHA = 0.6f

@Composable
private fun reasonText(reason: DisabledReason, portions: Int, today: LocalDate): String = when (reason) {
    DisabledReason.BeforeCook -> stringResource(R.string.add_meal_reason_before_cook)
    DisabledReason.Skipped -> stringResource(R.string.add_meal_reason_skipped)
    is DisabledReason.Taken ->
        if (reason.dishes.isEmpty()) stringResource(R.string.add_meal_reason_taken) else stringResource(R.string.add_meal_reason_taken_by, dishesText(reason.dishes))
    is DisabledReason.PastUseBy -> reason.lastDate?.let { stringResource(R.string.add_meal_reason_past_use_by_date, shortDate(it)) }
        ?: stringResource(R.string.add_meal_reason_past_use_by)
    DisabledReason.NotEnough -> pluralStringResource(R.plurals.add_meal_reason_not_enough, portions, portions)
}

/** The snackbar text for [message], outside composition (it is shown from the event collector). */
private fun messageText(
    message: AddMealMessage,
    resources: android.content.res.Resources,
    today: LocalDate,
    locale: java.util.Locale,
): String {
    fun slot(ref: SlotRef): String {
        val day = when (ref.date) {
            today -> resources.getString(R.string.plan_day_today)
            today.plusDays(1) -> resources.getString(R.string.plan_day_tomorrow)
            else -> ref.date.format(DateTimeFormatter.ofPattern("EEE d MMM", locale))
        }
        val type = resources.getString(if (ref.mealType == MealType.LUNCH) R.string.meal_type_lunch else R.string.meal_type_dinner)
        return resources.getString(R.string.plan_detail_title, day, type)
    }
    return when (message) {
        AddMealMessage.SlotTaken -> resources.getString(R.string.add_meal_msg_slot_taken)
        AddMealMessage.RecipeGone -> resources.getString(R.string.plan_msg_recipe_gone)
        AddMealMessage.MealGone -> resources.getString(R.string.plan_msg_meal_gone)
        AddMealMessage.SaveFailed -> resources.getString(R.string.add_meal_msg_save_failed)
        is AddMealMessage.LeftoverSlotTaken -> resources.getString(R.string.add_meal_msg_leftover_taken, slot(message.slot))
        is AddMealMessage.BeforeCook -> resources.getString(R.string.add_meal_msg_before_cook, slot(message.slot))
        is AddMealMessage.PastUseBy -> resources.getString(
            R.string.add_meal_msg_past_use_by,
            message.lastDate.format(DateTimeFormatter.ofPattern("EEE d MMM", locale)),
            slot(message.slot),
        )
        is AddMealMessage.NotEnough ->
            resources.getQuantityString(R.plurals.add_meal_msg_not_enough, message.available, message.available, slot(message.slot))
    }
}

@PreviewLightDark
@Composable
private fun AddMealFormPreview() {
    val today = LocalDate.of(2026, 12, 8)
    SousTheme {
        AddMealScreen(
            state = AddMealUiState.Form(
                slot = SlotRef(today.plusDays(3), MealType.DINNER),
                today = today,
                main = RecipeOptionUi(1, "Chili", Bucket.READY),
                sides = listOf(RecipeOptionUi(2, "Rice", Bucket.ALMOST)),
                portions = 6,
                eatsHere = 2,
            ),
            actions = AddMealActions(),
        )
    }
}

@PreviewLightDark
@Composable
private fun AddMealPickPreview() {
    val today = LocalDate.of(2026, 12, 8)
    val cook = SlotRef(today, MealType.DINNER)
    fun ref(days: Long, type: MealType) = SlotRef(today.plusDays(days), type)
    SousTheme {
        AddMealScreen(
            state = AddMealUiState.Leftovers(
                slot = cook,
                today = today,
                mealId = 1,
                dishes = listOf("Chili", "Rice"),
                total = 4,
                suggestion = emptyList(),
                suggestionUnassigned = 4,
                pick = LeftoverPickUi(
                    rows = listOf(
                        LeftoverRowUi(ref(1, MealType.LUNCH), 1, true, null),
                        LeftoverRowUi(ref(1, MealType.DINNER), 2, false, DisabledReason.Taken(listOf("Roast chicken"))),
                        LeftoverRowUi(ref(2, MealType.LUNCH), 1, false, null),
                        LeftoverRowUi(ref(2, MealType.DINNER), 2, false, DisabledReason.Skipped),
                        LeftoverRowUi(ref(4, MealType.LUNCH), 1, false, DisabledReason.PastUseBy(today.plusDays(3))),
                    ),
                    unassigned = 3,
                ),
            ),
            actions = AddMealActions(),
        )
    }
}
