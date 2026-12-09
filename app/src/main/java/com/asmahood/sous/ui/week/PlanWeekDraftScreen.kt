package com.asmahood.sous.ui.week

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.plan.ClashKind
import com.asmahood.sous.engine.plan.VarietyClash
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.ui.kitchen.useByText
import com.asmahood.sous.ui.plan.WeekAccepted
import com.asmahood.sous.ui.plan.dayLabel
import com.asmahood.sous.ui.plan.listText
import com.asmahood.sous.ui.plan.shortDate
import com.asmahood.sous.ui.plan.slotRefLabel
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
)

/** A snackbar the draft screen shows. */
internal enum class DraftMessage { SESSION_CHANGED, FAILED, ACCEPT_FAILED }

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
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val currentOnAccepted by rememberUpdatedState(onAccepted)
    var message by remember { mutableStateOf<DraftMessage?>(null) }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is PlanWeekDraftEvent.Accepted -> currentOnAccepted(event.accepted)
                PlanWeekDraftEvent.SessionChanged -> message = DraftMessage.SESSION_CHANGED
                PlanWeekDraftEvent.Failed -> message = DraftMessage.FAILED
                PlanWeekDraftEvent.AcceptFailed -> message = DraftMessage.ACCEPT_FAILED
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
        val text = stringResource(
            when (message) {
                DraftMessage.SESSION_CHANGED -> R.string.plan_draft_session_changed
                DraftMessage.FAILED -> R.string.plan_draft_failed
                DraftMessage.ACCEPT_FAILED -> R.string.plan_draft_accept_failed
            },
        )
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
            )
        }
    }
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
 * A draft cook session: its main and how it stands, portions, leftovers and variety clashes, then
 * its actions. Sides and leftover changes (#37 AC6) go between the details and the actions.
 */
@Composable
private fun SessionCard(
    session: SessionUi,
    today: LocalDate,
    enabled: Boolean,
    onSwap: () -> Unit,
    onSetLocked: (Boolean) -> Unit,
    onRemove: () -> Unit,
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
