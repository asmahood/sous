package com.asmahood.sous.ui.digest

import android.database.sqlite.SQLiteException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.inventory.MoveResult
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.engine.digest.Digest
import com.asmahood.sous.engine.digest.DigestBuilder
import com.asmahood.sous.engine.digest.DigestMarinade
import com.asmahood.sous.engine.digest.DigestMeal
import com.asmahood.sous.engine.digest.DigestThaw
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.engine.units.UnitNames
import com.asmahood.sous.notifications.digest.line
import com.asmahood.sous.notifications.digest.mainDish
import com.asmahood.sous.notifications.digest.marinateHoursText
import com.asmahood.sous.notifications.digest.namingDishes
import com.asmahood.sous.ui.components.UndoableAction
import com.asmahood.sous.ui.kitchen.AdjustAction
import com.asmahood.sous.ui.kitchen.AdjustDone
import com.asmahood.sous.ui.kitchen.UseByDisplay
import com.asmahood.sous.ui.kitchen.formatAmount
import com.asmahood.sous.ui.kitchen.undoOrProblem
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlin.math.roundToLong
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The digest screen (#52 AC6): the digest's items, built live from the kitchen as it is now with
 * [DigestBuilder] (not a stored copy), so it changes as the kitchen does.
 *
 * Quick actions: Move to freezer for an item to use soon (not already frozen) and Thawed for a
 * thaw item, which moves what tomorrow's meals need of it to the fridge: part of the batch when
 * they need less than all of it. Either recalculates the use-by (#23), asking for one where the
 * new place has no shelf life for the item. Each move is offered for undo.
 */
@HiltViewModel
class DigestViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val kitchenState: KitchenStateRepository,
    private val inventory: InventoryRepository,
) : ViewModel() {

    private val busy = MutableStateFlow(false)

    /**
     * Items just moved, hidden while the kitchen state is still the one from before the move (it
     * recomputes shortly after), so they can't be moved twice.
     */
    private val justMoved = MutableStateFlow(JustMoved(null, emptySet()))

    private val _messages = Channel<DigestMessage>(Channel.BUFFERED)

    /** One-off messages for the snackbar; [DigestMessage.Done] is worded and handed to [onUndoable]. */
    val messages: Flow<DigestMessage> = _messages.receiveAsFlow()

    /** The change offered for undo, until its snackbar goes; saved so it survives a restart. */
    var undoAction by mutableStateOf(restoredUndoAction())
        private set

    private val picker = combine(
        savedStateHandle.getStateFlow<Long?>(KEY_PICKER_ID, null),
        savedStateHandle.getStateFlow<String?>(KEY_PICKER_TO, null),
        savedStateHandle.getStateFlow<Long?>(KEY_PICKER_INITIAL, null),
    ) { id, to, initial ->
        val location = Location.entries.firstOrNull { it.name == to }
        if (id != null && location != null && initial != null) DigestUseByRequest(id, location, LocalDate.ofEpochDay(initial)) else null
    }

    val uiState: StateFlow<DigestUiState> =
        combine(kitchenState.state, busy, justMoved, picker, inventory.observeRefreeze()) { kitchen, isBusy, moved, request, refreeze ->
            if (kitchen == null) return@combine DigestUiState.Loading
            val hidden = if (moved.state === kitchen) moved.itemIds else emptySet()
            val loaded = kitchen.toDigestState()
            val useSoon = loaded.useSoon.filterNot { it.itemId in hidden }
                .map { row -> refreeze[row.itemId]?.let { row.copy(refreeze = it) } ?: row }
            val thaw = loaded.thaw.filterNot { it.itemId in hidden }
            // A picker for an item no longer listed (moved or used elsewhere) goes with it.
            val listed = useSoon.map { it.itemId } + thaw.map { it.itemId }
            loaded.copy(
                useSoon = useSoon,
                thaw = thaw,
                busy = isBusy,
                useByPicker = request?.takeIf { it.itemId in listed },
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), DigestUiState.Loading)

    private fun loaded(): DigestUiState.Loaded? = uiState.value as? DigestUiState.Loaded

    // ---- Move to freezer ---------------------------------------------------------------------------

    /** Moves all of use-soon item [itemId] to the freezer. */
    fun onFreeze(itemId: Long) {
        val row = loaded()?.useSoon?.firstOrNull { it.itemId == itemId }?.takeIf { it.canFreeze } ?: return
        freeze(row, useBy = null)
    }

    private fun freeze(row: DigestUseSoonRow, useBy: LocalDate?) = write {
        val result = inventory.move(row.itemId, Location.FREEZER, useBy = useBy)
        handleMove(result, row.itemId, Location.FREEZER) { moved ->
            AdjustDone(AdjustAction.Moved(null, Location.FREEZER, moved.useBy), row.name, lowOnStock = false, moved.actionId)
        }
    }

    // ---- Thawed ------------------------------------------------------------------------------------

    /** Moves what tomorrow's meals need of thaw item [itemId] to the fridge. */
    fun onThawed(itemId: Long) {
        val row = loaded()?.thaw?.firstOrNull { it.itemId == itemId } ?: return
        thaw(row, useBy = null)
    }

    private fun thaw(row: DigestThawRow, useBy: LocalDate?) = write {
        val result = inventory.move(row.itemId, Location.FRIDGE, row.moveAmount, row.moveUnit, useBy)
        handleMove(result, row.itemId, Location.FRIDGE) { moved ->
            val amount = row.moveAmount
            val action = when {
                amount == null -> AdjustAction.Moved(null, Location.FRIDGE, moved.useBy)
                row.isLeftover -> AdjustAction.Moved(UnitFormatter.format(amount, null), Location.FRIDGE, moved.useBy, portions = amount)
                else -> AdjustAction.Moved(row.amount, Location.FRIDGE, moved.useBy, namesItem = row.amountNamesItem)
            }
            AdjustDone(action, row.name, lowOnStock = false, moved.actionId)
        }
    }

    // ---- Moving ------------------------------------------------------------------------------------

    private suspend fun handleMove(result: MoveResult, itemId: Long, to: Location, done: (MoveResult.Moved) -> AdjustDone) {
        when (result) {
            is MoveResult.Moved -> {
                val current = kitchenState.state.value
                justMoved.value = justMoved.value.let { if (it.state === current) it.copy(itemIds = it.itemIds + itemId) else JustMoved(current, setOf(itemId)) }
                _messages.send(DigestMessage.Done(done(result)))
            }
            // No shelf life for it there: ask for a use-by, then move again.
            is MoveResult.NeedsUseBy -> openPicker(itemId, to, loaded()?.today ?: return)
            // Moves are whole or in the base unit, which always converts.
            is MoveResult.NeedsConversion -> _messages.send(DigestMessage.SaveFailed)
            MoveResult.ItemNotFound -> _messages.send(DigestMessage.ItemGone)
        }
    }

    // ---- The use-by picker -------------------------------------------------------------------------

    /** The use-by picked: moves the item again with it. */
    fun onUseByPicked(date: LocalDate) {
        val loaded = loaded() ?: return
        val request = loaded.useByPicker ?: return
        onUseByDismiss()
        when (request.to) {
            Location.FREEZER -> loaded.useSoon.firstOrNull { it.itemId == request.itemId }?.let { freeze(it, date) }
            else -> loaded.thaw.firstOrNull { it.itemId == request.itemId }?.let { thaw(it, date) }
        }
    }

    fun onUseByDismiss() {
        savedStateHandle[KEY_PICKER_ID] = null
        savedStateHandle[KEY_PICKER_TO] = null
        savedStateHandle[KEY_PICKER_INITIAL] = null
    }

    private fun openPicker(itemId: Long, to: Location, initial: LocalDate) {
        savedStateHandle[KEY_PICKER_INITIAL] = initial.toEpochDay()
        savedStateHandle[KEY_PICKER_TO] = to.name
        savedStateHandle[KEY_PICKER_ID] = itemId
    }

    // ---- Undo --------------------------------------------------------------------------------------

    /** Offers [action] for undo, once the screen has worded it. */
    fun onUndoable(action: UndoableAction) = offerUndo(action)

    /** Undoes [actionId]; says so when it can't. */
    fun onUndo(actionId: String) {
        offerUndo(null)
        justMoved.value = JustMoved(null, emptySet())
        viewModelScope.launch {
            inventory.undoOrProblem(actionId)?.let { _messages.send(DigestMessage.UndoFailed(it)) }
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

    private fun write(block: suspend () -> Unit) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                block()
            } catch (e: SQLiteException) {
                _messages.send(DigestMessage.SaveFailed)
            } finally {
                busy.value = false
            }
        }
    }

    /** [itemIds] moved while the kitchen state was [state]. */
    private data class JustMoved(val state: KitchenState?, val itemIds: Set<Long>)

    internal companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L

        const val KEY_PICKER_ID = "digest_picker_id"
        const val KEY_PICKER_TO = "digest_picker_to"
        const val KEY_PICKER_INITIAL = "digest_picker_initial"
        const val KEY_UNDO_MESSAGE = "digest_undo_message"
        const val KEY_UNDO_ACTION_ID = "digest_undo_action_id"
    }
}

