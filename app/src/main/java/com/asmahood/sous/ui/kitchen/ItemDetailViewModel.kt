package com.asmahood.sous.ui.kitchen

import com.asmahood.sous.data.inventory.Refreeze
import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.grocery.GroceryAdds
import com.asmahood.sous.data.inventory.AdjustResult
import com.asmahood.sous.data.inventory.InventoryItemDetail
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.inventory.ItemHistoryEvent
import com.asmahood.sous.data.inventory.MarkOpenedResult
import com.asmahood.sous.data.inventory.MoveResult
import com.asmahood.sous.data.inventory.PreparedShelfLife
import com.asmahood.sous.data.inventory.SetUseByResult
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.shelflife.OpenedEstimate
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.shelflife.ShelfLife
import com.asmahood.sous.engine.shelflife.UseByEstimate
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.engine.units.UnitNames
import com.asmahood.sous.ui.cook.ReservedUseView
import com.asmahood.sous.ui.cook.reservedMealView
import com.asmahood.sous.ui.navigation.ItemDetail
import com.asmahood.sous.ui.recipes.GroceryAddMessage
import com.asmahood.sous.ui.recipes.GroceryAddUndo
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * One inventory item (#20): what it is, where, how much, when it was added and opened, and its
 * use-by, which can be edited (AC2) and recalculated by marking it opened (AC4).
 *
 * Opening one of a counted batch splits it, and opening a level item can merge it into the one
 * already where it moves to; either way the screen then follows the opened item.
 *
 * Its stock can be changed (#22 AC1, AC2): an exact batch's amount edited, some or all of it used;
 * a level item set to Full, Low or Out. Any item but a prepared one can be thrown out (AC3): all or
 * part of a batch or leftover, a level item whole, for a reason. Each saved change is offered for
 * undo (AC5); a change that removes the item closes the screen and hands its undo to the Kitchen tab.
 *
 * A leftover can be eaten (#43 AC2): a portion in one tap, or several (or a fraction) picked in a
 * stepper; eating the last portion removes it, like Used all.
 *
 * It can be moved (#23): all or part of it to another location, with a use-by asked for where there
 * is no shelf life, and a warning first when it is past its use-by and going into the freezer. The
 * screen then follows the moved stock, and undoing the move returns to the item it started from.
 *
 * What planned meals hold of it (#40 AC1) comes from the shared kitchen state: one entry per meal,
 * in cooking order; none until the state is ready.
 *
 * Its history (#22) lists what happened to it, newest first, from its inventory events; a batch
 * split off another also lists that batch's events from before the split.
 *
 * An item of a catalog ingredient can put that ingredient on the grocery list (#26 AC4), offered for
 * undo ([groceryAdd]); if it's on the list already, the screen just says so.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ItemDetailViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val inventory: InventoryRepository,
    catalog: CatalogRepository,
    settings: SettingsRepository,
    private val clock: Clock,
    kitchen: KitchenStateRepository,
    private val groceryAdds: GroceryAdds,
) : ViewModel() {

    /** The item shown: the route's, until opening moves the screen to the opened item. */
    private val itemId = savedStateHandle.getStateFlow(KEY_ITEM_ID, savedStateHandle.toRoute<ItemDetail>().itemId)

    private val busy = MutableStateFlow(false)

    private val _messages = Channel<ItemDetailMessage>(Channel.BUFFERED)

    /** One-off messages for a snackbar. */
    val messages: Flow<ItemDetailMessage> = _messages.receiveAsFlow()

    /** The latest add to the grocery list and its Undo. */
    val groceryAdd = GroceryAddUndo(groceryAdds, viewModelScope) { _messages.send(ItemDetailMessage.SaveFailed) }

    /** The open amount dialog; its kind, amount and unit are saved so it survives a restart. */
    private val dialogKind = savedStateHandle.getStateFlow<String?>(KEY_DIALOG_KIND, null)
    private val dialogConversion = MutableStateFlow<ConversionFailure?>(null)
    private val dialog = combine(
        dialogKind,
        savedStateHandle.getStateFlow(KEY_DIALOG_AMOUNT, ""),
        savedStateHandle.getStateFlow<String?>(KEY_DIALOG_UNIT, null),
        dialogConversion,
    ) { kind, amount, unit, failure ->
        AmountDialogKind.entries.firstOrNull { it.name == kind }?.let {
            AmountDialog(it, amount, unit, conversionFailed = failure != null, unconvertibleUnit = failure?.unit)
        }
    }

    /** The open Throw out dialog; saved like the amount dialog. */
    private val throwOutConversion = MutableStateFlow<ConversionFailure?>(null)
    private val throwOutEntry = combine(
        savedStateHandle.getStateFlow(KEY_THROW_OUT_OPEN, false),
        savedStateHandle.getStateFlow(KEY_THROW_OUT_WHOLE, true),
        savedStateHandle.getStateFlow(KEY_THROW_OUT_AMOUNT, ""),
        savedStateHandle.getStateFlow<String?>(KEY_THROW_OUT_UNIT, null),
        savedStateHandle.getStateFlow<String?>(KEY_THROW_OUT_REASON, null),
    ) { open, whole, amount, unit, reason ->
        if (open) ThrowOutDialog(whole, amount, unit, DiscardReason.entries.firstOrNull { it.name == reason }) else null
    }
    private val throwOutDialog = combine(throwOutEntry, throwOutConversion) { entry, failure ->
        entry?.copy(conversionFailed = failure != null, unconvertibleUnit = failure?.unit)
    }

    /** The open Move dialog; saved like the amount dialog. */
    private val moveConversion = MutableStateFlow<ConversionFailure?>(null)

    /** A location the repository said needs a use-by, though the dialog didn't expect it to. */
    private val moveUseByRequired = MutableStateFlow<Location?>(null)
    private val moveFields = combine(
        savedStateHandle.getStateFlow(KEY_MOVE_OPEN, false),
        savedStateHandle.getStateFlow<String?>(KEY_MOVE_TO, null),
        savedStateHandle.getStateFlow(KEY_MOVE_WHOLE, true),
        savedStateHandle.getStateFlow(KEY_MOVE_AMOUNT, ""),
        savedStateHandle.getStateFlow<String?>(KEY_MOVE_UNIT, null),
    ) { open, to, whole, amount, unit ->
        if (open) MoveDialog(Location.entries.firstOrNull { it.name == to }, whole, amount, unit) else null
    }
    private val moveDialog = combine(
        moveFields,
        savedStateHandle.getStateFlow<Long?>(KEY_MOVE_USE_BY, null),
        savedStateHandle.getStateFlow(KEY_MOVE_WARNING, false),
        moveConversion,
        moveUseByRequired,
    ) { fields, useBy, warning, failure, required ->
        fields?.copy(
            useBy = useBy?.let(LocalDate::ofEpochDay),
            // Set below from the item; the repository's answer stands in for a stale estimate.
            needsUseBy = required != null && required == fields.to,
            freezerWarning = warning,
            conversionFailed = failure != null,
            unconvertibleUnit = failure?.unit,
        )
    }
    /** The portions picked in the open Eat several dialog; null while it's closed. Saved so it survives a restart. */
    private val eatPortions = savedStateHandle.getStateFlow<Double?>(KEY_EAT_PORTIONS, null)

    private val dialogs = combine(dialog, throwOutDialog, moveDialog, eatPortions) { amount, throwOut, move, eat ->
        Dialogs(amount, throwOut, move, eat)
    }

    private val undo = MutableStateFlow<AdjustDone?>(null)

    /**
     * The item with its ingredient's own units, which the amount dialog offers with the global ones,
     * and its history.
     */
    private val itemWithUnits: Flow<Triple<InventoryItemDetail?, List<IngredientUnit>, List<ItemHistoryEvent>>> =
        itemId.flatMapLatest { id -> combine(inventory.observeItem(id), inventory.observeHistory(id), ::Pair) }
            .flatMapLatest { (detail, history) ->
                val ingredient = detail?.ingredient
                if (ingredient == null) {
                    flowOf(Triple(detail, emptyList(), history))
                } else {
                    catalog.observeIngredient(ingredient.id).map { Triple(detail, it?.units.orEmpty(), history) }
                }
            }

    /** The shown item's reservations for planned meals, per meal in cooking order. */
    private val reserved: Flow<List<ReservedUseView>> =
        combine(itemId, kitchen.state) { id, state -> state?.let { reservedUses(it, id) }.orEmpty() }.distinctUntilChanged()

    private val itemState: Flow<ItemDetailUiState> =
        combine(itemWithUnits, settings.settings, busy, dialogs, undo) { (detail, units, history), s, isBusy, (openDialog, throwOut, move, eat), done ->
            if (detail == null) {
                ItemDetailUiState.Gone
            } else {
                val adjust = detail.adjustOptions(units)
                ItemDetailUiState.Loaded(
                    item = detail.toView(LocalDate.now(clock), s.useSoonWindowDays, clock.zone),
                    busy = isBusy,
                    adjust = adjust,
                    dialog = openDialog.takeIf { adjust is AdjustOptions.Exact },
                    throwOut = throwOut.takeIf { adjust?.canThrowOut == true },
                    move = move?.takeIf { adjust?.canMove == true && it.to != detail.item.location }?.let { dialog ->
                        // Thawed raw meat, poultry or seafood isn't offered the freezer.
                        val to = dialog.to?.takeIf { it in detail.moveTargets() }
                        dialog.copy(
                            to = to,
                            // A level item always moves whole.
                            whole = dialog.whole || adjust is AdjustOptions.AtLevel,
                            needsUseBy = dialog.needsUseBy || (to != null && detail.moveNeedsUseBy(to, LocalDate.now(clock))),
                        )
                    },
                    // Clamped to what's left, should it have changed underneath.
                    eat = eat?.let { picked ->
                        (adjust as? AdjustOptions.Leftover)?.takeIf { it.portions > 0 }?.let { EatDialog(minOf(picked, it.portions), it.portions) }
                    },
                    undo = done,
                    history = historyEntries(history, detail.ingredient, detail.item, clock.zone),
                )
            }
        }

    val uiState: StateFlow<ItemDetailUiState> =
        combine(itemState, reserved) { state, uses ->
            if (state is ItemDetailUiState.Loaded && uses.isNotEmpty()) state.copy(item = state.item.copy(reserved = uses)) else state
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ItemDetailUiState.Loading)

    fun today(): LocalDate = LocalDate.now(clock)

    /** Sets the item's use-by to [date], marked as set by the user. */
    fun onSetUseBy(date: LocalDate) = write {
        when (inventory.setUseBy(itemId.value, date)) {
            is SetUseByResult.Updated -> Unit
            SetUseByResult.ItemNotFound -> _messages.send(ItemDetailMessage.ItemGone)
        }
    }

    /** Marks the item opened: one of a counted batch of more than one, otherwise all of it. */
    /** Add to grocery list: the item's ingredient, with no amount, unless it's on the list already. */
    fun onAddToList() {
        val item = (uiState.value as? ItemDetailUiState.Loaded)?.item ?: return
        val ingredientId = item.ingredientId ?: return
        val name = item.name
        groceryAdd.add(
            { if (it.changedAnything) GroceryAddMessage.Added(name) else GroceryAddMessage.AlreadyOnList(name) },
        ) { groceryAdds.addIngredient(ingredientId) }
    }

    fun onMarkOpened() {
        val item = (uiState.value as? ItemDetailUiState.Loaded)?.item ?: return
        val action = item.openAction ?: return
        write {
            val amount = if (action == OpenAction.OPEN_ONE) 1.0 else null
            when (val result = inventory.markOpened(item.itemId, amount)) {
                is MarkOpenedResult.Opened -> {
                    savedStateHandle[KEY_ITEM_ID] = result.itemId
                    _messages.send(ItemDetailMessage.Opened(result.useBy, result.movedTo))
                }
                MarkOpenedResult.ItemNotFound -> _messages.send(ItemDetailMessage.ItemGone)
                // Changed elsewhere since the screen showed the button; the item re-emits as it is now.
                MarkOpenedResult.AlreadyOpened, MarkOpenedResult.Unaffected -> Unit
            }
        }
    }

    // ---- Adjust (#22 AC1, AC2) -------------------------------------------------------------------

    /** Opens Edit amount with the batch's amount in its base unit. */
    fun onEditAmount() {
        val loaded = uiState.value as? ItemDetailUiState.Loaded ?: return
        val options = loaded.adjust as? AdjustOptions.Exact ?: return
        openDialog(AmountDialogKind.EDIT_AMOUNT, amountText(options.amount), options.units.firstOrNull())
    }

    /** Opens Used some with no amount and the base unit. */
    fun onUseSome() {
        val options = (uiState.value as? ItemDetailUiState.Loaded)?.adjust as? AdjustOptions.Exact ?: return
        openDialog(AmountDialogKind.USE_SOME, "", options.units.firstOrNull())
    }

    fun onDialogAmountChange(text: String) {
        savedStateHandle[KEY_DIALOG_AMOUNT] = text.filter { it.isDigit() || it == '.' || it == ',' }.take(MAX_AMOUNT_LENGTH)
    }

    fun onDialogUnitChange(unit: String?) {
        savedStateHandle[KEY_DIALOG_UNIT] = unit
        dialogConversion.value = null
    }

    fun onDialogDismiss() {
        savedStateHandle[KEY_DIALOG_KIND] = null
        dialogConversion.value = null
    }

    /** Saves the open dialog: sets the amount, or takes it off. */
    fun onDialogConfirm() {
        val loaded = uiState.value as? ItemDetailUiState.Loaded ?: return
        val dialog = loaded.dialog ?: return
        val amount = dialog.parsedAmount ?: return
        val shown = UnitFormatter.format(amount, dialog.unit)
        // "2 carrot" of Carrot: the unit is the item itself.
        val namesItem = dialog.unit != null && UnitNames.normalise(dialog.unit) == UnitNames.normalise(loaded.item.name)
        adjust(loaded.item.name) {
            when (dialog.kind) {
                AmountDialogKind.EDIT_AMOUNT -> inventory.setAmount(loaded.item.itemId, amount, dialog.unit) to AdjustAction.SetAmount(shown)
                AmountDialogKind.USE_SOME -> inventory.useSome(loaded.item.itemId, amount, dialog.unit) to
                    AdjustAction.UsedSome(shown, namesItem = namesItem)
            }
        }
    }

    /** Uses all of the batch; it is removed, so the screen closes. */
    fun onUseAll() {
        val loaded = uiState.value as? ItemDetailUiState.Loaded ?: return
        if (loaded.adjust !is AdjustOptions.Exact) return
        adjust(loaded.item.name) { inventory.useAll(loaded.item.itemId) to AdjustAction.UsedAll }
    }

    /**
     * Sets the level item to [level]; its current level does nothing. A prepared item set to Out is
     * used up: it is removed, so the screen closes.
     */
    fun onSetLevel(level: Level) {
        val loaded = uiState.value as? ItemDetailUiState.Loaded ?: return
        val options = loaded.adjust as? AdjustOptions.AtLevel ?: return
        if (options.level == level) return
        val action = if (options.prepared && level == Level.OUT) AdjustAction.UsedAll else AdjustAction.SetLevel(level)
        adjust(loaded.item.name) { inventory.setLevel(loaded.item.itemId, level) to action }
    }

    // ---- Eat (#43 AC2) -----------------------------------------------------------------------------

    /** Eats one portion of the leftover (or what's left, when less); the last one removes it, so the screen closes. */
    fun onEatPortion() {
        val loaded = uiState.value as? ItemDetailUiState.Loaded ?: return
        val options = loaded.adjust as? AdjustOptions.Leftover ?: return
        if (options.portions <= 0) return
        eat(loaded.item, onePortion(options.portions))
    }

    /** Opens Eat several at one portion, or all that's left when that's less. */
    fun onEatSeveral() {
        val options = (uiState.value as? ItemDetailUiState.Loaded)?.adjust as? AdjustOptions.Leftover ?: return
        if (options.portions <= 0) return
        savedStateHandle[KEY_EAT_PORTIONS] = EatDialog.opening(options.portions).portions
    }

    /** Half a portion less in Eat several. */
    fun onEatDecrease() {
        val dialog = (uiState.value as? ItemDetailUiState.Loaded)?.eat ?: return
        savedStateHandle[KEY_EAT_PORTIONS] = dialog.decreased().portions
    }

    /** Half a portion more in Eat several. */
    fun onEatIncrease() {
        val dialog = (uiState.value as? ItemDetailUiState.Loaded)?.eat ?: return
        savedStateHandle[KEY_EAT_PORTIONS] = dialog.increased().portions
    }

    fun onEatDismiss() {
        savedStateHandle[KEY_EAT_PORTIONS] = null
    }

    /** Eats the portions picked in Eat several. */
    fun onEatConfirm() {
        val loaded = uiState.value as? ItemDetailUiState.Loaded ?: return
        val dialog = loaded.eat ?: return
        if (!dialog.canConfirm) return
        eat(loaded.item, dialog.portions)
    }

    private fun eat(item: ItemDetailView, portions: Double) {
        adjust(item.name) { inventory.eatPortions(item.itemId, portions) to ateAction(portions) }
    }

    // ---- Throw out (#22 AC3) -----------------------------------------------------------------------

    /** Opens Throw out: all of it, with Expired picked when the item is past its use-by. */
    fun onThrowOut() {
        val loaded = uiState.value as? ItemDetailUiState.Loaded ?: return
        val options = loaded.adjust ?: return
        if (!options.canThrowOut) return
        val pastUseBy = loaded.item.useBy?.isBefore(today()) == true
        savedStateHandle[KEY_THROW_OUT_WHOLE] = true
        savedStateHandle[KEY_THROW_OUT_AMOUNT] = ""
        savedStateHandle[KEY_THROW_OUT_UNIT] = (options as? AdjustOptions.Exact)?.units?.firstOrNull()
        savedStateHandle[KEY_THROW_OUT_REASON] = if (pastUseBy) DiscardReason.EXPIRED.name else null
        throwOutConversion.value = null
        savedStateHandle[KEY_THROW_OUT_OPEN] = true
    }

    /** All of it, or some (exact batches and leftovers only). */
    fun onThrowOutWholeChange(whole: Boolean) {
        savedStateHandle[KEY_THROW_OUT_WHOLE] = whole
    }

    fun onThrowOutAmountChange(text: String) {
        savedStateHandle[KEY_THROW_OUT_AMOUNT] = text.filter { it.isDigit() || it == '.' || it == ',' }.take(MAX_AMOUNT_LENGTH)
    }

    fun onThrowOutUnitChange(unit: String?) {
        savedStateHandle[KEY_THROW_OUT_UNIT] = unit
        throwOutConversion.value = null
    }

    fun onThrowOutReasonChange(reason: DiscardReason) {
        savedStateHandle[KEY_THROW_OUT_REASON] = reason.name
    }

    fun onThrowOutDismiss() {
        savedStateHandle[KEY_THROW_OUT_OPEN] = false
        throwOutConversion.value = null
    }

    /** Throws out all or the amount entered for the reason picked. */
    fun onThrowOutConfirm() {
        val loaded = uiState.value as? ItemDetailUiState.Loaded ?: return
        val dialog = loaded.throwOut ?: return
        if (!dialog.canConfirm) return
        val reason = dialog.reason ?: return
        val options = loaded.adjust ?: return
        val itemId = loaded.item.itemId
        val whole = dialog.whole || options is AdjustOptions.AtLevel
        val amount = if (whole) null else dialog.parsedAmount ?: return
        val action = when {
            options is AdjustOptions.AtLevel -> AdjustAction.ThrewOut(null, reason, level = !options.prepared)
            amount == null -> AdjustAction.ThrewOut(null, reason)
            options is AdjustOptions.Leftover -> AdjustAction.ThrewOut(UnitFormatter.format(amount, null), reason, portions = amount)
            else -> AdjustAction.ThrewOut(
                UnitFormatter.format(amount, dialog.unit),
                reason,
                namesItem = dialog.unit != null && UnitNames.normalise(dialog.unit) == UnitNames.normalise(loaded.item.name),
            )
        }
        val unit = if (amount != null && options is AdjustOptions.Exact) dialog.unit else null
        adjust(loaded.item.name) { inventory.throwOut(itemId, reason, amount, unit) to action }
    }

    // ---- Move (#23) -------------------------------------------------------------------------------

    /** Opens Move: all of it, no location picked yet. */
    fun onMove() {
        val loaded = uiState.value as? ItemDetailUiState.Loaded ?: return
        val options = loaded.adjust ?: return
        if (!options.canMove) return
        savedStateHandle[KEY_MOVE_TO] = null
        savedStateHandle[KEY_MOVE_WHOLE] = true
        savedStateHandle[KEY_MOVE_AMOUNT] = ""
        savedStateHandle[KEY_MOVE_UNIT] = (options as? AdjustOptions.Exact)?.units?.firstOrNull()
        savedStateHandle[KEY_MOVE_USE_BY] = null
        savedStateHandle[KEY_MOVE_WARNING] = false
        moveConversion.value = null
        moveUseByRequired.value = null
        savedStateHandle[KEY_MOVE_OPEN] = true
    }

    /** Picks where it goes; the item's own location can't be picked, nor the freezer when refreezing it isn't advised. */
    fun onMoveLocationChange(to: Location) {
        val loaded = uiState.value as? ItemDetailUiState.Loaded ?: return
        if (to !in loaded.item.moveTargets) return
        savedStateHandle[KEY_MOVE_TO] = to.name
    }

    /** All of it, or some (exact batches and leftovers only). */
    fun onMoveWholeChange(whole: Boolean) {
        savedStateHandle[KEY_MOVE_WHOLE] = whole
    }

    fun onMoveAmountChange(text: String) {
        savedStateHandle[KEY_MOVE_AMOUNT] = text.filter { it.isDigit() || it == '.' || it == ',' }.take(MAX_AMOUNT_LENGTH)
    }

    fun onMoveUnitChange(unit: String?) {
        savedStateHandle[KEY_MOVE_UNIT] = unit
        moveConversion.value = null
    }

    /** The use-by for a location with no shelf life for the item. */
    fun onMoveUseByChange(date: LocalDate) {
        savedStateHandle[KEY_MOVE_USE_BY] = date.toEpochDay()
    }

    fun onMoveDismiss() {
        savedStateHandle[KEY_MOVE_OPEN] = false
        savedStateHandle[KEY_MOVE_WARNING] = false
        moveConversion.value = null
        moveUseByRequired.value = null
    }

    /**
     * Moves it as entered; first, an item past its use-by going into the freezer is warned that
     * freezing won't make it safe (the move waits for [onMoveWarningContinue]).
     */
    fun onMoveConfirm() = saveMove(warned = false)

    /** Moves it anyway after the freezer warning. */
    fun onMoveWarningContinue() = saveMove(warned = true)

    /** Back from the freezer warning to the dialog, as entered. */
    fun onMoveWarningCancel() {
        savedStateHandle[KEY_MOVE_WARNING] = false
    }

    private fun saveMove(warned: Boolean) {
        val loaded = uiState.value as? ItemDetailUiState.Loaded ?: return
        val dialog = loaded.move ?: return
        if (!dialog.canConfirm) return
        val to = dialog.to ?: return
        val options = loaded.adjust ?: return
        val item = loaded.item
        if (!warned && to == Location.FREEZER && item.useBy?.isBefore(today()) == true) {
            savedStateHandle[KEY_MOVE_WARNING] = true
            return
        }
        val whole = dialog.whole || options is AdjustOptions.AtLevel
        val amount = if (whole) null else dialog.parsedAmount ?: return
        val unit = if (amount != null && options is AdjustOptions.Exact) dialog.unit else null
        write {
            when (val result = inventory.move(item.itemId, to, amount, unit, dialog.useBy.takeIf { dialog.needsUseBy })) {
                is MoveResult.Moved -> {
                    onMoveDismiss()
                    val action = when {
                        amount == null -> AdjustAction.Moved(null, to, result.useBy)
                        options is AdjustOptions.Leftover -> AdjustAction.Moved(UnitFormatter.format(amount, null), to, result.useBy, portions = amount)
                        else -> AdjustAction.Moved(
                            UnitFormatter.format(amount, unit),
                            to,
                            result.useBy,
                            namesItem = unit != null && UnitNames.normalise(unit) == UnitNames.normalise(item.name),
                        )
                    }
                    savedStateHandle[KEY_ITEM_ID] = result.itemId
                    undo.value = AdjustDone(action, item.name, lowOnStock = false, result.actionId, restoreItemId = item.itemId)
                }
                // The catalog changed since the dialog worked it out: ask for a use-by after all.
                is MoveResult.NeedsUseBy -> {
                    savedStateHandle[KEY_MOVE_WARNING] = false
                    moveUseByRequired.value = result.location
                }
                is MoveResult.NeedsConversion -> {
                    savedStateHandle[KEY_MOVE_WARNING] = false
                    moveConversion.value = ConversionFailure(unit)
                }
                MoveResult.ItemNotFound -> {
                    onMoveDismiss()
                    _messages.send(ItemDetailMessage.ItemGone)
                }
            }
        }
    }

    // ---- Undo (#22 AC5) ----------------------------------------------------------------------------

    /**
     * Undoes [actionId]; says so when it can't. Undoing a move goes back to the item it started
     * from, since the one shown may have been split off by it.
     */
    fun onUndo(actionId: String) {
        val restoreItemId = undo.value?.takeIf { it.actionId == actionId }?.restoreItemId
        undo.value = null
        viewModelScope.launch {
            when (val problem = inventory.undoOrProblem(actionId)) {
                null -> restoreItemId?.let { savedStateHandle[KEY_ITEM_ID] = it }
                else -> _messages.send(ItemDetailMessage.UndoFailed(problem))
            }
        }
    }

    /** The Undo snackbar has gone: the change is no longer offered. */
    fun onUndoDismissed() {
        undo.value = null
    }

    private fun openDialog(kind: AmountDialogKind, amount: String, unit: String?) {
        savedStateHandle[KEY_DIALOG_AMOUNT] = amount
        savedStateHandle[KEY_DIALOG_UNIT] = unit
        dialogConversion.value = null
        savedStateHandle[KEY_DIALOG_KIND] = kind.name
    }

    /** Runs a change of item [name]'s stock and offers the saved change for undo. */
    private fun adjust(name: String, block: suspend () -> Pair<AdjustResult, AdjustAction>) = write {
        val (result, action) = block()
        when (result) {
            is AdjustResult.Updated -> {
                onDialogDismiss()
                onThrowOutDismiss()
                onEatDismiss()
                val actionId = result.actionId ?: return@write
                val done = AdjustDone(action, name, result.lowOnStock, actionId)
                if (result.removed) {
                    undo.value = null
                    _messages.send(ItemDetailMessage.Removed(done))
                } else {
                    undo.value = done
                }
            }
            // The ingredient's units changed since the dialog opened; it now offers the current ones.
            is AdjustResult.NeedsConversion -> {
                val loaded = uiState.value as? ItemDetailUiState.Loaded
                val throwOut = loaded?.throwOut
                if (throwOut != null) {
                    throwOutConversion.value = ConversionFailure(throwOut.unit)
                } else {
                    dialogConversion.value = ConversionFailure(loaded?.dialog?.unit)
                }
            }
            AdjustResult.ItemNotFound -> {
                onDialogDismiss()
                onThrowOutDismiss()
                onEatDismiss()
                _messages.send(ItemDetailMessage.ItemGone)
            }
        }
    }

    private fun write(block: suspend () -> Unit) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                block()
            } catch (e: SQLiteException) {
                _messages.send(ItemDetailMessage.SaveFailed)
            } finally {
                busy.value = false
            }
        }
    }

    /** The open dialogs as saved. */
    private data class Dialogs(val amount: AmountDialog?, val throwOut: ThrowOutDialog?, val move: MoveDialog?, val eat: Double?)

    /** A unit that couldn't be converted when saving; null is a plain count. */
    private data class ConversionFailure(val unit: String?)

    internal companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val KEY_ITEM_ID = "current_item_id"
        const val KEY_DIALOG_KIND = "amount_dialog_kind"
        const val KEY_DIALOG_AMOUNT = "amount_dialog_amount"
        const val KEY_DIALOG_UNIT = "amount_dialog_unit"
        const val KEY_THROW_OUT_OPEN = "throw_out_open"
        const val KEY_THROW_OUT_WHOLE = "throw_out_whole"
        const val KEY_THROW_OUT_AMOUNT = "throw_out_amount"
        const val KEY_THROW_OUT_UNIT = "throw_out_unit"
        const val KEY_THROW_OUT_REASON = "throw_out_reason"
        const val KEY_MOVE_OPEN = "move_open"
        const val KEY_MOVE_TO = "move_to"
        const val KEY_MOVE_WHOLE = "move_whole"
        const val KEY_MOVE_AMOUNT = "move_amount"
        const val KEY_MOVE_UNIT = "move_unit"
        const val KEY_MOVE_USE_BY = "move_use_by"
        const val KEY_MOVE_WARNING = "move_freezer_warning"
        const val KEY_EAT_PORTIONS = "eat_portions"
        const val MAX_AMOUNT_LENGTH = 9
    }
}

/** How the item's stock can be changed: exact ingredient batches, level items, leftovers and prepared items. */
internal fun InventoryItemDetail.adjustOptions(units: List<IngredientUnit>): AdjustOptions? {
    if (item.kind == InventoryKind.LEFTOVER) return AdjustOptions.Leftover(item.amount ?: 0.0)
    if (item.kind == InventoryKind.PREPARED) {
        // A batch of a snack or dessert is counted in servings and eaten like a leftover (#368).
        return item.level?.let { AdjustOptions.AtLevel(it, prepared = true) } ?: AdjustOptions.Leftover(item.amount ?: 0.0)
    }
    val ingredient = ingredient ?: return null
    if (item.kind != InventoryKind.INGREDIENT) return null
    val level = item.level
    return if (level != null) {
        AdjustOptions.AtLevel(level, alwaysOnHand = ingredient.alwaysOnHand)
    } else {
        AdjustOptions.Exact(item.amount ?: 0.0, addItemUnits(ingredient, units), baseUnitName(ingredient))
    }
}

/**
 * Whether moving the item to [to] on [today] needs a use-by from the user, as the repository works
 * it out: an ingredient with no shelf life there, a leftover going to the pantry, or a prepared
 * item with no estimate there ([PreparedShelfLife]).
 */
/** Where Move can take it; see [moveTargets]. */
internal fun InventoryItemDetail.moveTargets(): List<Location> = moveTargets(item.location, refreeze)

internal fun InventoryItemDetail.moveNeedsUseBy(to: Location, today: LocalDate): Boolean {
    if (item.kind == InventoryKind.LEFTOVER) return to == Location.PANTRY
    if (item.kind == InventoryKind.PREPARED) return PreparedShelfLife.days(preparedType, to) == null
    val ingredient = ingredient ?: return false
    return ShelfLife.onMove(ingredient, to, today) is UseByEstimate.NotUsuallyStoredHere
}

/** An amount as the dialog prefills it: "250", "1.5", no trailing zeros. */
private fun amountText(amount: Double): String {
    val rounded = Math.round(amount * 1000) / 1000.0
    return if (rounded == Math.floor(rounded)) rounded.toLong().toString() else rounded.toString()
}

/** Item [itemId]'s reservations in [state], one per planned meal, amounts in the ingredient's unit. */
internal fun reservedUses(state: KitchenState, itemId: Long): List<ReservedUseView> {
    val snapshot = state.snapshot
    return state.simulation.reservationsOf(itemId).groupBy { it.mealId }.map { (mealId, list) ->
        val first = list.first()
        val ingredient = snapshot.ingredient(first.ingredientId)
        ReservedUseView(
            meal = reservedMealView(snapshot, mealId, first.date, first.mealType),
            amount = formatAmount(list.sumOf { it.amount }, ingredient?.baseUnit ?: BaseUnit.EACH, ingredient?.eachUnitName),
        )
    }
}

/** The item as the screen shows it on [today]; its added and opened times are read as dates in [zone]. */
internal fun InventoryItemDetail.toView(today: LocalDate, useSoonWindowDays: Int, zone: ZoneId): ItemDetailView {
    val ingredient = ingredient
    // A batch of a snack or dessert is counted in servings and shown as a leftover (#368).
    val isServings = item.kind == InventoryKind.PREPARED && item.level == null
    val isLeftover = item.kind == InventoryKind.LEFTOVER || isServings
    val level = item.level
    val openAction = when {
        ingredient == null || item.kind != InventoryKind.INGREDIENT || item.openedAt != null -> null
        ShelfLife.onOpen(ingredient, item.location, today, item.useBy) !is OpenedEstimate.Opened -> null
        ingredient.baseUnit == BaseUnit.EACH && (item.amount ?: 0.0) > 1.0 -> OpenAction.OPEN_ONE
        else -> OpenAction.OPEN_WHOLE
    }
    return ItemDetailView(
        itemId = item.id,
        name = ingredient?.name ?: item.name.orEmpty(),
        isLeftover = isLeftover,
        isPrepared = item.kind == InventoryKind.PREPARED && !isServings,
        location = item.location,
        quantity = when {
            isLeftover -> null
            level != null -> Quantity.AtLevel(level)
            else -> Quantity.Amount(formatAmount(item.amount ?: 0.0, ingredient?.baseUnit ?: BaseUnit.EACH, ingredient?.eachUnitName))
        },
        portions = if (isLeftover) UnitFormatter.format(item.amount ?: 0.0, null) else null,
        addedOn = item.addedAt.atZone(zone).toLocalDate(),
        openedOn = item.openedAt?.atZone(zone)?.toLocalDate(),
        frozenOn = item.frozenAt?.takeIf { item.location == Location.FREEZER }?.atZone(zone)?.toLocalDate(),
        thawedOn = thawedAt?.takeIf { refreeze != Refreeze.OK }?.atZone(zone)?.toLocalDate(),
        refreeze = refreeze,
        useBy = item.useBy,
        useByDisplay = if (level == Level.OUT) null else useByDisplay(item.useBy, today, useSoonWindowDays),
        useByUserSet = item.useByUserSet,
        openAction = openAction,
        ingredientId = item.ingredientId,
        lowOnStockMin = ingredient?.keepStockedMin
            ?.takeIf { lowOnStock && !isLeftover && level == null }
            ?.let { formatAmount(it, ingredient.baseUnit, ingredient.eachUnitName) },
    )
}
