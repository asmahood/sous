package com.asmahood.sous.ui.usesoon

import android.database.sqlite.SQLiteException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.inventory.AdjustResult
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.inventory.MoveResult
import com.asmahood.sous.data.inventory.SetUseByResult
import com.asmahood.sous.data.inventory.UseSoonItem
import com.asmahood.sous.data.inventory.UseSoonQuantity
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.ui.components.UndoableAction
import com.asmahood.sous.ui.kitchen.AdjustAction
import com.asmahood.sous.ui.kitchen.AdjustDone
import com.asmahood.sous.ui.kitchen.Quantity
import com.asmahood.sous.ui.kitchen.UseByDisplay
import com.asmahood.sous.ui.kitchen.ateAction
import com.asmahood.sous.ui.kitchen.formatAmount
import com.asmahood.sous.ui.kitchen.onePortion
import com.asmahood.sous.ui.kitchen.undoOrProblem
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The use-soon list (#24 AC1-AC3): what to use in the next few days, earliest first with
 * leftovers, and what is already past its use-by.
 *
 * Leftovers are eaten a portion at a time instead of used (#43 AC2).
 *
 * Items due soon can be used, thrown out or moved to the freezer (asking for a use-by where the
 * freezer has no shelf life for it, and warning first when it is already past its use-by). Items
 * past their use-by are used, thrown out or kept as still good, which pushes their use-by out to a
 * date the user picks. Each saved change is offered for undo, as is Used all from the item screen,
 * which returns here.
 *
 * The list follows the date from [DayTicker], so it moves on at midnight.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class UseSoonViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val inventory: InventoryRepository,
    dayTicker: DayTicker,
) : ViewModel() {

    private val busy = MutableStateFlow(false)

    private val _messages = Channel<UseSoonMessage>(Channel.BUFFERED)

    /** One-off messages for the snackbar; [UseSoonMessage.Done] is worded and handed to [onUndoable]. */
    val messages: Flow<UseSoonMessage> = _messages.receiveAsFlow()

    /** The change offered for undo, until its snackbar goes; saved so it survives a restart. */
    var undoAction by mutableStateOf(restoredUndoAction())
        private set

    /** The list on each day, with the day. */
    private val list = dayTicker.days().flatMapLatest { today -> inventory.observeUseSoon(today).map { today to it } }

    /** The open dialogs as saved: the item each is for, and what it asks. */
    private val dialogs = combine(
        savedStateHandle.getStateFlow<Long?>(KEY_THROW_OUT_ID, null),
        savedStateHandle.getStateFlow<String?>(KEY_THROW_OUT_REASON, null),
        savedStateHandle.getStateFlow<Long?>(KEY_WARNING_ID, null),
        savedStateHandle.getStateFlow<Long?>(KEY_PICKER_ID, null),
        savedStateHandle.getStateFlow<String?>(KEY_PICKER_PURPOSE, null),
    ) { throwOutId, reason, warningId, pickerId, purpose ->
        Dialogs(
            throwOutId,
            DiscardReason.entries.firstOrNull { it.name == reason },
            warningId,
            pickerId,
            UseByPurpose.entries.firstOrNull { it.name == purpose },
        )
    }

    val uiState: StateFlow<UseSoonUiState> =
        combine(list, busy, dialogs, savedStateHandle.getStateFlow<Long?>(KEY_PICKER_INITIAL, null)) { (today, items), isBusy, d, initial ->
            val next = items.useSoon.map { it.toRow(today, UseByStatus.USE_SOON) }
            val past = items.pastUseBy.map { it.toRow(today, UseByStatus.EXPIRED) }
            // A dialog for an item no longer listed (used up elsewhere) goes with it.
            fun find(id: Long?) = id?.let { wanted -> (next + past).firstOrNull { it.itemId == wanted } }
            UseSoonUiState.Loaded(
                nextFewDays = next,
                pastUseBy = past,
                today = today,
                busy = isBusy,
                throwOut = find(d.throwOutId)?.let { ThrowOutRequest(it, d.reason) },
                freezerWarning = find(d.warningId),
                useByPicker = find(d.pickerId)?.let { row ->
                    d.purpose?.let { UseByRequest(row, it, initial?.let(LocalDate::ofEpochDay) ?: today) }
                },
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), UseSoonUiState.Loading)

    private fun loaded(): UseSoonUiState.Loaded? = uiState.value as? UseSoonUiState.Loaded

    private fun row(itemId: Long): UseSoonRow? =
        loaded()?.let { s -> (s.nextFewDays + s.pastUseBy).firstOrNull { it.itemId == itemId } }

    // ---- Used ------------------------------------------------------------------------------------

    /** Uses all of it: a batch, leftover or prepared item is removed, a level item set to Out. */
    fun onUsed(itemId: Long) {
        val row = row(itemId) ?: return
        adjust(row) { inventory.useAll(itemId) to AdjustAction.UsedAll }
    }

    // ---- Eat (#43 AC2) -----------------------------------------------------------------------------

    /** Eats one portion of a leftover (or what's left, when less); the last one removes it. Ingredient items aren't eaten. */
    fun onEat(itemId: Long) {
        val row = row(itemId)?.takeIf { it.isLeftover } ?: return
        val portions = onePortion(row.portionsLeft ?: 1.0)
        adjust(row) { inventory.eatPortions(itemId, portions) to ateAction(portions) }
    }

    // ---- Thrown out --------------------------------------------------------------------------------

    /** Opens Throw out for all of it, with Expired picked when it is past its use-by. */
    fun onThrowOut(itemId: Long) {
        val loaded = loaded() ?: return
        val row = row(itemId) ?: return
        savedStateHandle[KEY_THROW_OUT_REASON] = if (row.useByDate.isBefore(loaded.today)) DiscardReason.EXPIRED.name else null
        savedStateHandle[KEY_THROW_OUT_ID] = itemId
    }

    fun onThrowOutReasonChange(reason: DiscardReason) {
        savedStateHandle[KEY_THROW_OUT_REASON] = reason.name
    }

    fun onThrowOutDismiss() {
        savedStateHandle[KEY_THROW_OUT_ID] = null
        savedStateHandle[KEY_THROW_OUT_REASON] = null
    }

    /** Throws out all of it for the reason picked. */
    fun onThrowOutConfirm() {
        val request = loaded()?.throwOut ?: return
        val reason = request.reason ?: return
        val row = request.row
        adjust(row) { inventory.throwOut(row.itemId, reason) to AdjustAction.ThrewOut(null, reason, level = row.isLevel) }
    }

    // ---- Move to freezer ---------------------------------------------------------------------------

    /** Moves all of it to the freezer; an item already past its use-by is warned first. */
    fun onFreeze(itemId: Long) {
        val loaded = loaded() ?: return
        val row = row(itemId) ?: return
        if (!row.canFreeze) return
        if (row.useByDate.isBefore(loaded.today)) {
            savedStateHandle[KEY_WARNING_ID] = itemId
            return
        }
        freeze(row, useBy = null)
    }

    /** Moves it anyway after the warning. */
    fun onFreezerWarningContinue() {
        val row = loaded()?.freezerWarning ?: return
        savedStateHandle[KEY_WARNING_ID] = null
        freeze(row, useBy = null)
    }

    fun onFreezerWarningCancel() {
        savedStateHandle[KEY_WARNING_ID] = null
    }

    private fun freeze(row: UseSoonRow, useBy: LocalDate?) = write {
        when (val result = inventory.move(row.itemId, Location.FREEZER, useBy = useBy)) {
            is MoveResult.Moved -> offer(
                UseSoonDone.Adjusted(AdjustDone(AdjustAction.Moved(null, Location.FREEZER, result.useBy), row.name, lowOnStock = false, result.actionId)),
            )
            // No freezer shelf life for it: ask for a use-by, then move again.
            is MoveResult.NeedsUseBy -> openPicker(row, UseByPurpose.FREEZE, loaded()?.today ?: return@write)
            // Only a part move converts a unit, so a whole move can't need one.
            is MoveResult.NeedsConversion -> _messages.send(UseSoonMessage.SaveFailed)
            MoveResult.ItemNotFound -> _messages.send(UseSoonMessage.ItemGone)
        }
    }

    // ---- Still good --------------------------------------------------------------------------------

    /** Asks how long it is still good, starting [STILL_GOOD_DAYS] from today. */
    fun onStillGood(itemId: Long) {
        val loaded = loaded() ?: return
        val row = row(itemId) ?: return
        openPicker(row, UseByPurpose.STILL_GOOD, loaded.today.plusDays(STILL_GOOD_DAYS))
    }

    // ---- The use-by picker -------------------------------------------------------------------------

    /** The use-by picked: moves it to the freezer with it, or keeps it as still good until then. */
    fun onUseByPicked(date: LocalDate) {
        val request = loaded()?.useByPicker ?: return
        onUseByDismiss()
        val row = request.row
        when (request.purpose) {
            UseByPurpose.FREEZE -> freeze(row, useBy = date)
            UseByPurpose.STILL_GOOD -> write {
                when (val result = inventory.setUseBy(row.itemId, date)) {
                    is SetUseByResult.Updated -> result.actionId?.let { offer(UseSoonDone.StillGood(row.name, date, it)) }
                    SetUseByResult.ItemNotFound -> _messages.send(UseSoonMessage.ItemGone)
                }
            }
        }
    }

    fun onUseByDismiss() {
        savedStateHandle[KEY_PICKER_ID] = null
        savedStateHandle[KEY_PICKER_PURPOSE] = null
        savedStateHandle[KEY_PICKER_INITIAL] = null
    }

    private fun openPicker(row: UseSoonRow, purpose: UseByPurpose, initial: LocalDate) {
        savedStateHandle[KEY_PICKER_INITIAL] = initial.toEpochDay()
        savedStateHandle[KEY_PICKER_PURPOSE] = purpose.name
        savedStateHandle[KEY_PICKER_ID] = row.itemId
    }

    // ---- Undo --------------------------------------------------------------------------------------

    /** Offers [action] for undo: a change made here once worded, or one the item screen returned. */
    fun onUndoable(action: UndoableAction) = offerUndo(action)

    /** Undoes [actionId]; says so when it can't. */
    fun onUndo(actionId: String) {
        offerUndo(null)
        viewModelScope.launch {
            inventory.undoOrProblem(actionId)?.let { _messages.send(UseSoonMessage.UndoFailed(it)) }
        }
    }

    /** The Undo snackbar has gone: the change is no longer offered. */
    fun onUndoDismissed() = offerUndo(null)

    private fun offerUndo(action: UndoableAction?) {
        undoAction = action
        savedStateHandle[KEY_UNDO_MESSAGE] = action?.message
        savedStateHandle[KEY_UNDO_ACTION_ID] = action?.actionId
    }

    private fun restoredUndoAction(): UndoableAction? {
        val message = savedStateHandle.get<String>(KEY_UNDO_MESSAGE) ?: return null
        val actionId = savedStateHandle.get<String>(KEY_UNDO_ACTION_ID) ?: return null
        return UndoableAction(message, actionId)
    }

    // ---- Saving ------------------------------------------------------------------------------------

    /** Hands [done] to the screen to word and offer for undo. */
    private suspend fun offer(done: UseSoonDone) = _messages.send(UseSoonMessage.Done(done))

    /** Runs a change of [row]'s stock and offers it for undo. */
    private fun adjust(row: UseSoonRow, block: suspend () -> Pair<AdjustResult, AdjustAction>) = write {
        val (result, action) = block()
        onThrowOutDismiss()
        when (result) {
            is AdjustResult.Updated -> result.actionId?.let {
                offer(UseSoonDone.Adjusted(AdjustDone(action, row.name, result.lowOnStock, it)))
            }
            // Whole changes never convert a unit.
            is AdjustResult.NeedsConversion -> _messages.send(UseSoonMessage.SaveFailed)
            AdjustResult.ItemNotFound -> _messages.send(UseSoonMessage.ItemGone)
        }
    }

    private fun write(block: suspend () -> Unit) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                block()
            } catch (e: SQLiteException) {
                _messages.send(UseSoonMessage.SaveFailed)
            } finally {
                busy.value = false
            }
        }
    }

    private data class Dialogs(
        val throwOutId: Long?,
        val reason: DiscardReason?,
        val warningId: Long?,
        val pickerId: Long?,
        val purpose: UseByPurpose?,
    )

    internal companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L

        /** Still good starts the date picker this many days from today. */
        const val STILL_GOOD_DAYS = 2L

        const val KEY_THROW_OUT_ID = "use_soon_throw_out_id"
        const val KEY_THROW_OUT_REASON = "use_soon_throw_out_reason"
        const val KEY_WARNING_ID = "use_soon_freezer_warning_id"
        const val KEY_PICKER_ID = "use_soon_picker_id"
        const val KEY_PICKER_PURPOSE = "use_soon_picker_purpose"
        const val KEY_PICKER_INITIAL = "use_soon_picker_initial"
        const val KEY_UNDO_MESSAGE = "use_soon_undo_message"
        const val KEY_UNDO_ACTION_ID = "use_soon_undo_action_id"
    }
}

/** [this] as a row on [today]; [status] is its section's. */
internal fun UseSoonItem.toRow(today: LocalDate, status: UseByStatus): UseSoonRow = UseSoonRow(
    itemId = itemId,
    name = name,
    isLeftover = kind == InventoryKind.LEFTOVER,
    isLevel = quantity is UseSoonQuantity.AtLevel && kind == InventoryKind.INGREDIENT,
    isPrepared = kind == InventoryKind.PREPARED,
    location = location,
    quantity = when (val q = quantity) {
        is UseSoonQuantity.Amount -> Quantity.Amount(formatAmount(q.amount, q.baseUnit, q.eachUnitName))
        is UseSoonQuantity.AtLevel -> Quantity.AtLevel(q.level)
        is UseSoonQuantity.Portions -> null
    },
    portions = (quantity as? UseSoonQuantity.Portions)?.let { UnitFormatter.format(it.portions, null) },
    useByDate = useBy,
    useBy = UseByDisplay(status, checkNotNull(UseByLabel.of(useBy, today))),
    ingredientId = ingredientId,
    portionsLeft = (quantity as? UseSoonQuantity.Portions)?.portions,
    refreeze = refreeze,
)
