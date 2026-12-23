package com.asmahood.sous.ui.week

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.week.DraftLeftoversResult
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.plan.ClashKind
import com.asmahood.sous.engine.plan.VarietyClash
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.ui.kitchen.useByText
import com.asmahood.sous.ui.plan.DisabledReason
import com.asmahood.sous.ui.plan.WeekAccepted
import com.asmahood.sous.ui.plan.dayLabel
import com.asmahood.sous.ui.plan.dishesText
import com.asmahood.sous.ui.plan.listText
import com.asmahood.sous.ui.plan.shortDate
import com.asmahood.sous.ui.plan.slotRefLabel
import com.asmahood.sous.ui.recipes.AskAiSeasoning
import com.asmahood.sous.ui.recipes.AskAiSeasoningHost
import com.asmahood.sous.ui.recipes.AskAiSeasoningViewModel
import com.asmahood.sous.ui.recipes.SeasoningChoiceRow
import com.asmahood.sous.ui.recipes.SeasoningPickerSheet
import com.asmahood.sous.ui.recipes.RecipeBucketBadge
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.theme.extendedColors
import java.time.LocalDate

/** What the draft screen can do. */
internal data class PlanWeekDraftActions(
    /** Leave without accepting: drops the draft (asked first once it's edited). */
    val onDiscard: () -> Unit = {},
    val onSwap: (date: LocalDate, recipeId: Long) -> Unit = { _, _ -> },
    val onSetLocked: (date: LocalDate, locked: Boolean) -> Unit = { _, _ -> },
    val onRemove: (date: LocalDate) -> Unit = {},
    val onRegenerate: () -> Unit = {},
    val onAccept: () -> Unit = {},
    val onRemoveSide: (date: LocalDate, recipeId: Long) -> Unit = { _, _ -> },
    val onOpenSides: (date: LocalDate) -> Unit = {},
    val onToggleSide: (recipeId: Long) -> Unit = {},
    val onDismissSides: () -> Unit = {},
    val onAddSides: () -> Unit = {},
    val onOpenLeftovers: (date: LocalDate) -> Unit = {},
    val onToggleLeftover: (SlotRef) -> Unit = {},
    val onDismissLeftovers: () -> Unit = {},
    val onSaveLeftovers: () -> Unit = {},
    /** A session's seasoning row (#389): opens the picker for its main or side [baseId]. */
    val onOpenSeasoningPicker: (date: LocalDate, baseId: Long) -> Unit = { _, _ -> },
    val onDismissSeasoningPicker: () -> Unit = {},
    /** The picker's choice: a seasoning's id, null for None this time. */
    val onChooseSeasoning: (Long?) -> Unit = {},
    /** Ask AI in the seasoning picker (#390); null hides it (no cloud AI set up). */
    val onAskAi: ((AskAiSeasoning) -> Unit)? = null,
)

/** A snackbar the draft screen shows. */
internal sealed interface DraftMessage {
    data object SessionChanged : DraftMessage

    data object Failed : DraftMessage

    data object AcceptFailed : DraftMessage

    /** Saving where the leftovers go was refused for [refusal]. */
    data class LeftoversRefused(val refusal: DraftLeftoversResult) : DraftMessage
}

/**
 * The Plan my week draft (#37 AC2, AC6, AC7, AC9), full screen. Leaving without accepting drops the
 * draft and calls [onBack]; accepting it calls [onAccepted] with what was written.
 */
