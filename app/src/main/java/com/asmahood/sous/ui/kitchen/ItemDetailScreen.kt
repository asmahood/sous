package com.asmahood.sous.ui.kitchen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.data.inventory.Refreeze
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.ui.components.Badge
import com.asmahood.sous.ui.components.UndoSnackbarEffect
import com.asmahood.sous.ui.recipes.GroceryAddSnackbarEffect
import com.asmahood.sous.ui.components.UndoableAction
import com.asmahood.sous.ui.cook.ReservedUseView
import com.asmahood.sous.ui.cook.reservedMealText
import com.asmahood.sous.ui.ingredient.locationLabel
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.theme.extendedColors
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

/**
 * One inventory item: its details and use-by, with Edit use-by, Mark opened and the stock changes
 * (edit amount, Used some, Used all, Full / Low / Out, Eat a portion / several, Thrown out) and Move,
 * each offered for undo. A change
 * that removes the item calls [onRemoved] with its undo, for the screen it returns to.
 */
@Composable
fun ItemDetailScreen(
    onBack: () -> Unit,
    onRemoved: (UndoableAction) -> Unit,
    onOpenRecipesUsing: (Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ItemDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            val text = when (message) {
                is ItemDetailMessage.Opened -> {
                    val inOtherYear = message.useBy.year != viewModel.today().year
                    val date = useByDateText(message.useBy, withYear = inOtherYear, locale = locale, withWeekday = true)
                    message.movedTo?.let {
                        resources.getString(R.string.item_detail_msg_opened_moved, date, resources.getString(it.labelRes).lowercase(locale))
                    } ?: resources.getString(R.string.item_detail_msg_opened, date)
                }
                ItemDetailMessage.ItemGone -> resources.getString(R.string.item_detail_msg_gone)
                ItemDetailMessage.SaveFailed -> resources.getString(R.string.item_detail_msg_save_failed)
                is ItemDetailMessage.UndoFailed -> resources.getString(message.problem.message)
                is ItemDetailMessage.Removed -> {
                    onRemoved(message.done.toUndoable(resources, locale, viewModel.today()))
                    return@collect
                }
            }
            launch { snackbarHostState.showSnackbar(text) }
        }
    }
    val undo = (state as? ItemDetailUiState.Loaded)?.undo
    val undoable = remember(undo, resources, locale) { undo?.toUndoable(resources, locale, viewModel.today()) }
    UndoSnackbarEffect(
        action = undoable,
        snackbarHostState = snackbarHostState,
        onUndo = viewModel::onUndo,
        onDismissed = viewModel::onUndoDismissed,
    )
    GroceryAddSnackbarEffect(
        offer = viewModel.groceryAdd.offer,
        snackbarHostState = snackbarHostState,
        onUndo = viewModel.groceryAdd::onUndo,
        onDismissed = viewModel.groceryAdd::onDismissed,
    )
    ItemDetailScreen(
        state = state,
        today = viewModel.today(),
        onBack = onBack,
        onSetUseBy = viewModel::onSetUseBy,
        onMarkOpened = viewModel::onMarkOpened,
        onOpenRecipesUsing = onOpenRecipesUsing,
        onAddToList = viewModel::onAddToList,
        modifier = modifier,
        snackbarHostState = snackbarHostState,
        adjust = AdjustCallbacks(
            onEditAmount = viewModel::onEditAmount,
            onUseSome = viewModel::onUseSome,
            onUseAll = viewModel::onUseAll,
            onSetLevel = viewModel::onSetLevel,
            onDialogAmountChange = viewModel::onDialogAmountChange,
            onDialogUnitChange = viewModel::onDialogUnitChange,
            onDialogConfirm = viewModel::onDialogConfirm,
            onDialogDismiss = viewModel::onDialogDismiss,
            onThrowOut = viewModel::onThrowOut,
            onThrowOutWholeChange = viewModel::onThrowOutWholeChange,
            onThrowOutAmountChange = viewModel::onThrowOutAmountChange,
            onThrowOutUnitChange = viewModel::onThrowOutUnitChange,
            onThrowOutReasonChange = viewModel::onThrowOutReasonChange,
            onThrowOutConfirm = viewModel::onThrowOutConfirm,
            onThrowOutDismiss = viewModel::onThrowOutDismiss,
            onEatPortion = viewModel::onEatPortion,
            onEatSeveral = viewModel::onEatSeveral,
            onEatDecrease = viewModel::onEatDecrease,
            onEatIncrease = viewModel::onEatIncrease,
            onEatConfirm = viewModel::onEatConfirm,
            onEatDismiss = viewModel::onEatDismiss,
            onMove = viewModel::onMove,
            onMoveLocationChange = viewModel::onMoveLocationChange,
            onMoveWholeChange = viewModel::onMoveWholeChange,
            onMoveAmountChange = viewModel::onMoveAmountChange,
            onMoveUnitChange = viewModel::onMoveUnitChange,
            onMoveUseByChange = viewModel::onMoveUseByChange,
            onMoveConfirm = viewModel::onMoveConfirm,
            onMoveDismiss = viewModel::onMoveDismiss,
            onMoveWarningContinue = viewModel::onMoveWarningContinue,
            onMoveWarningCancel = viewModel::onMoveWarningCancel,
        ),
    )
}

