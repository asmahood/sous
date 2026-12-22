package com.asmahood.sous.ui.bulkadd

import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.data.inventory.AddItemsResult
import com.asmahood.sous.data.inventory.AddProblem
import com.asmahood.sous.data.inventory.AddQuantity
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.setup.SetupRepository
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.ui.catalog.toFilter
import com.asmahood.sous.ui.kitchen.addItemUnits
import com.asmahood.sous.ui.kitchen.baseUnitName
import com.asmahood.sous.ui.kitchen.countedUnit
import com.asmahood.sous.ui.kitchen.formatAmount
import com.asmahood.sous.ui.kitchen.parseAmount
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import java.time.Clock
import java.time.LocalDate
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/**
 * Bulk add (#19), shared by its two screens (scoped to the bulk add navigation graph): browse the
 * catalog by category or search it and tick many ingredients at once, then review them and save
 * them all together.
 *
 * - A ticked level ingredient is added as Full; a ticked exact ingredient gets an amount in its
 *   base unit, starting at one step and changed a step at a time ([stepFor]).
 * - Starter staples ticks the [STARTER_STAPLE_SEED_KEYS] in the catalog that aren't ticked yet.
 * - Review lists every ticked ingredient at its usual location with its browse amount or Full,
 *   each editable ([ReviewEdit]); a location without a shelf life needs a use-by date. Remove
 *   unticks it. Going back to browse keeps ticks and edits; unticking forgets the edit, and the
 *   browse stepper replaces an edited amount.
 * - [saveAll] adds every row in one [InventoryRepository.addItems], use-by dates estimated as if
 *   bought today; problems land on their rows.
 * - Ticks and edits are kept across search, filters, rotation and process death.
 * - Opened from the first-launch welcome, the starter staples are ticked once the catalog has
 *   loaded (once: not again after rotation or process death), and a successful save completes setup.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BulkAddViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val catalog: CatalogRepository,
    private val inventory: InventoryRepository,
    private val setup: SetupRepository,
    private val clock: Clock,
) : ViewModel() {

    /** Opened from the first-launch welcome (the [com.asmahood.sous.ui.navigation.BulkAdd] route's argument). */
    private val firstLaunch: Boolean = savedStateHandle.get<Boolean>(KEY_FIRST_LAUNCH) ?: false

    /** The search field's text, as Compose state so the field updates synchronously while typing. */
    var query by mutableStateOf("")
        private set

    private val queryFlow = MutableStateFlow("")
    private val selectedCategoryId = MutableStateFlow<Long?>(null)

    /** Ticked ingredient ids to their amount in the base unit (unused for level ingredients), in tick order. */
    private val ticks = MutableStateFlow(restoreTicks())

    /** Review changes by ingredient id; only ticked ingredients have one. */
    private val edits = MutableStateFlow(restoreEdits())

    /** The review row showing its editor, if any. */
    private val expandedId = MutableStateFlow<Long?>(null)

    private val saving = MutableStateFlow(SaveState())

    /**
     * The catalog, kept up to date for looking up ticked ingredients; null until it loads.
     * Always-on-hand ingredients (water) are left out: there's nothing to add of them.
     */
    private val catalogState: StateFlow<List<CategoryWithIngredients>?> =
        catalog.observeCatalog()
            .map { groups -> groups.map { group -> group.copy(ingredients = group.ingredients.filterNot { it.alwaysOnHand }) } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val latestCatalog: List<CategoryWithIngredients> get() = catalogState.value.orEmpty()

    init {
        if (firstLaunch && savedStateHandle.get<Boolean>(KEY_STAPLES_PRETICKED) != true) {
            viewModelScope.launch {
                // On a fresh install the seed may still be merging; it lands in one transaction.
                catalogState.filterNotNull().first { groups -> groups.any { it.ingredients.isNotEmpty() } }
                tickStarterStaples()
                savedStateHandle[KEY_STAPLES_PRETICKED] = true
            }
        }
    }

    private val _messages = Channel<BulkAddMessage>(Channel.BUFFERED)

    /** One-off messages for browse's snackbar. */
    val messages: Flow<BulkAddMessage> = _messages.receiveAsFlow()

    private val _reviewMessages = Channel<BulkAddReviewMessage>(Channel.BUFFERED)

    /** One-off messages for review's snackbar. */
    val reviewMessages: Flow<BulkAddReviewMessage> = _reviewMessages.receiveAsFlow()

    /** Search matches for the trimmed query, paired with it; null when the query is blank. */
    private val searchResults = queryFlow
        .map { it.trim() }
        .distinctUntilChanged()
        .flatMapLatest { q -> if (q.isEmpty()) flowOf(null) else catalog.search(q).map { q to it.filterNot { ingredient -> ingredient.alwaysOnHand } } }

    val uiState: StateFlow<BulkAddUiState> = combine(
        combine(catalogState.filterNotNull(), catalog.observeAliases(), ::Pair),
        selectedCategoryId,
        searchResults,
        ticks,
        edits,
    ) { (groups, aliases), categoryId, search, ticked, edited ->
        fun Ingredient.row() = BulkAddRow(id, name, aliases[id].orEmpty(), ticked[id]?.let { tickFor(this, it, edited[id]) })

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
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), BulkAddUiState())

    /** Each ticked ingredient's own units, for the review's unit choices; empty until loaded. */
    private val tickedUnits: Flow<Map<Long, List<IngredientUnit>>> = ticks
        .map { it.keys }
        .distinctUntilChanged()
        .flatMapLatest { ids ->
            if (ids.isEmpty()) {
                flowOf(emptyMap())
            } else {
                combine(
                    ids.map { id ->
                        catalog.observeIngredient(id)
                            .map { id to it?.units.orEmpty() }
                            .onStart { emit(id to emptyList()) }
                    },
                ) { it.toMap() }
            }
        }

    val reviewState: StateFlow<BulkAddReviewUiState> = combine(
        catalogState.filterNotNull(),
        combine(ticks, edits, ::Pair),
        tickedUnits,
        expandedId,
        saving,
    ) { groups, (ticked, edited), units, expanded, save ->
        val today = today()
        BulkAddReviewUiState(
            isLoaded = true,
            rows = groups.flatMap { it.ingredients }.filter { it.id in ticked }.map { ingredient ->
                reviewRow(
                    ingredient = ingredient,
                    baseAmount = ticked.getValue(ingredient.id),
                    edit = edited[ingredient.id],
                    units = units[ingredient.id].orEmpty(),
                    today = today,
                    expanded = ingredient.id == expanded,
                )
            },
            isSaving = save.isSaving,
            savedCount = save.savedCount,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), BulkAddReviewUiState())

    // ---- Browse --------------------------------------------------------------------------------

    fun onQueryChange(text: String) {
        query = text
        queryFlow.value = text
    }

    /** Selects [categoryId]'s filter chip, or clears the filter when it is already selected or null. */
    fun onCategorySelected(categoryId: Long?) {
        selectedCategoryId.value = if (categoryId == selectedCategoryId.value) null else categoryId
    }

    /** Ticks the ingredient with [ingredientId], or unticks it (forgetting its review edit) if it is ticked. */
    fun onToggle(ingredientId: Long) {
        val ingredient = ingredient(ingredientId) ?: return
        if (ingredientId in ticks.value) {
            untick(ingredientId)
        } else {
            setTicks { it + (ingredientId to stepFor(ingredient)) }
        }
    }

    /** One step more of a ticked exact ingredient, replacing an amount edited on review. */
    fun onIncrease(ingredientId: Long) = step(ingredientId, +1)

    /** One step less of a ticked exact ingredient, never below one step. */
    fun onDecrease(ingredientId: Long) = step(ingredientId, -1)

    private fun step(ingredientId: Long, direction: Int) {
        val ingredient = ingredient(ingredientId) ?: return
        val amount = ticks.value[ingredientId] ?: return
        val step = stepFor(ingredient)
        setTicks { it + (ingredientId to (amount + direction * step).coerceAtLeast(step)) }
        editRow(ingredientId) { it.copy(amount = null, unit = null, unitChosen = false, conversionFailed = false, unconvertibleUnit = null) }
    }

    /** Ticks the starter staples in the catalog that aren't ticked yet, keeping existing ticks. */
    fun onStarterStaples() {
        _messages.trySend(BulkAddMessage.StaplesTicked(tickStarterStaples()))
    }

    /** Ticks the starter staples in the catalog that aren't ticked yet; returns how many. */
    private fun tickStarterStaples(): Int {
        val bySeedKey = latestCatalog.flatMap { it.ingredients }.filter { it.seedKey != null }.associateBy { it.seedKey }
        val staples = STARTER_STAPLE_SEED_KEYS.mapNotNull { bySeedKey[it] }
        val new = staples.filter { it.id !in ticks.value }
        setTicks { ticked -> ticked + new.map { it.id to stepFor(it) } }
        return new.size
    }

    /**
     * The ticked ingredients still in the catalog, in catalog order (category, then name), with
     * what browse would add of each (before review edits).
     */
    fun picks(): List<BulkAddPick> {
        val ticked = ticks.value
        return latestCatalog.flatMap { it.ingredients }.filter { it.id in ticked }.mapNotNull { ingredient ->
            val quantity = when (ingredient.trackingMode) {
                TrackingMode.LEVEL -> AddQuantity.AtLevel(Level.FULL)
                TrackingMode.EXACT -> AddQuantity.Exact(ticked.getValue(ingredient.id), baseUnitName(ingredient))
                TrackingMode.ALWAYS_ON_HAND -> return@mapNotNull null
            }
            BulkAddPick(ingredient.id, quantity)
        }
    }

    // ---- Review --------------------------------------------------------------------------------

    /** Shows [ingredientId]'s editor, or hides it if it is showing. */
    fun onExpand(ingredientId: Long) {
        expandedId.update { if (it == ingredientId) null else ingredientId }
    }

    /** Moves an item; a different location forgets its use-by date. */
    fun onLocationChange(ingredientId: Long, location: Location) = editRow(ingredientId) { edit ->
        val current = edit.location ?: ingredient(ingredientId)?.usualLocation
        if (location == current) edit else edit.copy(location = location, useByEpochDay = null, useByRequired = false)
    }

    fun onAmountChange(ingredientId: Long, text: String) = editRow(ingredientId) {
        it.copy(amount = text.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(MAX_AMOUNT_LENGTH))
    }

    fun onUnitChange(ingredientId: Long, unit: String?) = editRow(ingredientId) {
        it.copy(unit = unit, unitChosen = true, conversionFailed = false, unconvertibleUnit = null)
    }

    fun onLevelChange(ingredientId: Long, level: Level) = editRow(ingredientId) { it.copy(level = level) }

    fun onUseByChange(ingredientId: Long, date: LocalDate) = editRow(ingredientId) { it.copy(useByEpochDay = date.toEpochDay()) }

    /** Drops [ingredientId]'s picked use-by: the estimate is used again. */
    fun onResetUseBy(ingredientId: Long) = editRow(ingredientId) { it.copy(useByEpochDay = null) }

    /** Takes an item off the review, unticking it. */
    fun onRemove(ingredientId: Long) = untick(ingredientId)

    /** The earliest use-by the date picker offers. */
    fun today(): LocalDate = LocalDate.now(clock)

    /**
     * Adds every review row in one [InventoryRepository.addItems], all or nothing. On success
     * [BulkAddReviewUiState.savedCount] is set; otherwise each problem shows on its row (or a
     * message says the save failed) and everything stays for another try.
     */
    fun saveAll() {
        val save = saving.value
        if (save.isSaving || save.savedCount != null) return
        val state = reviewState.value
        if (!state.canSave) return
        val rows = state.rows
        saving.value = SaveState(isSaving = true)
        viewModelScope.launch {
            try {
                when (val result = inventory.addItems(rows.map { it.toAdd() })) {
                    is AddItemsResult.Added -> {
                        if (firstLaunch) completeSetup()
                        saving.value = SaveState(savedCount = result.outcomes.size)
                        return@launch
                    }
                    is AddItemsResult.Invalid -> onProblems(rows, result.problems)
                }
            } catch (e: SQLiteException) {
                _reviewMessages.send(BulkAddReviewMessage.SaveFailed)
            }
            saving.value = SaveState()
        }
    }

    private suspend fun completeSetup() {
        try {
            setup.completeSetup()
        } catch (e: IOException) {
            // The items are saved, so the next launch finds them and skips the welcome anyway.
            Log.e(TAG, "Couldn't save that setup is complete", e)
        }
    }

    private suspend fun onProblems(rows: List<BulkAddReviewRow>, problems: Map<Int, AddProblem>) {
        val sorted = problems.toSortedMap()
        for ((index, problem) in sorted) {
            val row = rows[index]
            when (problem) {
                is AddProblem.NeedsUseBy -> editRow(row.ingredientId) { it.copy(useByEpochDay = null, useByRequired = true) }
                is AddProblem.NeedsConversion -> {
                    // The ingredient's units changed since review listed them: offer the ones it has now.
                    val detail = catalog.observeIngredient(row.ingredientId).first()
                    if (detail == null) {
                        gone(row)
                    } else {
                        val first = addItemUnits(detail.ingredient, detail.units).firstOrNull()
                        editRow(row.ingredientId) {
                            it.copy(unit = first, unitChosen = true, conversionFailed = true, unconvertibleUnit = row.unit)
                        }
                    }
                }
                AddProblem.IngredientNotFound -> gone(row)
            }
        }
        val firstLeft = sorted.keys.map { rows[it].ingredientId }.firstOrNull { it in ticks.value }
        if (firstLeft != null) expandedId.value = firstLeft
    }

    private suspend fun gone(row: BulkAddReviewRow) {
        untick(row.ingredientId)
        _reviewMessages.send(BulkAddReviewMessage.IngredientGone(row.name))
    }

    // ---- State ---------------------------------------------------------------------------------

    private fun ingredient(id: Long): Ingredient? =
        latestCatalog.firstNotNullOfOrNull { group -> group.ingredients.find { it.id == id } }

    private fun tickFor(ingredient: Ingredient, amount: Double, edit: ReviewEdit?): BulkAddTick = when (ingredient.trackingMode) {
        TrackingMode.LEVEL, TrackingMode.ALWAYS_ON_HAND -> BulkAddTick.Full
        TrackingMode.EXACT -> BulkAddTick.Amount(
            text = editedAmountText(ingredient, amount, edit) ?: formatAmount(amount, ingredient.baseUnit, baseUnitName(ingredient)),
            canDecrease = amount > stepFor(ingredient),
        )
    }

    /** An amount edited on review as browse shows it ("1 kg"), or null without a valid one. */
    private fun editedAmountText(ingredient: Ingredient, baseAmount: Double, edit: ReviewEdit?): String? {
        if (edit == null || !edit.hasAmount) return null
        val amount = edit.amount?.let { parseAmount(it) ?: return null } ?: baseAmount
        val unit = (if (edit.unitChosen) edit.unit else baseUnitName(ingredient))?.trim()?.ifEmpty { null }
        return listOfNotNull(plainNumber(amount), unit?.let { countedUnit(it, amount) }).joinToString(" ")
    }

    private fun untick(ingredientId: Long) {
        setTicks { it - ingredientId }
        setEdits { it - ingredientId }
        expandedId.update { if (it == ingredientId) null else it }
    }

    /** Changes a ticked ingredient's review edit. */
    private fun editRow(ingredientId: Long, change: (ReviewEdit) -> ReviewEdit) {
        if (ingredientId !in ticks.value) return
        setEdits { edited ->
            val edit = change(edited[ingredientId] ?: ReviewEdit())
            if (edit == ReviewEdit()) edited - ingredientId else edited + (ingredientId to edit)
        }
    }

    private fun setTicks(change: (Map<Long, Double>) -> Map<Long, Double>) {
        ticks.update(change)
        val ticked = ticks.value
        savedStateHandle[KEY_IDS] = ticked.keys.toLongArray()
        savedStateHandle[KEY_AMOUNTS] = ticked.values.toDoubleArray()
    }

    private fun setEdits(change: (Map<Long, ReviewEdit>) -> Map<Long, ReviewEdit>) {
        edits.update(change)
        savedStateHandle[KEY_EDITS] = Json.encodeToString(edits.value)
    }

    private fun restoreTicks(): Map<Long, Double> {
        val ids = savedStateHandle.get<LongArray>(KEY_IDS) ?: return emptyMap()
        val amounts = savedStateHandle.get<DoubleArray>(KEY_AMOUNTS) ?: return emptyMap()
        return ids.zip(amounts.toList()).toMap()
    }

    private fun restoreEdits(): Map<Long, ReviewEdit> {
        val json = savedStateHandle.get<String>(KEY_EDITS) ?: return emptyMap()
        return Json.decodeFromString(json)
    }

    private data class SaveState(val isSaving: Boolean = false, val savedCount: Int? = null)

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L
        private const val MAX_AMOUNT_LENGTH = 9
        private const val KEY_IDS = "bulk_add_ticked_ids"
        private const val KEY_AMOUNTS = "bulk_add_ticked_amounts"
        private const val KEY_EDITS = "bulk_add_review_edits"
        private const val KEY_STAPLES_PRETICKED = "bulk_add_staples_preticked"
        private const val TAG = "BulkAddViewModel"

        /** The route's argument, as Navigation puts it in the graph entry's saved state. */
        internal const val KEY_FIRST_LAUNCH = "firstLaunch"

        /** The stepper's step and starting amount: 1 of a counted ingredient, 100 g or 100 ml. */
        internal fun stepFor(ingredient: Ingredient): Double = when (ingredient.baseUnit) {
            BaseUnit.EACH -> 1.0
            BaseUnit.GRAM, BaseUnit.MILLILITRE -> 100.0
        }
    }
}