/** Amounts this small are floating-point dust. */
private const val EPSILON = 1e-9

/** This kitchen's digest as the screen lists it; empty sections when there's nothing to report. */
internal fun KitchenState.toDigestState(): DigestUiState.Loaded {
    val digest = DigestBuilder.build(snapshot, simulation) ?: return DigestUiState.Loaded(today)
    return DigestUiState.Loaded(
        today = today,
        tonight = digest.tonight?.let(::tonightRow),
        useSoon = digest.useSoon.map { item ->
            DigestUseSoonRow(
                itemId = item.itemId,
                name = item.name,
                isLeftover = item.kind == InventoryKind.LEFTOVER,
                isPrepared = item.kind == InventoryKind.PREPARED,
                location = item.location,
                useBy = UseByDisplay(UseByStatus.USE_SOON, checkNotNull(UseByLabel.of(item.useBy, today))),
                ingredientId = item.ingredientId.takeIf { item.kind == InventoryKind.INGREDIENT },
            )
        },
        thaw = thawRows(digest),
        marinades = digest.marinades.map { marinadeRow(it, digest.date) },
    )
}

private fun KitchenState.marinadeRow(marinade: DigestMarinade, today: LocalDate): DigestMarinadeRow {
    val line = marinade.line(today)
    // The meal is minHours after the latest start; the earliest start is maxHours before it.
    val notBefore = marinade.marinateMaxHours?.let { max ->
        marinade.startAt.plusMinutes(((marinade.marinateMinHours - max) * 60).roundToLong())
    }?.takeIf { it.atZone(snapshot.zone).toInstant().isAfter(snapshot.now) }
    return DigestMarinadeRow(
        recipeId = marinade.recipeId,
        mealId = marinade.forMeal.mealId,
        name = marinade.name,
        start = line.start,
        notBefore = notBefore?.toLocalTime(),
        minHours = marinateHoursText(marinade.marinateMinHours),
        maxHours = marinade.marinateMaxHours?.let(::marinateHoursText),
        mealDay = line.mealDay,
        mealType = line.mealType,
        dish = line.dish,
    )
}

