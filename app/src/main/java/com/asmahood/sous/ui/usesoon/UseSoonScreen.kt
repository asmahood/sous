package com.asmahood.sous.ui.usesoon

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.ui.components.Badge
import com.asmahood.sous.ui.components.UndoSnackbarEffect
import com.asmahood.sous.ui.components.UndoableAction
import com.asmahood.sous.ui.ingredient.locationLabel
import com.asmahood.sous.ui.kitchen.MadeAheadBadge
import com.asmahood.sous.ui.kitchen.Quantity
import com.asmahood.sous.ui.kitchen.UseByDatePickerDialog
import com.asmahood.sous.ui.kitchen.UseByDisplay
import com.asmahood.sous.ui.kitchen.UseByLine
import com.asmahood.sous.ui.kitchen.label
import com.asmahood.sous.ui.kitchen.thawedNote
import com.asmahood.sous.ui.kitchen.toUndoable
import com.asmahood.sous.ui.kitchen.useByDateText
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import kotlinx.coroutines.launch

/**
 * The Use soon screen: what to use in the next few days and what is past its use-by, each with
 * quick actions whose changes are offered for undo. [onOpenItem] opens an item's detail;
 * [onOpenRecipes] shows the recipes using an item's ingredient, given its id (not offered for leftovers).
 */
@Composable
fun UseSoonScreen(
    onBack: () -> Unit,
    onOpenItem: (Long) -> Unit,
    onOpenRecipes: (Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: UseSoonViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            val text = when (message) {
                is UseSoonMessage.Done -> {
                    val today = (viewModel.uiState.value as? UseSoonUiState.Loaded)?.today ?: LocalDate.now()
                    val undoable = when (val done = message.done) {
                        is UseSoonDone.Adjusted -> done.done.toUndoable(resources, locale, today)
                        is UseSoonDone.StillGood -> UndoableAction(
                            resources.getString(
                                R.string.use_soon_msg_still_good,
                                done.name,
                                useByDateText(done.useBy, withYear = done.useBy.year != today.year, locale = locale),
                            ),
                            done.actionId,
                        )
                    }
                    viewModel.onUndoable(undoable)
                    return@collect
                }
                UseSoonMessage.ItemGone -> resources.getString(R.string.item_detail_msg_gone)
                UseSoonMessage.SaveFailed -> resources.getString(R.string.item_detail_msg_save_failed)
                is UseSoonMessage.UndoFailed -> resources.getString(message.problem.message)
            }
            launch { snackbarHostState.showSnackbar(text) }
        }
    }
    UndoSnackbarEffect(
        action = viewModel.undoAction,
        snackbarHostState = snackbarHostState,
        onUndo = viewModel::onUndo,
        onDismissed = viewModel::onUndoDismissed,
    )
    UseSoonScreen(
        state = state,
        onBack = onBack,
        modifier = modifier,
        snackbarHostState = snackbarHostState,
        actions = UseSoonActions(
            onOpenItem = onOpenItem,
            onRecipes = onOpenRecipes,
            onFreeze = viewModel::onFreeze,
            onUsed = viewModel::onUsed,
            onEat = viewModel::onEat,
            onThrowOut = viewModel::onThrowOut,
            onStillGood = viewModel::onStillGood,
            onThrowOutReasonChange = viewModel::onThrowOutReasonChange,
            onThrowOutConfirm = viewModel::onThrowOutConfirm,
            onThrowOutDismiss = viewModel::onThrowOutDismiss,
            onFreezerWarningContinue = viewModel::onFreezerWarningContinue,
            onFreezerWarningCancel = viewModel::onFreezerWarningCancel,
            onUseByPicked = viewModel::onUseByPicked,
            onUseByDismiss = viewModel::onUseByDismiss,
        ),
    )
}

