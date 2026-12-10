package com.asmahood.sous.ui.grocery

import android.database.sqlite.SQLiteException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.grocery.GroceryRepository
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.engine.grocery.GroceryList
import com.asmahood.sous.engine.grocery.GroceryListItem
import com.asmahood.sous.engine.model.GroceryManualItem
import com.asmahood.sous.ui.components.UndoableAction
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The Grocery tab's list (#25, #27, #28 AC1): rows by category from [GroceryRepository.list],
 * ticked into the cart with one tap, an optional amount bought, edits to the items the user
 * added (#26 AC3), and removal with undo.
 *
 * Removing a row dismisses its auto item (it stays hidden until the need changes, #25 AC6)
 * and removes the user's items for it. Undo shows the auto item again and adds the user's
 * items back with the same details. The undo is held in memory only.
 */
@HiltViewModel
class GroceryViewModel @Inject constructor(
    private val grocery: GroceryRepository,
    recipes: RecipeRepository,
    kitchen: KitchenStateRepository,
    dayTicker: DayTicker,
) : ViewModel() {

    private val expanded = MutableStateFlow<Set<String>>(emptySet())

    private val recipeNames = recipes.observeRecipeSummaries()
        .map { list -> list.associate { it.id to it.name } }
        .onStart { emit(emptyMap()) }

    private val units = kitchen.state
        .map { state -> state?.snapshot?.ingredientUnits.orEmpty().groupBy { it.ingredientId } }
        .distinctUntilChanged()

    /** The latest list, to find what a row removes. */
    private var latest: GroceryList? = null

    val uiState: StateFlow<GroceryUiState> =
        combine(grocery.list, expanded, recipeNames, units, dayTicker.days()) { list, open, names, unitMap, today ->
            latest = list
            if (list == null) {
                GroceryUiState(isLoaded = false, today = today)
            } else {
                val (sections, inCart) = groceryState(list, open, names, unitMap)
                GroceryUiState(isLoaded = true, today = today, sections = sections, inCart = inCart)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), GroceryUiState())

    private val _messages = Channel<GroceryMessage>(Channel.BUFFERED)

    /** One-off messages for a snackbar. */
    val messages: Flow<GroceryMessage> = _messages.receiveAsFlow()

    /** The removal offered for undo, until its snackbar goes. */
    var undoAction by mutableStateOf<UndoableAction?>(null)
        private set

    private var pendingUndo: Pair<String, PendingUndo>? = null

    private class PendingUndo(val dismissedIngredientId: Long?, val removed: List<GroceryManualItem>)

    /** Ticks [row] into the cart with no amount (#28 AC1). */
    fun onTick(row: GroceryRow) = tick(row, null, null)

    /** Ticks [row] (again) with [amount] [unit] bought; an in-cart row keeps its place. */
    fun onSetAmountBought(row: GroceryRow, amount: Double, unit: String?) = tick(row, amount, unit)

    /** Takes [row] out of the cart, back to the list. */
    fun onUntick(row: GroceryRow) {
        viewModelScope.launch {
            when (val target = row.target) {
                is GroceryTarget.Ingredient -> grocery.untickIngredient(target.ingredientId)
                is GroceryTarget.Text -> grocery.untickManualItem(target.manualItemId)
            }
        }
    }

    /**
     * Saves [edits] to the items the user added (#26 AC3). Each is its own write; one that fails
     * (the item went, or the database refused) says so and the rest still save.
     */
    fun onEdit(edits: List<ManualItemEdit>) {
        viewModelScope.launch {
            var failed = false
            for (edit in edits) {
                try {
                    grocery.updateManualItem(edit.manualItemId, edit.amount, edit.unit, edit.note, edit.text)
                } catch (e: SQLiteException) {
                    failed = true
                } catch (e: IllegalArgumentException) {
                    failed = true
                }
            }
            if (failed) _messages.send(GroceryMessage.EDIT_FAILED)
        }
    }

    /** Shows or hides every meal [key]'s row is for. */
    fun onToggleMeals(key: String) {
        expanded.update { if (key in it) it - key else it + key }
    }

    /**
     * Buys [ingredientId] for planned meal [mealId] instead of the substitute that covers it
     * ([buy]), or goes back to the substitute (#25 AC4). The list follows by itself.
     */
    fun onSetBuyOriginal(mealId: Long, ingredientId: Long, buy: Boolean) {
        viewModelScope.launch {
            try {
                grocery.setBuyOriginal(mealId, ingredientId, buy)
            } catch (e: SQLiteException) {
                // The meal went meanwhile: the list drops its line by itself.
            }
        }
    }

    /** Dismisses [row]'s auto item and removes the user's items for it, offering undo. */
    fun onRemove(row: GroceryRow) {
        val item = latest?.let { list -> (list.groups.flatMap { it.items } + list.inCart).firstOrNull { it.key == row.key } } ?: return
        viewModelScope.launch {
            val undo = when (item) {
                is GroceryListItem.IngredientItem -> {
                    if (item.inCart) grocery.untickIngredient(item.ingredient.id)
                    item.auto?.let { grocery.dismiss(it) }
                    item.manualItems.forEach { grocery.removeManualItem(it.id) }
                    PendingUndo(item.auto?.ingredient?.id, item.manualItems)
                }
                is GroceryListItem.TextItem -> {
                    grocery.removeManualItem(item.manualItem.id)
                    PendingUndo(null, listOf(item.manualItem))
                }
            }
            if (undo.dismissedIngredientId == null && undo.removed.isEmpty()) return@launch
            val id = UUID.randomUUID().toString()
            pendingUndo = id to undo
            undoAction = UndoableAction(row.name, id)
        }
    }

    /** Puts back what removal [actionId] took off the list. */
    fun onUndo(actionId: String) {
        val (id, undo) = pendingUndo ?: return
        if (id != actionId) return
        clearUndo()
        viewModelScope.launch {
            undo.dismissedIngredientId?.let { grocery.undoDismiss(it) }
            undo.removed.forEach { m ->
                val ingredientId = m.ingredientId
                if (ingredientId != null) {
                    grocery.addIngredientItem(ingredientId, m.amount, m.unit, m.note, m.recipeId)
                } else {
                    grocery.addTextItem(m.text.orEmpty(), m.amount, m.unit, m.note)
                }
            }
        }
    }

    /** The Undo snackbar has gone. */
    fun onUndoDismissed() = clearUndo()

    private fun clearUndo() {
        pendingUndo = null
        undoAction = null
    }

    private fun tick(row: GroceryRow, amount: Double?, unit: String?) {
        viewModelScope.launch {
            when (val target = row.target) {
                is GroceryTarget.Ingredient -> grocery.tickIngredient(target.ingredientId, amount, unit)
                is GroceryTarget.Text -> grocery.tickManualItem(target.manualItemId, amount, unit)
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

/** One-off messages the Grocery tab shows as a snackbar. */
enum class GroceryMessage {
    /** An edit couldn't be saved. */
    EDIT_FAILED,
}
