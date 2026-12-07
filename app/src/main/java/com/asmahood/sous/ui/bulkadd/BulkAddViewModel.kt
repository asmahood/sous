package com.asmahood.sous.ui.bulkadd

import android.database.sqlite.SQLiteException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.data.inventory.AddItemsResult
import com.asmahood.sous.data.inventory.AddQuantity
import com.asmahood.sous.data.inventory.InventoryAdd
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.ui.catalog.toFilter
import com.asmahood.sous.ui.kitchen.baseUnitName
import com.asmahood.sous.ui.kitchen.formatAmount
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Bulk add (#19): browse the catalog by category or search it, and tick many ingredients at once.
 *
 * - A ticked level ingredient is added as Full; a ticked exact ingredient gets an amount in its
 *   base unit, starting at one step and changed a step at a time ([stepFor]).
 * - Starter staples ticks the [STARTER_STAPLE_SEED_KEYS] in the catalog that aren't ticked yet.
 * - Ticks are kept across search, filters, rotation and process death.
 * - [add] saves every [picks] at its ingredient's usual location in one
 *   [InventoryRepository.addItems]; a review step can sit between [picks] and the save.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BulkAddViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val catalog: CatalogRepository,
    private val inventory: InventoryRepository,
) : ViewModel() {

    /** The search field's text, as Compose state so the field updates synchronously while typing. */
    var query by mutableStateOf("")
        private set

    private val queryFlow = MutableStateFlow("")
    private val selectedCategoryId = MutableStateFlow<Long?>(null)

    /** Ticked ingredient ids to their amount in the base unit (unused for level ingredients), in tick order. */
    private val ticks = MutableStateFlow(restoreTicks())

    private val saving = MutableStateFlow(SaveState())

    /** The catalog, kept up to date for looking up ticked ingredients; null until it loads. */
    private val catalogState: StateFlow<List<CategoryWithIngredients>?> =
        catalog.observeCatalog().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val latestCatalog: List<CategoryWithIngredients> get() = catalogState.value.orEmpty()

    private val _messages = Channel<BulkAddMessage>(Channel.BUFFERED)

    /** One-off messages for a snackbar. */
    val messages: Flow<BulkAddMessage> = _messages.receiveAsFlow()

    /** Search matches for the trimmed query, paired with it; null when the query is blank. */
    private val searchResults = queryFlow
        .map { it.trim() }
        .distinctUntilChanged()
        .flatMapLatest { q -> if (q.isEmpty()) flowOf(null) else catalog.search(q).map { q to it } }

    val uiState: StateFlow<BulkAddUiState> = combine(
        combine(catalogState.filterNotNull(), catalog.observeAliases(), ::Pair),
        selectedCategoryId,
        searchResults,
        ticks,
        saving,
    ) { (groups, aliases), categoryId, search, ticked, save ->
        fun Ingredient.row() = BulkAddRow(id, name, aliases[id].orEmpty(), ticked[id]?.let { tickFor(this, it) })

        val inCatalog = groups.flatMap { it.ingredients }.filter { it.id in ticked }
        val content = if (search == null) {
            BulkAddContent.Browse(
                groups
                    .filter { categoryId == null || it.category.id == categoryId }
                    .filter { it.ingredients.isNotEmpty() }
                    .map { group ->
                        BulkAddSection(
                            categoryId = group.category.id,
                            categoryName = group.category.name,
                            tickedCount = group.ingredients.count { it.id in ticked },
                            rows = group.ingredients.map { it.row() },
                        )
                    },
            )
        } else {
            val (q, matches) = search
            BulkAddContent.Results(q, matches.filter { categoryId == null || it.categoryId == categoryId }.map { it.row() })
        }
        BulkAddUiState(
            isLoaded = true,
            categories = groups.map { it.category.toFilter() },
            selectedCategoryId = categoryId,
            content = content,
            tickedCount = inCatalog.size,
            isSaving = save.isSaving,
            savedCount = save.savedCount,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), BulkAddUiState())

    fun onQueryChange(text: String) {
        query = text
        queryFlow.value = text
    }

    /** Selects [categoryId]'s filter chip, or clears the filter when it is already selected or null. */
    fun onCategorySelected(categoryId: Long?) {
        selectedCategoryId.value = if (categoryId == selectedCategoryId.value) null else categoryId
    }

    /** Ticks the ingredient with [ingredientId], or unticks it if it is ticked. */
    fun onToggle(ingredientId: Long) {
        val ingredient = ingredient(ingredientId) ?: return
        setTicks { if (ingredientId in it) it - ingredientId else it + (ingredientId to stepFor(ingredient)) }
    }

    /** One step more of a ticked exact ingredient. */
    fun onIncrease(ingredientId: Long) {
        val ingredient = ingredient(ingredientId) ?: return
        setTicks { ticked ->
            val amount = ticked[ingredientId] ?: return@setTicks ticked
            ticked + (ingredientId to amount + stepFor(ingredient))
        }
    }

    /** One step less of a ticked exact ingredient, never below one step. */
    fun onDecrease(ingredientId: Long) {
        val ingredient = ingredient(ingredientId) ?: return
        setTicks { ticked ->
            val amount = ticked[ingredientId] ?: return@setTicks ticked
            val step = stepFor(ingredient)
            ticked + (ingredientId to (amount - step).coerceAtLeast(step))
        }
    }

    /** Ticks the starter staples in the catalog that aren't ticked yet, keeping existing ticks. */
    fun onStarterStaples() {
        val bySeedKey = latestCatalog.flatMap { it.ingredients }.filter { it.seedKey != null }.associateBy { it.seedKey }
        val staples = STARTER_STAPLE_SEED_KEYS.mapNotNull { bySeedKey[it] }
        val new = staples.filter { it.id !in ticks.value }
        setTicks { ticked -> ticked + new.map { it.id to stepFor(it) } }
        _messages.trySend(BulkAddMessage.StaplesTicked(new.size))
    }

    /**
     * The ticked ingredients still in the catalog, in catalog order (category, then name), with
     * what to add of each.
     */
    fun picks(): List<BulkAddPick> {
        val ticked = ticks.value
        return latestCatalog.flatMap { it.ingredients }.filter { it.id in ticked }.map { ingredient ->
            val quantity = when (ingredient.trackingMode) {
                TrackingMode.LEVEL -> AddQuantity.AtLevel(Level.FULL)
                TrackingMode.EXACT -> AddQuantity.Exact(ticked.getValue(ingredient.id), baseUnitName(ingredient))
            }
            BulkAddPick(ingredient.id, quantity)
        }
    }

    /**
     * Adds every pick at its ingredient's usual location, all or nothing. On success the state's
     * [BulkAddUiState.savedCount] is set; otherwise a message says why and the ticks stay.
     */
    fun add() {
        val save = saving.value
        if (save.isSaving || save.savedCount != null) return
        val picks = picks()
        if (picks.isEmpty()) return
        val ingredients = latestCatalog.flatMap { it.ingredients }.associateBy { it.id }
        val adds = picks.map { pick ->
            InventoryAdd(pick.ingredientId, ingredients.getValue(pick.ingredientId).usualLocation, pick.quantity)
        }
        saving.value = SaveState(isSaving = true)
        viewModelScope.launch {
            try {
                when (val result = inventory.addItems(adds)) {
                    is AddItemsResult.Added -> {
                        saving.value = SaveState(savedCount = result.outcomes.size)
                        return@launch
                    }
                    is AddItemsResult.Invalid -> {
                        val names = result.problems.keys.sorted().map { ingredients.getValue(adds[it].ingredientId).name }
                        _messages.send(BulkAddMessage.CantAdd(names))
                    }
                }
            } catch (e: SQLiteException) {
                _messages.send(BulkAddMessage.SaveFailed)
            }
            saving.value = SaveState()
        }
    }

    private fun ingredient(id: Long): Ingredient? =
        latestCatalog.firstNotNullOfOrNull { group -> group.ingredients.find { it.id == id } }

    private fun tickFor(ingredient: Ingredient, amount: Double): BulkAddTick = when (ingredient.trackingMode) {
        TrackingMode.LEVEL -> BulkAddTick.Full
        TrackingMode.EXACT -> BulkAddTick.Amount(
            text = formatAmount(amount, ingredient.baseUnit, baseUnitName(ingredient)),
            canDecrease = amount > stepFor(ingredient),
        )
    }

    private fun setTicks(change: (Map<Long, Double>) -> Map<Long, Double>) {
        ticks.update(change)
        val ticked = ticks.value
        savedStateHandle[KEY_IDS] = ticked.keys.toLongArray()
        savedStateHandle[KEY_AMOUNTS] = ticked.values.toDoubleArray()
    }

    private fun restoreTicks(): Map<Long, Double> {
        val ids = savedStateHandle.get<LongArray>(KEY_IDS) ?: return emptyMap()
        val amounts = savedStateHandle.get<DoubleArray>(KEY_AMOUNTS) ?: return emptyMap()
        return ids.zip(amounts.toList()).toMap()
    }

    private data class SaveState(val isSaving: Boolean = false, val savedCount: Int? = null)

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L
        private const val KEY_IDS = "bulk_add_ticked_ids"
        private const val KEY_AMOUNTS = "bulk_add_ticked_amounts"

        /** The stepper's step and starting amount: 1 of a counted ingredient, 100 g or 100 ml. */
        internal fun stepFor(ingredient: Ingredient): Double = when (ingredient.baseUnit) {
            BaseUnit.EACH -> 1.0
            BaseUnit.GRAM, BaseUnit.MILLILITRE -> 100.0
        }
    }
}