/** What the screen's rows and dialogs call. */
internal class UseSoonActions(
    val onOpenItem: (Long) -> Unit = {},
    /** Called with the row's ingredient id. */
    val onRecipes: (Long) -> Unit = {},
    val onFreeze: (Long) -> Unit = {},
    val onUsed: (Long) -> Unit = {},
    /** Eats a portion of the leftover with this id. */
    val onEat: (Long) -> Unit = {},
    val onThrowOut: (Long) -> Unit = {},
    val onStillGood: (Long) -> Unit = {},
    val onThrowOutReasonChange: (DiscardReason) -> Unit = {},
    val onThrowOutConfirm: () -> Unit = {},
    val onThrowOutDismiss: () -> Unit = {},
    val onFreezerWarningContinue: () -> Unit = {},
    val onFreezerWarningCancel: () -> Unit = {},
    val onUseByPicked: (LocalDate) -> Unit = {},
    val onUseByDismiss: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UseSoonScreen(
    state: UseSoonUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    actions: UseSoonActions = UseSoonActions(),
) {
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.use_soon_title), modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding)
        when (state) {
            UseSoonUiState.Loading -> Box(contentModifier, contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            is UseSoonUiState.Loaded -> {
                if (state.isEmpty) {
                    EmptyUseSoon(contentModifier)
                } else {
                    LazyColumn(
                        modifier = contentModifier,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (state.nextFewDays.isNotEmpty()) {
                            sectionHeader("header-next", R.string.use_soon_next_few_days, prompt = null)
                            rows(state.nextFewDays, past = false, busy = state.busy, actions = actions)
                        }
                        if (state.pastUseBy.isNotEmpty()) {
                            sectionHeader("header-past", R.string.use_soon_past_use_by, prompt = R.string.use_soon_past_use_by_prompt)
                            rows(state.pastUseBy, past = true, busy = state.busy, actions = actions)
                        }
                    }
                }
                state.throwOut?.let { ThrowOutDialog(it, busy = state.busy, actions = actions) }
                state.freezerWarning?.let { FreezerWarningDialog(it, today = state.today, busy = state.busy, actions = actions) }
                state.useByPicker?.let { request ->
                    UseByDatePickerDialog(
                        initial = request.initial,
                        today = state.today,
                        allowPast = false,
                        onPick = actions.onUseByPicked,
                        onDismiss = actions.onUseByDismiss,
                    )
                }
            }
        }
    }
}