/** What the stock changes on the item screen call. */
internal class AdjustCallbacks(
    val onEditAmount: () -> Unit = {},
    val onUseSome: () -> Unit = {},
    val onUseAll: () -> Unit = {},
    val onSetLevel: (Level) -> Unit = {},
    val onDialogAmountChange: (String) -> Unit = {},
    val onDialogUnitChange: (String?) -> Unit = {},
    val onDialogConfirm: () -> Unit = {},
    val onDialogDismiss: () -> Unit = {},
    val onThrowOut: () -> Unit = {},
    val onThrowOutWholeChange: (Boolean) -> Unit = {},
    val onThrowOutAmountChange: (String) -> Unit = {},
    val onThrowOutUnitChange: (String?) -> Unit = {},
    val onThrowOutReasonChange: (DiscardReason) -> Unit = {},
    val onThrowOutConfirm: () -> Unit = {},
    val onThrowOutDismiss: () -> Unit = {},
    val onEatPortion: () -> Unit = {},
    val onEatSeveral: () -> Unit = {},
    val onEatDecrease: () -> Unit = {},
    val onEatIncrease: () -> Unit = {},
    val onEatConfirm: () -> Unit = {},
    val onEatDismiss: () -> Unit = {},
    val onMove: () -> Unit = {},
    val onMoveLocationChange: (Location) -> Unit = {},
    val onMoveWholeChange: (Boolean) -> Unit = {},
    val onMoveAmountChange: (String) -> Unit = {},
    val onMoveUnitChange: (String?) -> Unit = {},
    val onMoveUseByChange: (LocalDate) -> Unit = {},
    val onMoveConfirm: () -> Unit = {},
    val onMoveDismiss: () -> Unit = {},
    val onMoveWarningContinue: () -> Unit = {},
    val onMoveWarningCancel: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ItemDetailScreen(
    state: ItemDetailUiState,
    today: LocalDate,
    onBack: () -> Unit,
    onSetUseBy: (LocalDate) -> Unit,
    onMarkOpened: () -> Unit,
    onOpenRecipesUsing: (Long) -> Unit = {},
    /** Add to grocery list: the item's ingredient. */
    onAddToList: () -> Unit = {},
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    adjust: AdjustCallbacks = AdjustCallbacks(),
) {
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    val title = (state as? ItemDetailUiState.Loaded)?.item?.name.orEmpty()
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                },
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
            ItemDetailUiState.Loading -> Box(contentModifier, contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            ItemDetailUiState.Gone -> Box(contentModifier.padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.item_detail_gone),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
            }
            is ItemDetailUiState.Loaded -> {
                ItemDetailContent(
                    item = state.item,
                    busy = state.busy,
                    adjustOptions = state.adjust,
                    history = state.history,
                    today = today,
                    onSetUseBy = onSetUseBy,
                    onMarkOpened = onMarkOpened,
                    onOpenRecipesUsing = onOpenRecipesUsing,
                    onAddToList = onAddToList,
                    adjust = adjust,
                    modifier = contentModifier,
                )
                val dialog = state.dialog
                val exact = state.adjust as? AdjustOptions.Exact
                if (dialog != null && exact != null) {
                    AmountEntryDialog(dialog, exact, busy = state.busy, callbacks = adjust)
                }
                val throwOut = state.throwOut
                val options = state.adjust
                if (throwOut != null && options != null) {
                    ThrowOutEntryDialog(throwOut, options, busy = state.busy, callbacks = adjust)
                }
                val eat = state.eat
                if (eat != null) {
                    EatSeveralDialog(eat, name = state.item.name, busy = state.busy, callbacks = adjust)
                }
                val move = state.move
                if (move != null && options != null) {
                    if (move.freezerWarning) {
                        FreezerWarningDialog(state.item, today = today, busy = state.busy, callbacks = adjust)
                    } else {
                        MoveEntryDialog(move, state.item, options, today = today, busy = state.busy, callbacks = adjust)
                    }
                }
            }
        }
    }
}