@Composable
fun PlanWeekDraftScreen(
    onBack: () -> Unit,
    onAccepted: (WeekAccepted) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PlanWeekDraftViewModel = hiltViewModel(),
    askAiViewModel: AskAiSeasoningViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val canAskAi by askAiViewModel.available.collectAsStateWithLifecycle()
    AskAiSeasoningHost(askAiViewModel, onChoose = viewModel::chooseSeasoning)
    val currentOnAccepted by rememberUpdatedState(onAccepted)
    var message by remember { mutableStateOf<DraftMessage?>(null) }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is PlanWeekDraftEvent.Accepted -> currentOnAccepted(event.accepted)
                PlanWeekDraftEvent.SessionChanged -> message = DraftMessage.SessionChanged
                PlanWeekDraftEvent.Failed -> message = DraftMessage.Failed
                PlanWeekDraftEvent.AcceptFailed -> message = DraftMessage.AcceptFailed
                is PlanWeekDraftEvent.LeftoversRefused -> message = DraftMessage.LeftoversRefused(event.refusal)
            }
        }
    }
    PlanWeekDraftScreen(
        state = state,
        actions = PlanWeekDraftActions(
            onDiscard = {
                viewModel.discard()
                onBack()
            },
            onSwap = viewModel::swap,
            onSetLocked = viewModel::setLocked,
            onRemove = viewModel::remove,
            onRegenerate = viewModel::regenerate,
            onAccept = viewModel::accept,
            onRemoveSide = viewModel::removeSide,
            onOpenSides = viewModel::openSides,
            onToggleSide = viewModel::toggleSide,
            onDismissSides = viewModel::dismissSides,
            onAddSides = viewModel::addSides,
            onOpenLeftovers = viewModel::openLeftovers,
            onToggleLeftover = viewModel::toggleLeftover,
            onDismissLeftovers = viewModel::dismissLeftovers,
            onSaveLeftovers = viewModel::saveLeftovers,
            onOpenSeasoningPicker = viewModel::openSeasoningPicker,
            onDismissSeasoningPicker = viewModel::dismissSeasoningPicker,
            onChooseSeasoning = viewModel::chooseSeasoning,
            onAskAi = if (canAskAi) askAiViewModel::open else null,
        ),
        modifier = modifier,
        message = message,
        onMessageShown = { message = null },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlanWeekDraftScreen(
    state: PlanWeekDraftUiState,
    actions: PlanWeekDraftActions,
    modifier: Modifier = Modifier,
    message: DraftMessage? = null,
    onMessageShown: () -> Unit = {},
) {
    val ready = state as? PlanWeekDraftUiState.Ready
    val snackbarHostState = remember { SnackbarHostState() }
    if (message != null) {
        val text = messageText(message, ready?.today ?: LocalDate.now())
        LaunchedEffect(message) {
            snackbarHostState.showSnackbar(text, withDismissAction = true)
            onMessageShown()
        }
    }
    var confirmingDiscard by rememberSaveable { mutableStateOf(false) }
    val leave = { if (ready?.edited == true) confirmingDiscard = true else actions.onDiscard() }
    BackHandler(onBack = leave)

    Scaffold(
        modifier = modifier,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text(stringResource(R.string.plan_week_draft_title), modifier = Modifier.semantics { heading() })
                            if (ready != null && ready.days.isNotEmpty()) {
                                Text(rangeText(ready.days), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = leave) {
                            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                        }
                    },
                )
                if (ready?.busy == true) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        bottomBar = { if (ready != null) DraftBar(ready, actions) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding)
        when (state) {
            PlanWeekDraftUiState.Loading -> Box(contentModifier, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            PlanWeekDraftUiState.Gone -> GoneMessage(actions.onDiscard, contentModifier)
            is PlanWeekDraftUiState.Ready -> DraftList(state, actions, contentModifier)
        }
    }

    if (confirmingDiscard) {
        AlertDialog(
            onDismissRequest = { confirmingDiscard = false },
            title = { Text(stringResource(R.string.plan_draft_discard_title)) },
            text = { Text(stringResource(R.string.plan_draft_discard_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmingDiscard = false
                    actions.onDiscard()
                }) { Text(stringResource(R.string.action_discard)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDiscard = false }) { Text(stringResource(R.string.action_keep_editing)) }
            },
        )
    }
}

/** The snackbar text for [message]; a leftover refusal reads like Add meal's. */
@Composable
private fun messageText(message: DraftMessage, today: LocalDate): String = when (message) {
    DraftMessage.SessionChanged -> stringResource(R.string.plan_draft_session_changed)
    DraftMessage.Failed -> stringResource(R.string.plan_draft_failed)
    DraftMessage.AcceptFailed -> stringResource(R.string.plan_draft_accept_failed)
    is DraftMessage.LeftoversRefused -> when (val refusal = message.refusal) {
        is DraftLeftoversResult.SlotTaken -> stringResource(R.string.add_meal_msg_leftover_taken, slotTitle(refusal.slot, today))
        is DraftLeftoversResult.NotAfterCook -> stringResource(R.string.add_meal_msg_before_cook, slotTitle(refusal.slot, today))
        is DraftLeftoversResult.PastUseBy ->
            stringResource(R.string.add_meal_msg_past_use_by, shortDate(refusal.lastDate), slotTitle(refusal.slot, today))
        is DraftLeftoversResult.NotEnoughPortions ->
            pluralStringResource(R.plurals.add_meal_msg_not_enough, refusal.available, refusal.available, slotTitle(refusal.slot, today))
        is DraftLeftoversResult.Assigned, DraftLeftoversResult.NoDraft, is DraftLeftoversResult.NoSession ->
            stringResource(R.string.plan_draft_session_changed)
    }
}

/** "Tomorrow · Dinner", "Fri 11 Dec · Lunch". */
@Composable
private fun slotTitle(slot: SlotRef, today: LocalDate): String = stringResource(
    R.string.plan_detail_title,
    dayLabel(slot.date, today),
    stringResource(if (slot.mealType == MealType.LUNCH) R.string.meal_type_lunch else R.string.meal_type_dinner),
)

@Composable
private fun rangeText(days: List<DraftDayUi>): String {
    val first = days.first().date
    val last = days.last().date
    return if (first == last) shortDate(first) else stringResource(R.string.plan_week_range, shortDate(first), shortDate(last))
}

@Composable
private fun GoneMessage(onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.plan_draft_gone), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Button(onClick = onBack, modifier = Modifier.padding(top = 16.dp)) { Text(stringResource(R.string.plan_draft_back_to_setup)) }
    }
}