private fun LazyListScope.sectionHeader(key: String, title: Int, prompt: Int?) {
    item(key = key) {
        Column(modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)) {
            Text(
                text = stringResource(title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { heading() },
            )
            prompt?.let {
                Text(
                    text = stringResource(it),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun LazyListScope.rows(rows: List<UseSoonRow>, past: Boolean, busy: Boolean, actions: UseSoonActions) {
    items(rows, key = { "item-${it.itemId}" }) { row -> UseSoonCard(row, past = past, busy = busy, actions = actions) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UseSoonCard(row: UseSoonRow, past: Boolean, busy: Boolean, actions: UseSoonActions) {
    OutlinedCard(onClick = { actions.onOpenItem(row.itemId) }, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = row.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (row.isLeftover) {
                    Badge(
                        text = stringResource(R.string.kitchen_leftovers_badge),
                        container = MaterialTheme.colorScheme.tertiaryContainer,
                        content = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
                if (row.isPrepared) MadeAheadBadge()
            }
            Text(
                text = listOfNotNull(locationLabel(row.location), amountText(row), thawedNote(row.refreeze)).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            UseByLine(row.useBy)
            // Wraps onto a second line when the labels don't fit (large text).
            FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (past) {
                    ActionButton(R.string.use_soon_action_still_good, busy) { actions.onStillGood(row.itemId) }
                } else {
                    row.ingredientId?.let { ingredientId ->
                        ActionButton(R.string.use_soon_action_recipes, busy) { actions.onRecipes(ingredientId) }
                    }
                    if (row.canFreeze) ActionButton(R.string.use_soon_action_freeze, busy) { actions.onFreeze(row.itemId) }
                }
                ActionButton(R.string.use_soon_action_thrown_out, busy) { actions.onThrowOut(row.itemId) }
                // A leftover is eaten a portion at a time rather than used up.
                if (row.isLeftover) {
                    ActionButton(R.string.use_soon_action_eat, busy) { actions.onEat(row.itemId) }
                } else {
                    ActionButton(R.string.use_soon_action_used, busy) { actions.onUsed(row.itemId) }
                }
            }
        }
    }
}

@Composable
private fun ActionButton(label: Int, busy: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = !busy, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
        Text(stringResource(label))
    }
}

@Composable
private fun amountText(row: UseSoonRow): String {
    val portions = row.portions
    return when {
        portions != null -> stringResource(if (row.singlePortion) R.string.kitchen_portion_one else R.string.kitchen_portions, portions)
        else -> when (val q = row.quantity) {
            is Quantity.Amount -> q.text
            is Quantity.AtLevel -> stringResource(q.level.label)
            null -> ""
        }
    }
}

/** Throw out all of it, for a reason. */
@Composable
private fun ThrowOutDialog(request: ThrowOutRequest, busy: Boolean, actions: UseSoonActions) {
    val row = request.row
    AlertDialog(
        onDismissRequest = actions.onThrowOutDismiss,
        title = { Text(stringResource(R.string.use_soon_throw_out_title, row.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(
                        when {
                            row.isPrepared -> R.string.item_detail_throw_out_prepared_hint
                            row.isLevel -> R.string.item_detail_throw_out_level_hint
                            row.isLeftover -> R.string.use_soon_throw_out_all_portions
                            else -> R.string.use_soon_throw_out_all
                        },
                    ),
                )
                Text(
                    text = stringResource(R.string.item_detail_throw_out_reason),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DiscardReason.entries.forEach { reason ->
                        FilterChip(
                            selected = request.reason == reason,
                            onClick = { actions.onThrowOutReasonChange(reason) },
                            label = { Text(stringResource(reason.label)) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = actions.onThrowOutConfirm, enabled = request.reason != null && !busy) {
                Text(stringResource(R.string.item_detail_throw_out))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onThrowOutDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** Freezing an item past its use-by won't make it safe. */
@Composable
private fun FreezerWarningDialog(row: UseSoonRow, today: LocalDate, busy: Boolean, actions: UseSoonActions) {
    val locale = LocalConfiguration.current.locales[0]
    AlertDialog(
        onDismissRequest = actions.onFreezerWarningCancel,
        icon = { Icon(painterResource(R.drawable.ic_error), contentDescription = null) },
        title = { Text(stringResource(R.string.item_detail_freezer_warning_title)) },
        text = {
            Text(
                stringResource(
                    R.string.item_detail_freezer_warning_body,
                    row.name,
                    useByDateText(row.useByDate, withYear = row.useByDate.year != today.year, locale = locale),
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = actions.onFreezerWarningContinue, enabled = !busy) {
                Text(stringResource(R.string.item_detail_freezer_warning_continue))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onFreezerWarningCancel) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun EmptyUseSoon(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_schedule),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Text(
            text = stringResource(R.string.use_soon_empty_title),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.use_soon_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private val previewToday: LocalDate = LocalDate.of(2026, 12, 8)

private fun previewRow(
    id: Long,
    name: String,
    days: Long,
    location: Location = Location.FRIDGE,
    quantity: Quantity? = Quantity.Amount("500 g"),
    portions: String? = null,
    prepared: Boolean = false,
): UseSoonRow {
    val useBy = previewToday.plusDays(days)
    return UseSoonRow(
        itemId = id,
        name = name,
        isLeftover = portions != null,
        isLevel = quantity is Quantity.AtLevel && !prepared,
        isPrepared = prepared,
        location = location,
        quantity = quantity,
        portions = portions,
        useByDate = useBy,
        useBy = UseByDisplay(if (days < 0) UseByStatus.EXPIRED else UseByStatus.USE_SOON, checkNotNull(UseByLabel.of(useBy, previewToday))),
    )
}

private val previewState = UseSoonUiState.Loaded(
    nextFewDays = listOf(
        previewRow(1, "Chicken thighs", 0),
        previewRow(2, "Chili", 1, portions = "2", quantity = null),
        previewRow(3, "Cream", 2, quantity = Quantity.AtLevel(Level.LOW)),
        previewRow(5, "Garlic herb marinade", 2, quantity = Quantity.AtLevel(Level.FULL), prepared = true),
    ),
    pastUseBy = listOf(previewRow(4, "Spinach", -2, quantity = Quantity.Amount("200 g"))),
    today = previewToday,
)

@PreviewLightDark
@Composable
private fun UseSoonPreview() {
    SousTheme { UseSoonScreen(state = previewState, onBack = {}) }
}

@PreviewLightDark
@Composable
private fun UseSoonThrowOutPreview() {
    SousTheme {
        UseSoonScreen(
            state = previewState.copy(throwOut = ThrowOutRequest(previewState.pastUseBy.single(), DiscardReason.EXPIRED)),
            onBack = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun UseSoonEmptyPreview() {
    SousTheme { UseSoonScreen(state = UseSoonUiState.Loaded(emptyList(), emptyList(), previewToday), onBack = {}) }
}
