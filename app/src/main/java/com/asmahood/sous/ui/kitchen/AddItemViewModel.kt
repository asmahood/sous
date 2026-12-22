package com.asmahood.sous.ui.kitchen

import android.database.sqlite.SQLiteException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.data.inventory.AddItemResult
import com.asmahood.sous.data.inventory.AddProblem
import com.asmahood.sous.data.inventory.AddQuantity
import com.asmahood.sous.data.inventory.InventoryAdd
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.shelflife.OpenedEstimate
import com.asmahood.sous.engine.shelflife.ShelfLife
import com.asmahood.sous.engine.shelflife.UseByEstimate
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * Adds one item to the kitchen (#18): pick an ingredient (or add a new one), then its amount and
 * unit or its level, whether it's already opened, and where it's kept.
 *
 * - The location starts at the ingredient's usual one. Ticking Already opened moves it to where
 *   the ingredient goes once opened (an opened jar → the fridge) and unticking moves it back,
 *   until the user picks a location themselves.
 * - The use-by starts at the estimate [InventoryRepository.addItem] would make (#385); the user can
 *   pick another date, saved as set by them, or reset it to the estimate. Where the ingredient
 *   isn't usually kept there's no estimate, so the form asks for a use-by date (or another
 *   location) before it can save, as [InventoryRepository.addItems] would.
 * - Save adds the item through [InventoryRepository.addItem], which sets its use-by.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AddItemViewModel @Inject constructor(
    private val catalog: CatalogRepository,
    private val inventory: InventoryRepository,
    private val clock: Clock,
) : ViewModel() {

    /** Compose state, so text fields update synchronously while typing. */
    var uiState by mutableStateOf(AddItemUiState())
        private set

    private val query = MutableStateFlow("")
    private var pickJob: Job? = null

    private val _messages = Channel<AddItemMessage>(Channel.BUFFERED)

    /** One-off messages for a snackbar. */
    val messages: Flow<AddItemMessage> = _messages.receiveAsFlow()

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

    // ---- Ingredient ----------------------------------------------------------------------------

    fun onQueryChange(text: String) {
        uiState = uiState.copy(query = text)
        query.value = text
    }

    /** Picks the ingredient with [ingredientId] from the search results. */
    fun onPick(ingredientId: Long) = pick(ingredientId)

    /** New ingredient returned [ingredientId]: picks it. */
    fun onNewIngredient(ingredientId: Long) = pick(ingredientId)

    /** Back to the search to pick another ingredient; the form stays until one is picked. */
    fun onChangeIngredient() {
        uiState = uiState.copy(searching = true)
    }

    /** Leaves the search for the ingredient already picked, if there is one. */
    fun onCancelSearch() {
        if (uiState.picked != null) uiState = uiState.copy(searching = false)
    }

    private fun pick(ingredientId: Long) {
        pickJob?.cancel()
        pickJob = viewModelScope.launch {
            val detail = catalog.observeIngredient(ingredientId).first()
            if (detail == null) {
                _messages.send(AddItemMessage.INGREDIENT_GONE)
                return@launch
            }
            val picked = detail.toPicked()
            val ingredient = picked.ingredient
            uiState = withUseByEstimate(
                uiState.copy(
                    searching = false,
                    picked = picked,
                    amount = "",
                    unit = picked.units.firstOrNull(),
                    conversionFailed = false,
                    unconvertibleUnit = null,
                    level = Level.FULL,
                    alreadyOpened = false,
                    location = ingredient.usualLocation,
                    locationChosen = false,
                    useBy = null,
                ),
            )
        }
    }

    // ---- Form ----------------------------------------------------------------------------------

    fun onAmountChange(text: String) {
        uiState = uiState.copy(amount = text.filter { it.isDigit() || it == '.' || it == ',' }.take(MAX_AMOUNT_LENGTH))
    }

    fun onUnitChange(unit: String?) {
        uiState = uiState.copy(unit = unit, conversionFailed = false, unconvertibleUnit = null)
    }

    fun onLevelChange(level: Level) {
        uiState = uiState.copy(level = level)
    }

    fun onAlreadyOpenedChange(opened: Boolean) {
        val state = uiState
        val ingredient = state.picked?.ingredient ?: return
        val location = when {
            state.locationChosen -> state.location
            opened -> ingredient.openedLocation ?: ingredient.usualLocation
            else -> ingredient.usualLocation
        }
        uiState = withUseByEstimate(
            state.copy(alreadyOpened = opened, location = location, useBy = state.useBy.takeIf { location == state.location }),
        )
    }

    fun onLocationChange(location: Location) {
        val state = uiState
        if (location == state.location) {
            uiState = state.copy(locationChosen = true)
            return
        }
        uiState = withUseByEstimate(state.copy(location = location, locationChosen = true, useBy = null))
    }

    fun onUseByChange(date: LocalDate) {
        uiState = uiState.copy(useBy = date)
    }

    /** Drops the picked use-by: the estimate is used again. */
    fun onResetUseBy() {
        uiState = uiState.copy(useBy = null)
    }

    /** The earliest use-by the date picker offers. */
    fun today(): LocalDate = LocalDate.now(clock)

    /**
     * [state] with the use-by estimate worked out the way the repository does: an already-opened
     * add takes the after-opening use-by wherever it is (never later than the unopened one);
     * otherwise the shelf life at the location, which may never expire or not be known there
     * ([AddItemUiState.needsUseBy]).
     */
    private fun withUseByEstimate(state: AddItemUiState): AddItemUiState {
        val ingredient = state.picked?.ingredient
            ?: return state.copy(needsUseBy = false, estimatedUseBy = null, neverExpires = false)
        val today = today()
        val estimate = ShelfLife.onAdd(ingredient, state.location, today)
        val unopened = (estimate as? UseByEstimate.UseBy)?.date
        val opened = if (state.alreadyOpened && state.picked.canOpen) {
            ShelfLife.onOpen(ingredient, state.location, today, currentUseBy = unopened) as? OpenedEstimate.Opened
        } else {
            null
        }
        return state.copy(
            needsUseBy = opened == null && estimate is UseByEstimate.NotUsuallyStoredHere,
            estimatedUseBy = opened?.useBy ?: unopened,
            neverExpires = opened == null && estimate == UseByEstimate.NeverExpires,
        )
    }

    // ---- Save ----------------------------------------------------------------------------------

    fun save() {
        val state = uiState
        if (!state.canSave) return
        val picked = checkNotNull(state.picked)
        val quantity = if (picked.isExact) {
            AddQuantity.Exact(checkNotNull(parseAmount(state.amount)), state.unit)
        } else {
            AddQuantity.AtLevel(state.level)
        }
        val add = InventoryAdd(
            ingredientId = picked.ingredient.id,
            location = state.location,
            quantity = quantity,
            alreadyOpened = state.alreadyOpened && picked.canOpen,
            useBy = state.useBy,
        )
        uiState = state.copy(isSaving = true)
        viewModelScope.launch {
            try {
                when (val result = inventory.addItem(add)) {
                    is AddItemResult.Added -> uiState = uiState.copy(saved = true)
                    is AddItemResult.Invalid -> onProblem(result.problem, state)
                }
            } catch (e: SQLiteException) {
                // Nothing was saved; the form stays as entered so the user can try again.
                _messages.send(AddItemMessage.SAVE_FAILED)
            } finally {
                uiState = uiState.copy(isSaving = false)
            }
        }
    }

    private suspend fun onProblem(problem: AddProblem, sent: AddItemUiState) {
        when (problem) {
            is AddProblem.NeedsUseBy -> uiState = uiState.copy(needsUseBy = true, useBy = null, estimatedUseBy = null, neverExpires = false)
            is AddProblem.NeedsConversion -> {
                // The ingredient's units changed since it was picked: offer the ones it has now.
                val detail = catalog.observeIngredient(checkNotNull(sent.picked).ingredient.id).first()
                if (detail == null) {
                    ingredientGone()
                    return
                }
                val picked = detail.toPicked()
                uiState = uiState.copy(
                    picked = picked,
                    unit = picked.units.firstOrNull(),
                    conversionFailed = true,
                    unconvertibleUnit = sent.unit,
                )
            }
            AddProblem.IngredientNotFound -> ingredientGone()
        }
    }

    private suspend fun ingredientGone() {
        uiState = uiState.copy(
            picked = null,
            searching = true,
            needsUseBy = false,
            useBy = null,
            estimatedUseBy = null,
            neverExpires = false,
        )
        _messages.send(AddItemMessage.INGREDIENT_GONE)
    }

    private fun IngredientDetail.toPicked() = AddItemIngredient(
        ingredient = ingredient,
        categoryName = category.name,
        units = addItemUnits(ingredient, units),
    )

    private companion object {
        const val MAX_AMOUNT_LENGTH = 9
    }
}
