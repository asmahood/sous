package com.asmahood.sous.ui.grocery

import android.database.sqlite.SQLiteException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.grocery.GroceryRepository
import com.asmahood.sous.engine.grocery.GroceryListItem
import com.asmahood.sous.engine.model.GroceryManualItem
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import com.asmahood.sous.ui.kitchen.addItemUnits
import com.asmahood.sous.ui.kitchen.parseAmount
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * Adds things to the grocery list by hand (#26 AC1-AC2): search the catalog (or add a new
 * ingredient) or take the search text as a plain text item, then an optional amount, unit and note.
 *
 * - An ingredient the user already put on the list themselves (not for a recipe) isn't added
 *   twice: its item opens with what it has and saving updates it.
 * - After a save the screen goes back to an empty search for the next item, and says what was
 *   added.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class GroceryAddItemViewModel @Inject constructor(
    private val catalog: CatalogRepository,
    private val grocery: GroceryRepository,
) : ViewModel() {

    /** Compose state, so text fields update synchronously while typing. */
    var uiState by mutableStateOf(GroceryAddItemUiState())
        private set

    private val query = MutableStateFlow("")
    private var pickJob: Job? = null

    private val _messages = Channel<GroceryAddItemMessage>(Channel.BUFFERED)

    /** One-off messages for a snackbar. */
    val messages: Flow<GroceryAddItemMessage> = _messages.receiveAsFlow()

    init {
        viewModelScope.launch {
            val searches = query.map { it.trim() }.distinctUntilChanged().flatMapLatest { q ->
                if (q.isEmpty()) flowOf(emptyList()) else catalog.search(q)
            }
            combine(searches, catalog.observeAliases(), catalog.observeCatalog()) { matches, aliases, groups ->
                val categories = groups.associate { it.category.id to it.category.name }
                matches.map {
                    IngredientPickerRow(
                        id = it.id,
                        name = it.name,
                        aliases = aliases[it.id].orEmpty(),
                        detail = categories[it.categoryId],
                    )
                }
            }.collect { uiState = uiState.copy(results = it) }
        }
    }

    // ---- Search --------------------------------------------------------------------------------

    fun onQueryChange(text: String) {
        uiState = uiState.copy(query = text)
        query.value = text
    }

    /** Picks catalog ingredient [ingredientId] from the results. */
    fun onPick(ingredientId: Long) = pick(ingredientId)

    /** New ingredient returned [ingredientId]: picks it. */
    fun onNewIngredient(ingredientId: Long) = pick(ingredientId)

    /** Takes the search text as a plain text item. */
    fun onPickText() {
        val text = uiState.query.trim()
        if (text.isEmpty()) return
        pickJob?.cancel()
        uiState = uiState.copy(
            searching = false,
            picked = GroceryAddPick.Text,
            text = text,
            amount = "",
            unit = null,
            note = "",
        )
    }

    /** Back to the search to pick something else; the details stay until something is picked. */
    fun onChangePick() {
        uiState = uiState.copy(searching = true)
    }

    /** Leaves the search for what was already picked, if anything. */
    fun onCancelSearch() {
        if (uiState.picked != null) uiState = uiState.copy(searching = false)
    }

    private fun pick(ingredientId: Long) {
        pickJob?.cancel()
        pickJob = viewModelScope.launch {
            val detail = catalog.observeIngredient(ingredientId).first()
            if (detail == null) {
                _messages.send(GroceryAddItemMessage.IngredientGone)
                return@launch
            }
            val own = ownItem(ingredientId)
            val units = unitChoicesWith(addItemUnits(detail.ingredient, detail.units), own?.unit)
            uiState = uiState.copy(
                searching = false,
                picked = GroceryAddPick.Ingredient(detail.ingredient, detail.category.name, units, own?.id),
                text = "",
                amount = amountFieldText(own?.amount),
                unit = if (own?.amount != null) own.unit else units.firstOrNull(),
                note = own?.note.orEmpty(),
            )
        }
    }

    /** The user's own item for [ingredientId] on the list (still to buy or in the cart), if any. */
    private suspend fun ownItem(ingredientId: Long): GroceryManualItem? {
        val list = grocery.list.filterNotNull().first()
        return (list.groups.flatMap { it.items } + list.inCart)
            .filterIsInstance<GroceryListItem.IngredientItem>()
            .firstOrNull { it.ingredient.id == ingredientId }
            ?.manualItems
            ?.firstOrNull { it.recipeId == null }
    }

    // ---- Details -------------------------------------------------------------------------------

    fun onTextChange(text: String) {
        uiState = uiState.copy(text = text.take(MAX_TEXT_LENGTH))
    }

    fun onAmountChange(text: String) {
        uiState = uiState.copy(amount = text.filter { it.isDigit() || it == '.' || it == ',' }.take(MAX_AMOUNT_LENGTH))
    }

    fun onUnitChange(unit: String?) {
        uiState = uiState.copy(unit = unit)
    }

    fun onNoteChange(text: String) {
        uiState = uiState.copy(note = text.take(MAX_TEXT_LENGTH))
    }

    // ---- Save ----------------------------------------------------------------------------------

    fun save() {
        val state = uiState
        if (!state.canSave) return
        val picked = checkNotNull(state.picked)
        val amount = parseAmount(state.amount)
        val unit = state.unit?.trim()?.ifEmpty { null }?.takeIf { amount != null }
        val note = state.note.trim().ifEmpty { null }
        uiState = state.copy(isSaving = true)
        viewModelScope.launch {
            try {
                val message = when (picked) {
                    is GroceryAddPick.Ingredient -> {
                        val name = picked.ingredient.name
                        if (picked.ownItemId != null) {
                            grocery.updateManualItem(picked.ownItemId, amount, unit, note)
                            GroceryAddItemMessage.Updated(name)
                        } else {
                            grocery.addIngredientItem(picked.ingredient.id, amount, unit, note)
                            GroceryAddItemMessage.Added(name)
                        }
                    }
                    GroceryAddPick.Text -> {
                        val text = state.text.trim()
                        grocery.addTextItem(text, amount, unit, note)
                        GroceryAddItemMessage.Added(text)
                    }
                }
                // Ready for the next item.
                query.value = ""
                uiState = GroceryAddItemUiState()
                _messages.send(message)
            } catch (e: SQLiteException) {
                // Nothing was saved (or the ingredient went); the form stays so the user can try again.
                uiState = uiState.copy(isSaving = false)
                _messages.send(GroceryAddItemMessage.SaveFailed)
            }
        }
    }

    private companion object {
        const val MAX_AMOUNT_LENGTH = 9
        const val MAX_TEXT_LENGTH = 200
    }
}