@Composable
private fun ItemDetailContent(
    item: ItemDetailView,
    busy: Boolean,
    adjustOptions: AdjustOptions?,
    history: List<HistoryEntry>,
    today: LocalDate,
    onSetUseBy: (LocalDate) -> Unit,
    onMarkOpened: () -> Unit,
    onOpenRecipesUsing: (Long) -> Unit,
    onAddToList: () -> Unit,
    adjust: AdjustCallbacks,
    modifier: Modifier = Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    val mediumDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (item.isLeftover) {
            Badge(
                text = stringResource(R.string.kitchen_leftovers_badge),
                container = MaterialTheme.colorScheme.tertiaryContainer,
                content = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        if (item.isPrepared) MadeAheadBadge(Modifier.padding(horizontal = 16.dp))
        UseByCard(item, today, onSetUseBy, Modifier.padding(horizontal = 16.dp))

        Column {
            DetailRow(stringResource(R.string.item_detail_location), locationLabel(item.location))
            item.quantity?.let { quantity ->
                when {
                    quantity is Quantity.Amount && adjustOptions is AdjustOptions.Exact -> DetailRow(
                        label = stringResource(R.string.item_detail_amount),
                        value = quantity.text,
                        supporting = item.lowOnStockMin?.let { min -> @Composable { RunningLowLine(min) } },
                        trailing = {
                            IconButton(onClick = adjust.onEditAmount, enabled = !busy) {
                                Icon(painterResource(R.drawable.ic_edit), contentDescription = stringResource(R.string.item_detail_edit_amount))
                            }
                        },
                    )
                    quantity is Quantity.Amount -> DetailRow(
                        label = stringResource(R.string.item_detail_amount),
                        value = quantity.text,
                        supporting = item.lowOnStockMin?.let { min -> @Composable { RunningLowLine(min) } },
                    )
                    adjustOptions is AdjustOptions.AtLevel -> Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.item_detail_level),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        LevelChoice(selected = adjustOptions.level, onSelect = adjust.onSetLevel)
                    }
                    quantity is Quantity.AtLevel -> DetailRow(stringResource(R.string.item_detail_level), stringResource(quantity.level.label))
                }
            }
            item.portions?.let { DetailRow(stringResource(R.string.item_detail_portions), it) }
            DetailRow(stringResource(R.string.item_detail_added), item.addedOn.format(mediumDate))
            item.openedOn?.let { DetailRow(stringResource(R.string.item_detail_opened), it.format(mediumDate)) }
            item.frozenOn?.let { DetailRow(stringResource(R.string.item_detail_frozen), it.format(mediumDate)) }
            item.thawedOn?.let { DetailRow(stringResource(R.string.item_detail_thawed), it.format(mediumDate)) }
            if (item.reserved.isNotEmpty()) ReservedRow(item.reserved)
        }

        // Item actions, one block: Used some / Used all (or Eat a portion / Eat several), then Thrown out / Move, then Mark opened,
        // then Recipes using this, which only navigates and so stays enabled while a change saves.
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (adjustOptions is AdjustOptions.Exact) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = adjust.onUseSome, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.item_detail_used_some))
                    }
                    FilledTonalButton(onClick = adjust.onUseAll, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.item_detail_used_all))
                    }
                }
            }
            if (adjustOptions is AdjustOptions.Leftover) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = adjust.onEatPortion, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.item_detail_eat_portion))
                    }
                    if (adjustOptions.canEatSeveral) {
                        FilledTonalButton(onClick = adjust.onEatSeveral, enabled = !busy, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.item_detail_eat_several))
                        }
                    }
                }
            }
            if (adjustOptions?.canThrowOut == true) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = adjust.onThrowOut, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.item_detail_thrown_out))
                    }
                    if (adjustOptions.canMove) {
                        FilledTonalButton(onClick = adjust.onMove, enabled = !busy, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.item_detail_move))
                        }
                    }
                }
            }
            item.openAction?.let { action -> OpenButton(action, busy, onMarkOpened) }
            item.ingredientId?.let { ingredientId ->
                OutlinedButton(onClick = onAddToList, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.item_detail_add_to_list))
                }
                OutlinedButton(onClick = { onOpenRecipesUsing(ingredientId) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.item_detail_recipes_using))
                }
            }
        }

        if (history.isNotEmpty()) HistorySection(history, mediumDate)
    }
}