@Composable
private fun DraftList(state: PlanWeekDraftUiState.Ready, actions: PlanWeekDraftActions, modifier: Modifier = Modifier) {
    var swapping by rememberSaveable { mutableStateOf<Long?>(null) }
    var removing by rememberSaveable { mutableStateOf<Long?>(null) }
    LazyColumn(modifier = modifier, contentPadding = PaddingValues(bottom = 16.dp)) {
        item(key = "summary") { SummaryCard(state.summary, state.today) }
        items(state.days, key = { it.date.toString() }) { day ->
            DayBlock(
                day = day,
                today = state.today,
                enabled = !state.busy,
                onSwap = { swapping = it.toEpochDay() },
                onSetLocked = actions.onSetLocked,
                onRemove = { removing = it.toEpochDay() },
                onRemoveSide = actions.onRemoveSide,
                onAddSide = actions.onOpenSides,
                onLeftovers = actions.onOpenLeftovers,
                onSeasoning = actions.onOpenSeasoningPicker,
            )
        }
    }
    state.sidePicker?.let { SidesSheet(it, actions) }
    state.seasoningPicker?.let {
        SeasoningPickerSheet(it, onChoose = actions.onChooseSeasoning, onDismiss = actions.onDismissSeasoningPicker, onAskAi = actions.onAskAi)
    }
    state.leftoverPick?.let { LeftoverPickSheet(it, state.today, state.busy, actions) }
    swapping?.let { epochDay ->
        val session = state.session(LocalDate.ofEpochDay(epochDay))
        if (session == null) {
            swapping = null
        } else {
            SwapSheet(
                session = session,
                today = state.today,
                onDismiss = { swapping = null },
                onPick = { recipeId ->
                    swapping = null
                    actions.onSwap(session.date, recipeId)
                },
            )
        }
    }
    removing?.let { epochDay ->
        val session = state.session(LocalDate.ofEpochDay(epochDay))
        if (session == null) {
            removing = null
        } else {
            AlertDialog(
                onDismissRequest = { removing = null },
                title = { Text(stringResource(R.string.plan_draft_remove_title, session.name)) },
                text = { Text(stringResource(R.string.plan_draft_remove_text)) },
                confirmButton = {
                    TextButton(onClick = {
                        removing = null
                        actions.onRemove(session.date)
                    }) { Text(stringResource(R.string.plan_draft_remove)) }
                },
                dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.action_cancel)) } },
            )
        }
    }
}