private fun tonightRow(meal: DigestMeal): DigestTonightRow? {
    val named = namingDishes(meal.dishes)
    if (named.isEmpty()) return null
    return DigestTonightRow(
        mealId = meal.mealId,
        dishes = named.map { it.recipeName },
        leftovers = meal.kind == SlotKind.LEFTOVERS,
        recipeId = mainDish(meal)?.recipeId,
    )
}

/** One row per freezer item: two meals tomorrow needing the same item share a row and one Thawed. */
private fun KitchenState.thawRows(digest: Digest): List<DigestThawRow> {
    val itemsById = snapshot.inventory.associateBy { it.id }
    return digest.thaw.groupBy { it.itemId }.map { (itemId, entries) ->
        val first = entries.first()
        val meals = entries.map { DigestThawMeal(it.forMeal.mealType, mainDish(it.forMeal)?.recipeName ?: it.name) }.distinct()
        val have = itemsById[itemId]?.amount
        when (first) {
            is DigestThaw.Ingredient -> {
                val needed = entries.sumOf { (it as DigestThaw.Ingredient).amount }
                // A level item (no amount) only moves whole.
                val part = have != null && needed < have - EPSILON
                val eachName = snapshot.ingredient(first.ingredientId)?.eachUnitName
                DigestThawRow(
                    itemId = itemId,
                    name = first.name,
                    amount = have?.let { formatAmount(needed, first.baseUnit, eachName) },
                    portions = null,
                    forMeals = meals,
                    moveAmount = needed.takeIf { part },
                    moveUnit = first.baseUnit.unit.takeIf { part },
                    amountNamesItem = first.baseUnit == BaseUnit.EACH && eachName != null &&
                        UnitNames.normalise(eachName) == UnitNames.normalise(first.name),
                )
            }
            is DigestThaw.Leftover -> {
                val needed = entries.sumOf { (it as DigestThaw.Leftover).portions }
                val part = have != null && needed < have - EPSILON
                DigestThawRow(
                    itemId = itemId,
                    name = first.name,
                    amount = null,
                    portions = UnitFormatter.format(needed, null),
                    forMeals = meals,
                    moveAmount = needed.takeIf { part },
                    moveUnit = null,
                )
            }
            // Level-tracked: only moves whole.
            is DigestThaw.Prepared -> DigestThawRow(
                itemId = itemId,
                name = first.name,
                amount = null,
                portions = null,
                forMeals = meals,
                moveAmount = null,
                moveUnit = null,
                isPrepared = true,
            )
        }
    }
}

/** The unit an amount in this base unit is moved in: grams, millilitres, or a plain count. */
private val BaseUnit.unit: String?
    get() = when (this) {
        BaseUnit.GRAM -> "g"
        BaseUnit.MILLILITRE -> "ml"
        BaseUnit.EACH -> null
    }