/** The item's history, newest first: the [HISTORY_SHOWN] newest until Show all. */
@Composable
private fun HistorySection(history: List<HistoryEntry>, dateFormat: DateTimeFormatter) {
    val resources = LocalContext.current.resources
    val locale = LocalConfiguration.current.locales[0]
    var showAll by rememberSaveable { mutableStateOf(false) }
    val shown = if (showAll) history else history.take(HISTORY_SHOWN)
    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(
            text = stringResource(R.string.item_history_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
        )
        shown.forEachIndexed { index, entry ->
            if (entry.inherited && shown.getOrNull(index - 1)?.inherited != true) {
                Text(
                    text = stringResource(R.string.item_history_before_split),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = entry.kind.text(resources, locale),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (entry.inherited) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = entry.date.format(dateFormat),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (history.size > HISTORY_SHOWN) {
            TextButton(onClick = { showAll = !showAll }, modifier = Modifier.padding(horizontal = 4.dp)) {
                Text(
                    if (showAll) {
                        stringResource(R.string.item_history_show_less)
                    } else {
                        stringResource(R.string.item_history_show_all, history.size)
                    },
                )
            }
        }
    }
}

/** How many history lines show before Show all. */
internal const val HISTORY_SHOWN = 10

/** Mark opened, or Open one with a line saying the rest stay unopened. */
@Composable
private fun OpenButton(action: OpenAction, busy: Boolean, onMarkOpened: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FilledTonalButton(onClick = onMarkOpened, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(
                stringResource(
                    if (action == OpenAction.OPEN_ONE) R.string.item_detail_open_one else R.string.item_detail_mark_opened,
                ),
            )
        }
        if (action == OpenAction.OPEN_ONE) {
            Text(
                text = stringResource(R.string.item_detail_open_one_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Edit amount or Used some: an amount in any unit the batch converts from. */
@Composable
private fun AmountEntryDialog(dialog: AmountDialog, options: AdjustOptions.Exact, busy: Boolean, callbacks: AdjustCallbacks) {
    val editing = dialog.kind == AmountDialogKind.EDIT_AMOUNT
    AlertDialog(
        onDismissRequest = callbacks.onDialogDismiss,
        title = { Text(stringResource(if (editing) R.string.item_detail_edit_amount else R.string.item_detail_used_some)) },
        text = {
            AmountUnitFields(
                amount = dialog.amount,
                unit = dialog.unit,
                units = options.units,
                baseUnitName = options.baseUnitName,
                onAmountChange = callbacks.onDialogAmountChange,
                onUnitChange = callbacks.onDialogUnitChange,
                conversionFailed = dialog.conversionFailed,
                unconvertibleUnit = dialog.unconvertibleUnit,
                amountLabel = stringResource(if (editing) R.string.item_detail_amount else R.string.item_detail_used_some_amount),
            )
        },
        confirmButton = {
            TextButton(onClick = callbacks.onDialogConfirm, enabled = dialog.canConfirm && !busy) {
                Text(stringResource(if (editing) R.string.action_save else R.string.item_detail_use))
            }
        },
        dismissButton = {
            TextButton(onClick = callbacks.onDialogDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/**
 * Throw out: all or some of an exact batch (any unit it converts from) or a leftover (portions), or a
 * level item whole; and why.
 */
@Composable
private fun ThrowOutEntryDialog(dialog: ThrowOutDialog, options: AdjustOptions, busy: Boolean, callbacks: AdjustCallbacks) {
    AlertDialog(
        onDismissRequest = callbacks.onThrowOutDismiss,
        title = { Text(stringResource(R.string.item_detail_throw_out)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (options is AdjustOptions.AtLevel) {
                    Text(
                        stringResource(
                            if (options.prepared) R.string.item_detail_throw_out_prepared_hint else R.string.item_detail_throw_out_level_hint,
                        ),
                    )
                } else {
                    WholeChoice(whole = dialog.whole, onSelect = callbacks.onThrowOutWholeChange)
                    if (!dialog.whole) {
                        when (options) {
                            is AdjustOptions.Exact -> AmountUnitFields(
                                amount = dialog.amount,
                                unit = dialog.unit,
                                units = options.units,
                                baseUnitName = options.baseUnitName,
                                onAmountChange = callbacks.onThrowOutAmountChange,
                                onUnitChange = callbacks.onThrowOutUnitChange,
                                conversionFailed = dialog.conversionFailed,
                                unconvertibleUnit = dialog.unconvertibleUnit,
                                amountLabel = stringResource(R.string.item_detail_throw_out_amount),
                            )
                            else -> OutlinedTextField(
                                value = dialog.amount,
                                onValueChange = callbacks.onThrowOutAmountChange,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.item_detail_throw_out_portions)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                            )
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.item_detail_throw_out_reason),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DiscardReason.entries.forEach { reason ->
                        FilterChip(
                            selected = dialog.reason == reason,
                            onClick = { callbacks.onThrowOutReasonChange(reason) },
                            label = { Text(stringResource(reason.label)) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = callbacks.onThrowOutConfirm, enabled = dialog.canConfirm && !busy) {
                Text(stringResource(R.string.item_detail_throw_out))
            }
        },
        dismissButton = {
            TextButton(onClick = callbacks.onThrowOutDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** Eat several: a stepper in half portions, up to all that's left. */
@Composable
private fun EatSeveralDialog(dialog: EatDialog, name: String, busy: Boolean, callbacks: AdjustCallbacks) {
    AlertDialog(
        onDismissRequest = callbacks.onEatDismiss,
        title = { Text(stringResource(R.string.item_detail_eat_title, name)) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = callbacks.onEatDecrease, enabled = dialog.canDecrease && !busy) {
                        Icon(painterResource(R.drawable.ic_remove), contentDescription = stringResource(R.string.item_detail_eat_fewer))
                    }
                    val spoken = pluralStringResource(
                        R.plurals.item_detail_portions_amount,
                        if (dialog.portions <= 1.0) 1 else 2,
                        UnitFormatter.format(dialog.portions, null),
                    )
                    Text(
                        text = UnitFormatter.format(dialog.portions, null),
                        style = MaterialTheme.typography.headlineMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(min = 64.dp).semantics {
                            contentDescription = spoken
                            liveRegion = LiveRegionMode.Polite
                        },
                    )
                    IconButton(onClick = callbacks.onEatIncrease, enabled = dialog.canIncrease && !busy) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.item_detail_eat_more))
                    }
                }
                Text(
                    text = pluralStringResource(
                        R.plurals.item_detail_eat_left,
                        if (dialog.left <= 1.0) 1 else 2,
                        UnitFormatter.format(dialog.left, null),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = callbacks.onEatConfirm, enabled = dialog.canConfirm && !busy) {
                Text(stringResource(R.string.item_detail_eat_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = callbacks.onEatDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/**
 * Move: where to (not where it is), all or some of an exact batch (any unit it converts from) or a
 * leftover (portions), a level item whole; and a use-by when the new location has no shelf life.
 */
@Composable
private fun MoveEntryDialog(
    dialog: MoveDialog,
    item: ItemDetailView,
    options: AdjustOptions,
    today: LocalDate,
    busy: Boolean,
    callbacks: AdjustCallbacks,
) {
    AlertDialog(
        onDismissRequest = callbacks.onMoveDismiss,
        title = { Text(stringResource(R.string.item_detail_move)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.item_detail_move_to),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item.moveTargets.forEach { location ->
                        FilterChip(
                            selected = dialog.to == location,
                            onClick = { callbacks.onMoveLocationChange(location) },
                            label = { Text(locationLabel(location)) },
                        )
                    }
                }
                if (dialog.to == Location.FREEZER && item.refreeze == Refreeze.THAWED_EARLIER) {
                    Text(
                        text = stringResource(R.string.thawed_earlier),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (options is AdjustOptions.AtLevel) {
                    Text(stringResource(R.string.item_detail_move_level_hint))
                } else {
                    WholeChoice(whole = dialog.whole, onSelect = callbacks.onMoveWholeChange)
                    if (!dialog.whole) {
                        when (options) {
                            is AdjustOptions.Exact -> AmountUnitFields(
                                amount = dialog.amount,
                                unit = dialog.unit,
                                units = options.units,
                                baseUnitName = options.baseUnitName,
                                onAmountChange = callbacks.onMoveAmountChange,
                                onUnitChange = callbacks.onMoveUnitChange,
                                conversionFailed = dialog.conversionFailed,
                                unconvertibleUnit = dialog.unconvertibleUnit,
                                amountLabel = stringResource(R.string.item_detail_move_amount),
                            )
                            else -> OutlinedTextField(
                                value = dialog.amount,
                                onValueChange = callbacks.onMoveAmountChange,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.item_detail_move_portions)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                            )
                        }
                    }
                }
                val to = dialog.to
                if (dialog.needsUseBy && to != null) {
                    Text(
                        text = stringResource(R.string.add_item_needs_use_by, item.name, locationLabel(to).lowercase()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    UseByField(useBy = dialog.useBy, today = today, onPick = callbacks.onMoveUseByChange)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = callbacks.onMoveConfirm, enabled = dialog.canConfirm && !busy) {
                Text(stringResource(R.string.item_detail_move))
            }
        },
        dismissButton = {
            TextButton(onClick = callbacks.onMoveDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** Moving an item past its use-by into the freezer: freezing won't make it safe. */
@Composable
private fun FreezerWarningDialog(item: ItemDetailView, today: LocalDate, busy: Boolean, callbacks: AdjustCallbacks) {
    val locale = LocalConfiguration.current.locales[0]
    val useBy = item.useBy
    AlertDialog(
        onDismissRequest = callbacks.onMoveWarningCancel,
        icon = { Icon(painterResource(R.drawable.ic_error), contentDescription = null) },
        title = { Text(stringResource(R.string.item_detail_freezer_warning_title)) },
        text = {
            if (useBy != null) {
                Text(
                    stringResource(
                        R.string.item_detail_freezer_warning_body,
                        item.name,
                        useByDateText(useBy, withYear = useBy.year != today.year, locale = locale),
                    ),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = callbacks.onMoveWarningContinue, enabled = !busy) {
                Text(stringResource(R.string.item_detail_freezer_warning_continue))
            }
        },
        dismissButton = {
            TextButton(onClick = callbacks.onMoveWarningCancel) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** All / Some. */
@Composable
private fun WholeChoice(whole: Boolean, onSelect: (Boolean) -> Unit) {
    val choices = listOf(true to R.string.item_detail_throw_out_all, false to R.string.item_detail_throw_out_some)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        choices.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = whole == value,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index, choices.size),
            ) { Text(stringResource(label)) }
        }
    }
}

/** The use-by, relative to today and in full, with whether the user set it and an edit button. */
@Composable
private fun UseByCard(item: ItemDetailView, today: LocalDate, onSetUseBy: (LocalDate) -> Unit, modifier: Modifier = Modifier) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.item_detail_use_by),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                when {
                    item.useByDisplay != null -> UseByLine(item.useByDisplay, style = MaterialTheme.typography.titleMedium)
                    item.useBy == null -> Text(stringResource(R.string.item_detail_no_use_by), style = MaterialTheme.typography.titleMedium)
                }
                item.useBy?.let {
                    Text(
                        text = it.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (item.useByUserSet && item.useBy != null) {
                    Badge(
                        text = stringResource(R.string.item_detail_set_by_you),
                        container = MaterialTheme.colorScheme.secondaryContainer,
                        content = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
            IconButton(onClick = { picking = true }) {
                Icon(
                    painter = painterResource(R.drawable.ic_edit),
                    contentDescription = stringResource(
                        if (item.useBy == null) R.string.item_detail_set_use_by else R.string.item_detail_edit_use_by,
                    ),
                )
            }
        }
    }
    if (picking) {
        UseByDatePickerDialog(
            initial = item.useBy ?: today,
            today = today,
            // Bulk-added items are dated as if bought today; older ones are corrected here.
            allowPast = true,
            onPick = {
                onSetUseBy(it)
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

@Composable
private fun DetailRow(
    label: String,
    value: String,
    supporting: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    ListItem(
        overlineContent = { Text(label) },
        headlineContent = { Text(value) },
        supportingContent = supporting,
        trailingContent = trailing,
    )
}

/** What planned meals hold of the item (#40 AC1), one line per meal in cooking order: "300 g · Thursday’s Tray bake". */
@Composable
private fun ReservedRow(reserved: List<ReservedUseView>) {
    ListItem(
        overlineContent = { Text(stringResource(R.string.item_reserved_title)) },
        headlineContent = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                reserved.forEach { use ->
                    Text(stringResource(R.string.item_reserved_meal, use.amount, reservedMealText(use.meal)))
                }
            }
        },
        leadingContent = {
            Icon(painterResource(R.drawable.ic_calendar_month), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        },
    )
}

/** Under the amount of a keep-stocked ingredient below its minimum: "Running low · keep at least 500 g". */
@Composable
private fun RunningLowLine(min: String) {
    Text(stringResource(R.string.item_detail_running_low, min), color = MaterialTheme.extendedColors.warning.color)
}

private val previewToday = LocalDate.of(2026, 12, 7)

private fun previewItem(daysLeft: Long = 2) = ItemDetailView(
    itemId = 1,
    name = "Canned tomatoes",
    isLeftover = false,
    location = Location.PANTRY,
    quantity = Quantity.Amount("3 can"),
    portions = null,
    addedOn = previewToday.minusDays(4),
    openedOn = null,
    useBy = previewToday.plusDays(daysLeft),
    useByDisplay = UseByDisplay(
        UseByStatus.of(previewToday.plusDays(daysLeft), previewToday, 2),
        UseByLabel.of(previewToday.plusDays(daysLeft), previewToday)!!,
    ),
    useByUserSet = false,
    openAction = OpenAction.OPEN_ONE,
)

private val previewExact = AdjustOptions.Exact(3.0, listOf("can"), "can")

private fun previewPrepared() = previewItem(daysLeft = 2).copy(
    name = "Garlic herb marinade",
    isPrepared = true,
    location = Location.FRIDGE,
    quantity = Quantity.AtLevel(Level.FULL),
    openAction = null,
)

@PreviewLightDark
@Composable
private fun ItemDetailPreparedPreview() {
    SousTheme {
        ItemDetailScreen(
            ItemDetailUiState.Loaded(previewPrepared(), adjust = AdjustOptions.AtLevel(Level.FULL, prepared = true)),
            previewToday,
            {},
            {},
            {},
        )
    }
}

private fun previewLeftover() = previewItem(daysLeft = 1).copy(
    name = "Chili",
    isLeftover = true,
    location = Location.FRIDGE,
    quantity = null,
    portions = "3",
    openAction = null,
)

@PreviewLightDark
@Composable
private fun ItemDetailLeftoverPreview() {
    SousTheme {
        ItemDetailScreen(
            ItemDetailUiState.Loaded(previewLeftover(), adjust = AdjustOptions.Leftover(3.0)),
            previewToday,
            {},
            {},
            {},
        )
    }
}

@PreviewLightDark
@Composable
private fun ItemDetailEatSeveralPreview() {
    SousTheme {
        ItemDetailScreen(
            ItemDetailUiState.Loaded(previewLeftover(), adjust = AdjustOptions.Leftover(3.0), eat = EatDialog(1.5, 3.0)),
            previewToday,
            {},
            {},
            {},
        )
    }
}

@PreviewLightDark
@Composable
private fun ItemDetailUsedSomePreview() {
    SousTheme {
        ItemDetailScreen(
            ItemDetailUiState.Loaded(
                previewItem().copy(name = "Milk", quantity = Quantity.Amount("500 ml"), openAction = null, lowOnStockMin = "1 l"),
                adjust = AdjustOptions.Exact(500.0, listOf("ml", "l", "cup"), "ml"),
                dialog = AmountDialog(AmountDialogKind.USE_SOME, "200", "ml"),
            ),
            previewToday,
            {},
            {},
            {},
        )
    }
}

@PreviewLightDark
@Composable
private fun ItemDetailThrowOutPreview() {
    SousTheme {
        ItemDetailScreen(
            ItemDetailUiState.Loaded(
                previewItem(daysLeft = -1).copy(name = "Chicken thighs", quantity = Quantity.Amount("500 g"), openAction = null),
                adjust = AdjustOptions.Exact(500.0, listOf("g", "kg"), "g"),
                throwOut = ThrowOutDialog(whole = false, amount = "200", unit = "g", reason = DiscardReason.EXPIRED),
            ),
            previewToday,
            {},
            {},
            {},
        )
    }
}

@PreviewLightDark
@Composable
private fun ItemDetailMovePreview() {
    SousTheme {
        ItemDetailScreen(
            ItemDetailUiState.Loaded(
                previewItem(daysLeft = 1).copy(name = "Chicken thighs", location = Location.FRIDGE, quantity = Quantity.Amount("500 g"), openAction = null),
                adjust = AdjustOptions.Exact(500.0, listOf("g", "kg"), "g"),
                move = MoveDialog(to = Location.FREEZER, whole = false, amount = "250", unit = "g"),
            ),
            previewToday,
            {},
            {},
            {},
        )
    }
}

@PreviewLightDark
@Composable
private fun ItemDetailMoveNeedsUseByPreview() {
    SousTheme {
        ItemDetailScreen(
            ItemDetailUiState.Loaded(
                previewItem(daysLeft = 1).copy(name = "Chicken thighs", location = Location.FRIDGE, quantity = Quantity.Amount("500 g"), openAction = null),
                adjust = AdjustOptions.Exact(500.0, listOf("g", "kg"), "g"),
                move = MoveDialog(to = Location.PANTRY, needsUseBy = true),
            ),
            previewToday,
            {},
            {},
            {},
        )
    }
}

@PreviewLightDark
@Composable
private fun ItemDetailFreezerWarningPreview() {
    SousTheme {
        ItemDetailScreen(
            ItemDetailUiState.Loaded(
                previewItem(daysLeft = -2).copy(name = "Chicken thighs", location = Location.FRIDGE, quantity = Quantity.Amount("500 g"), openAction = null),
                adjust = AdjustOptions.Exact(500.0, listOf("g", "kg"), "g"),
                move = MoveDialog(to = Location.FREEZER, freezerWarning = true),
            ),
            previewToday,
            {},
            {},
            {},
        )
    }
}

@PreviewLightDark
@Composable
private fun ItemDetailPreview() {
    SousTheme {
        ItemDetailScreen(
            ItemDetailUiState.Loaded(previewItem(daysLeft = 700), adjust = previewExact),
            previewToday,
            {},
            {},
            {},
        )
    }
}

@PreviewLightDark
@Composable
private fun ItemDetailOpenedPreview() {
    SousTheme {
        ItemDetailScreen(
            ItemDetailUiState.Loaded(
                previewItem(daysLeft = 1).copy(
                    name = "Olive oil",
                    location = Location.FRIDGE,
                    quantity = Quantity.AtLevel(Level.LOW),
                    openedOn = previewToday,
                    useByUserSet = true,
                    openAction = null,
                ),
                adjust = AdjustOptions.AtLevel(Level.LOW),
            ),
            previewToday,
            {},
            {},
            {},
        )
    }
}