@Composable
private fun SummaryCard(summary: DraftSummaryUi, today: LocalDate) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val expandable = summary.groceryCount > 0 || summary.useSoonCount > 0
    val toggleDescription = stringResource(if (expanded) R.string.plan_draft_summary_hide else R.string.plan_draft_summary_show)
    Card(Modifier.fillMaxWidth().padding(16.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .then(
                    if (expandable) {
                        Modifier.clickable(role = Role.Button, onClickLabel = toggleDescription) { expanded = !expanded }
                            .semantics { stateDescription = toggleDescription }
                    } else {
                        Modifier
                    },
                )
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(summaryText(summary), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                if (expandable) {
                    Icon(
                        painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                        contentDescription = null,
                    )
                }
            }
            if (expanded) {
                if (summary.groceryItems.isNotEmpty()) {
                    SummaryHeading(stringResource(R.string.plan_draft_to_buy))
                    Text(listText(summary.groceryItems), style = MaterialTheme.typography.bodyMedium)
                }
                if (summary.useSoon.isNotEmpty()) {
                    SummaryHeading(stringResource(R.string.plan_draft_use_soon))
                    summary.useSoon.forEach { UseSoonRow(it) }
                }
            }
        }
    }
}

@Composable
private fun SummaryHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() },
    )
}

@Composable
private fun UseSoonRow(item: UseSoonUi) {
    Row(Modifier.padding(vertical = 2.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        if (item.used) {
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = stringResource(R.string.plan_draft_used_description),
                tint = MaterialTheme.extendedColors.ready.color,
                modifier = Modifier.size(18.dp),
            )
        } else {
            Spacer(Modifier.size(18.dp))
        }
        Column(Modifier.padding(start = 8.dp)) {
            Text(item.name, style = MaterialTheme.typography.bodyMedium)
            item.useBy?.let {
                Text(useByText(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** "Needs 6 grocery items · Uses 4 of 5 expiring items you could still use". */
@Composable
internal fun summaryText(summary: DraftSummaryUi): String {
    val grocery = if (summary.groceryCount == 0) {
        stringResource(R.string.plan_draft_nothing_to_buy)
    } else {
        pluralStringResource(R.plurals.plan_draft_needs_grocery, summary.groceryCount, summary.groceryCount)
    }
    if (summary.useSoonCount == 0) return grocery
    val useSoon = pluralStringResource(R.plurals.plan_draft_uses_use_soon, summary.useSoonCount, summary.useSoonUsedCount, summary.useSoonCount)
    return stringResource(R.string.plan_draft_summary, grocery, useSoon)
}

@Composable
private fun DayBlock(
    day: DraftDayUi,
    today: LocalDate,
    enabled: Boolean,
    onSwap: (LocalDate) -> Unit,
    onSetLocked: (LocalDate, Boolean) -> Unit,
    onRemove: (LocalDate) -> Unit,
    onRemoveSide: (LocalDate, Long) -> Unit,
    onAddSide: (LocalDate) -> Unit,
    onLeftovers: (LocalDate) -> Unit,
    onSeasoning: (LocalDate, Long) -> Unit = { _, _ -> },
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        HorizontalDivider()
        Text(
            dayLabel(day.date, today),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() },
        )
        SlotRow(stringResource(R.string.plan_draft_lunch), day.lunch, today)
        val dinner = day.dinner
        if (dinner is DraftSlotUi.Cook) {
            SessionCard(
                session = dinner.session,
                today = today,
                enabled = enabled,
                onSwap = { onSwap(day.date) },
                onSetLocked = { onSetLocked(day.date, it) },
                onRemove = { onRemove(day.date) },
                onRemoveSide = { onRemoveSide(day.date, it) },
                onAddSide = { onAddSide(day.date) },
                onLeftovers = { onLeftovers(day.date) },
                onSeasoning = { onSeasoning(day.date, it) },
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
        } else {
            SlotRow(stringResource(R.string.plan_draft_dinner), dinner, today, Modifier.padding(bottom = 8.dp))
        }
    }
}

@Composable
private fun SlotRow(label: String, slot: DraftSlotUi, today: LocalDate, modifier: Modifier = Modifier) {
    val muted = slot is DraftSlotUi.Gap || slot is DraftSlotUi.NoCandidate
    Row(modifier.fillMaxWidth().padding(vertical = 6.dp).semantics(mergeDescendants = true) {}) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(72.dp),
        )
        Text(
            slotText(slot, today),
            style = MaterialTheme.typography.bodyMedium,
            color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun slotText(slot: DraftSlotUi, today: LocalDate): String = when (slot) {
    is DraftSlotUi.Cook -> slot.session.name
    is DraftSlotUi.Leftovers -> pluralStringResource(
        R.plurals.plan_draft_leftovers_line,
        slot.portions,
        slot.recipe,
        slot.portions,
        slotRefLabel(SlotRef(slot.cookDate, MealType.DINNER), today),
    )
    is DraftSlotUi.OnPlan -> stringResource(R.string.plan_draft_on_plan, keptText(slot.slot))
    DraftSlotUi.NoCandidate -> stringResource(R.string.plan_draft_no_candidate)
    DraftSlotUi.Gap -> stringResource(R.string.plan_draft_gap)
}

/**
 * A draft cook session: its main and how it stands, portions, leftovers and variety clashes, its
 * sides and where its leftovers go (#37 AC6), then its actions.
 */
@Composable
private fun SessionCard(
    session: SessionUi,
    today: LocalDate,
    enabled: Boolean,
    onSwap: () -> Unit,
    onSetLocked: (Boolean) -> Unit,
    onRemove: () -> Unit,
    onRemoveSide: (Long) -> Unit,
    onAddSide: () -> Unit,
    onLeftovers: () -> Unit,
    onSeasoning: (baseId: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).semantics(mergeDescendants = true) {}) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.plan_draft_dinner),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (session.locked) {
                    Icon(
                        painterResource(R.drawable.ic_lock),
                        contentDescription = stringResource(R.string.plan_draft_locked),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Text(session.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                RecipeBucketBadge(session.bucket)
                Text(
                    pluralStringResource(R.plurals.plan_draft_cooks, session.portions, session.portions),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (session.leftovers.isNotEmpty()) {
                Text(
                    stringResource(R.string.plan_draft_leftovers_for, leftoverSlotsText(session.leftovers, today)),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            if (session.sparePortions > 0) {
                Text(
                    pluralStringResource(R.plurals.plan_draft_spare, session.sparePortions, session.sparePortions),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Clashes(session.clashes, today, Modifier.padding(top = 6.dp))
        }
        // Each seasoned dish's rub, marinade, sauce and so on (#389), the main's first.
        session.seasonings.forEach { seasoning ->
            SeasoningChoiceRow(
                kind = seasoning.kind,
                name = seasoning.selectedName,
                noneChosen = seasoning.noneChosen,
                onOpen = { if (enabled) onSeasoning(seasoning.baseId) },
                forDish = session.sides.firstOrNull { it.recipeId == seasoning.baseId }?.name,
            )
        }
        Sides(session.sides, enabled, onRemoveSide, onAddSide, Modifier.padding(horizontal = 16.dp).padding(top = 8.dp))
        if (session.leftoverPortions > 0) {
            TextButton(onClick = onLeftovers, enabled = enabled, modifier = Modifier.padding(horizontal = 4.dp)) {
                Icon(painterResource(R.drawable.ic_edit), contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    stringResource(if (session.leftovers.isEmpty()) R.string.plan_draft_assign_leftovers else R.string.plan_draft_change_leftovers),
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onSwap, enabled = enabled && session.alternatives.isNotEmpty()) {
                Icon(painterResource(R.drawable.ic_swap_horiz), contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.plan_draft_swap), modifier = Modifier.padding(start = 6.dp))
            }
            TextButton(onClick = { onSetLocked(!session.locked) }, enabled = enabled) {
                Icon(
                    painterResource(if (session.locked) R.drawable.ic_lock_open else R.drawable.ic_lock),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    stringResource(if (session.locked) R.string.plan_draft_unlock else R.string.plan_draft_lock),
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            TextButton(onClick = onRemove, enabled = enabled) {
                Icon(painterResource(R.drawable.ic_delete), contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.plan_draft_remove), modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

/** The session's sides as chips to take off, then a chip to add one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Sides(
    sides: List<SideUi>,
    enabled: Boolean,
    onRemoveSide: (Long) -> Unit,
    onAddSide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text(
            stringResource(R.string.plan_draft_sides),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            sides.forEach { side ->
                val remove = stringResource(R.string.plan_draft_remove_side, side.name)
                InputChip(
                    selected = false,
                    onClick = { onRemoveSide(side.recipeId) },
                    enabled = enabled,
                    label = { Text(side.name) },
                    trailingIcon = {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = remove, modifier = Modifier.size(InputChipDefaults.IconSize))
                    },
                )
            }
            AssistChip(
                onClick = onAddSide,
                enabled = enabled,
                label = { Text(stringResource(R.string.plan_draft_add_side)) },
                leadingIcon = {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize))
                },
            )
        }
    }
}

/** "Tue lunch, Wed dinner (2) and Thu lunch": portions shown when more than one. */
@Composable
private fun leftoverSlotsText(leftovers: List<LeftoverUi>, today: LocalDate): String = listText(
    leftovers.map { leftover ->
        val slot = slotRefLabel(leftover.slot, today)
        if (leftover.portions > 1) stringResource(R.string.plan_draft_slot_portions, slot, leftover.portions) else slot
    },
)

@Composable
private fun Clashes(clashes: List<VarietyClash>, today: LocalDate, modifier: Modifier = Modifier) {
    if (clashes.isEmpty()) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        clashes.forEach { clash ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_error),
                    contentDescription = null,
                    tint = MaterialTheme.extendedColors.warning.color,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    clashText(clash, today),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.extendedColors.warning.color,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
    }
}

/** "Same cuisine as Fri dinner". */
@Composable
internal fun clashText(clash: VarietyClash, today: LocalDate): String {
    val neighbour = slotRefLabel(SlotRef(clash.date, MealType.DINNER), today)
    return stringResource(
        when (clash.kind) {
            ClashKind.CUISINE -> R.string.plan_draft_clash_cuisine
            ClashKind.PROTEIN -> R.string.plan_draft_clash_protein
            ClashKind.RECIPE -> R.string.plan_draft_clash_recipe
        },
        neighbour,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwapSheet(session: SessionUi, today: LocalDate, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text(
            stringResource(R.string.plan_draft_swap_title, slotRefLabel(SlotRef(session.date, MealType.DINNER), today)),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 4.dp).semantics { heading() },
        )
        Text(
            stringResource(R.string.plan_draft_swap_current, session.name),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp),
        )
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            items(session.alternatives, key = { it.recipeId }) { alternative ->
                ListItem(
                    headlineContent = { Text(alternative.name) },
                    supportingContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                RecipeBucketBadge(alternative.bucket)
                                Text(alternativeDetail(alternative))
                            }
                            Clashes(alternative.clashes, today)
                        }
                    },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.clickable { onPick(alternative.recipeId) },
                )
            }
        }
    }
}

/** "Cooks 6 portions · 2 missing". */
@Composable
private fun alternativeDetail(alternative: AlternativeUi): String {
    val portions = pluralStringResource(R.plurals.plan_draft_cooks, alternative.portions, alternative.portions)
    if (alternative.bucket == Bucket.READY || alternative.missingCount == 0) return portions
    return stringResource(
        R.string.plan_draft_summary,
        portions,
        pluralStringResource(R.plurals.plan_draft_missing, alternative.missingCount, alternative.missingCount),
    )
}

/** Add a side (#37 AC6, #34): the suggestions to tick, then Add. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SidesSheet(picker: SidePickerUi, actions: PlanWeekDraftActions) {
    ModalBottomSheet(onDismissRequest = actions.onDismissSides, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text(
            stringResource(R.string.plan_draft_sides_title, picker.mainName),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp).semantics { heading() },
        )
        when {
            picker.loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            picker.options.isEmpty() -> Text(
                stringResource(R.string.plan_draft_no_sides),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            )
            else -> LazyColumn(Modifier.weight(1f, fill = false)) {
                items(picker.options, key = { it.recipeId }) { option ->
                    val checked = option.recipeId in picker.picked
                    ListItem(
                        headlineContent = { Text(option.name) },
                        supportingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                RecipeBucketBadge(option.bucket)
                                if (option.bucket != Bucket.READY && option.missingCount > 0) {
                                    Text(pluralStringResource(R.plurals.plan_draft_missing, option.missingCount, option.missingCount))
                                }
                                if (option.sharesCuisine) Text(stringResource(R.string.plan_draft_same_cuisine))
                            }
                        },
                        leadingContent = { Checkbox(checked = checked, onCheckedChange = null) },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        modifier = Modifier.toggleable(value = checked, role = Role.Checkbox) { actions.onToggleSide(option.recipeId) },
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            Button(onClick = actions.onAddSides, enabled = picker.canAdd) {
                Text(
                    if (picker.picked.isEmpty()) {
                        stringResource(R.string.plan_draft_add_side)
                    } else {
                        pluralStringResource(R.plurals.plan_draft_add_sides, picker.picked.size, picker.picked.size)
                    },
                )
            }
        }
    }
}

/**
 * Where a session's leftovers go (#37 AC6), like Add meal's Pick slots: the week's slots it could
 * fill, ticked or disabled with the reason, and how many portions no ticked slot takes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LeftoverPickSheet(pick: DraftLeftoverPickUi, today: LocalDate, busy: Boolean, actions: PlanWeekDraftActions) {
    ModalBottomSheet(onDismissRequest = actions.onDismissLeftovers, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text(
            stringResource(R.string.plan_draft_leftovers_title, pick.mainName),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp).semantics { heading() },
        )
        Text(
            pluralStringResource(R.plurals.add_meal_leftovers_headline, pick.total, pick.total),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp),
        )
        LazyColumn(Modifier.weight(1f, fill = false)) {
            items(pick.rows, key = { "${it.ref.date}-${it.ref.mealType}" }) { row ->
                LeftoverPickRow(row, today, enabled = row.enabled && !busy, onToggle = { actions.onToggleLeftover(row.ref) })
            }
        }
        HorizontalDivider()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp),
        ) {
            Text(
                when {
                    pick.unassigned <= 0 -> stringResource(R.string.add_meal_all_assigned)
                    else -> pluralStringResource(R.plurals.add_meal_unassigned_of, pick.unassigned, pick.unassigned, pick.total)
                },
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = actions.onSaveLeftovers, enabled = pick.canSave && !busy) {
                Text(stringResource(R.string.plan_draft_leftovers_save))
            }
        }
    }
}

@Composable
private fun LeftoverPickRow(row: DraftLeftoverRowUi, today: LocalDate, enabled: Boolean, onToggle: () -> Unit) {
    val supporting = row.disabled?.let { reasonText(it, row.portions) }
        ?: pluralStringResource(R.plurals.plan_portions, row.portions, row.portions)
    ListItem(
        headlineContent = { Text(slotTitle(row.ref, today)) },
        supportingContent = { Text(supporting) },
        leadingContent = { Checkbox(checked = row.checked, onCheckedChange = null, enabled = enabled) },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier
            .toggleable(value = row.checked, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })
            .then(if (row.enabled) Modifier else Modifier.alpha(DISABLED_ALPHA)),
    )
}

private const val DISABLED_ALPHA = 0.6f

/** Why a slot can't take the leftovers, in Add meal's words. */
@Composable
private fun reasonText(reason: DisabledReason, portions: Int): String = when (reason) {
    DisabledReason.BeforeCook -> stringResource(R.string.add_meal_reason_before_cook)
    DisabledReason.Skipped -> stringResource(R.string.add_meal_reason_skipped)
    is DisabledReason.Taken ->
        if (reason.dishes.isEmpty()) stringResource(R.string.add_meal_reason_taken) else stringResource(R.string.add_meal_reason_taken_by, dishesText(reason.dishes))
    is DisabledReason.PastUseBy -> reason.lastDate?.let { stringResource(R.string.add_meal_reason_past_use_by_date, shortDate(it)) }
        ?: stringResource(R.string.add_meal_reason_past_use_by)
    DisabledReason.NotEnough -> pluralStringResource(R.plurals.add_meal_reason_not_enough, portions, portions)
}

@Composable
private fun DraftBar(state: PlanWeekDraftUiState.Ready, actions: PlanWeekDraftActions) {
    Surface(tonalElevation = 3.dp) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(onClick = actions.onRegenerate, enabled = state.canRegenerate, modifier = Modifier.weight(1f)) {
                Icon(painterResource(R.drawable.ic_refresh), contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.plan_draft_regenerate), modifier = Modifier.padding(start = 8.dp))
            }
            Button(onClick = actions.onAccept, enabled = state.canAccept, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.plan_draft_accept))
            }
        }
    }
}

@PreviewLightDark
@Composable
private fun PlanWeekDraftScreenPreview() {
    val today = LocalDate.of(2026, 12, 8)
    fun day(offset: Long) = today.plusDays(offset)
    val chili = SessionUi(
        date = today,
        recipeId = 1,
        name = "Beef chili",
        bucket = Bucket.READY,
        missingCount = 0,
        portions = 6,
        leftovers = listOf(LeftoverUi(SlotRef(day(1), MealType.LUNCH), 2), LeftoverUi(SlotRef(day(1), MealType.DINNER), 2)),
        sparePortions = 0,
        clashes = emptyList(),
        locked = true,
        alternatives = emptyList(),
        sides = listOf(SideUi(5, "Cornbread"), SideUi(6, "Green salad")),
        leftoverPortions = 4,
    )
    val curry = chili.copy(
        date = day(2),
        recipeId = 2,
        name = "Chickpea curry",
        bucket = Bucket.ALMOST,
        missingCount = 1,
        portions = 4,
        leftovers = listOf(LeftoverUi(SlotRef(day(3), MealType.LUNCH), 2)),
        sparePortions = 1,
        clashes = listOf(VarietyClash(ClashKind.CUISINE, today)),
        locked = false,
        sides = emptyList(),
        leftoverPortions = 3,
    )
    val days = listOf(
        DraftDayUi(today, DraftSlotUi.OnPlan(KeptSlot.Cook(listOf("Toasted sandwich"))), DraftSlotUi.Cook(chili)),
        DraftDayUi(day(1), DraftSlotUi.Leftovers("Beef chili", today, 2), DraftSlotUi.Leftovers("Beef chili", today, 2)),
        DraftDayUi(day(2), DraftSlotUi.Gap, DraftSlotUi.Cook(curry)),
        DraftDayUi(day(3), DraftSlotUi.Leftovers("Chickpea curry", day(2), 2), DraftSlotUi.NoCandidate),
    )
    val summary = DraftSummaryUi(
        groceryItems = listOf("Coriander", "Coconut milk"),
        useSoon = listOf(
            UseSoonUi("Spinach", UseByLabel.of(day(1), today), used = true),
            UseSoonUi("Cream", UseByLabel.of(day(2), today), used = false),
        ),
    )
    SousTheme {
        PlanWeekDraftScreen(PlanWeekDraftUiState.Ready(today, days, summary, edited = true), PlanWeekDraftActions())
    }
}
