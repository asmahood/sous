package com.asmahood.sous.ui.kitchen

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.inventory.InventoryBatch
import com.asmahood.sous.data.inventory.InventoryEntry
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.inventory.Stock
import com.asmahood.sous.data.inventory.UseSoonCount
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.plan.Reservation
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.engine.units.GlobalUnit
import com.asmahood.sous.engine.units.Plurals
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.engine.units.UnitNames
import com.asmahood.sous.ui.components.UndoableAction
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Lists what is in the kitchen on the Kitchen tab, one location (or all) at a time, sorted and
 * searchable. Offers the undo of a change another screen made and returned here (Used all on an
 * item). Above the list, how many items to use soon (#24 AC4).
 *
 * Use-by labels and the use-soon count follow the date from [DayTicker], so they move on at midnight.
 *
 * Ingredient rows and their batches say what planned meals hold of them (#40 AC1), from the shared
 * kitchen state; until it first computes they say nothing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class KitchenViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val inventory: InventoryRepository,
    settings: SettingsRepository,
    dayTicker: DayTicker,
    kitchen: KitchenStateRepository,
) : ViewModel() {

    private val days = dayTicker.days()

    /** Today, and each batch's reservations for planned meals (none until the kitchen state is ready). */
    private val dayAndReservations: Flow<Pair<LocalDate, (Long) -> List<Reservation>>> = combine(
        days,
        kitchen.state.map { it?.simulation }.distinctUntilChanged(),
    ) { today, simulation ->
        today to { batchId: Long -> simulation?.reservationsOf(batchId).orEmpty() }
    }

    private val selected = savedStateHandle.getStateFlow(KEY_TAB, KitchenTab.ALL.name)
        .map { name -> KitchenTab.entries.firstOrNull { it.name == name } ?: KitchenTab.ALL }

    private val sort = savedStateHandle.getStateFlow(KEY_SORT, KitchenSort.CATEGORY.name)
        .map { name -> KitchenSort.entries.firstOrNull { it.name == name } ?: KitchenSort.CATEGORY }

    private val searching = savedStateHandle.getStateFlow(KEY_SEARCHING, false)

    /**
     * The search field's text. Held as Compose state so the field updates synchronously while
     * typing; the saved-state copy feeds the search and survives process death.
     */
    var query by mutableStateOf(savedStateHandle.get<String>(KEY_QUERY).orEmpty())
        private set

    private val expanded = MutableStateFlow<Set<String>>(emptySet())

    /** The change offered for undo, until its snackbar goes; saved so it survives a restart. */
    var undoAction by mutableStateOf(restoredUndoAction())
        private set

    private val _undoProblems = Channel<UndoProblem>(Channel.BUFFERED)

    /** Why an Undo didn't change anything, for the snackbar. */
    val undoProblems: Flow<UndoProblem> = _undoProblems.receiveAsFlow()

    /**
     * The latest entries with the tab and query they were loaded for, so a tab switch shows
     * loading until its list arrives while a new query keeps the current rows until its results do.
     */
    private val loaded = combine(
        selected,
        savedStateHandle.getStateFlow(KEY_QUERY, "").map { it.trim() }.distinctUntilChanged(),
    ) { tab, q -> tab to q }
        .flatMapLatest { (tab, q) ->
            inventory.observeInventory(tab.location, q).map { entries -> Loaded(tab, q, entries) }
        }

    private val options = combine(selected, sort, searching) { tab, order, open -> Options(tab, order, open) }

    /** The whole kitchen's use-soon count on each day; null until it first loads. */
    private val useSoonCount: Flow<UseSoonCount?> =
        days.flatMapLatest { today -> inventory.observeUseSoonCount(today) }.onStart<UseSoonCount?> { emit(null) }

    private val list: Flow<KitchenUiState> =
        combine(options, loaded, settings.settings, expanded, dayAndReservations) { (tab, order, open), loadedList, s, expandedKeys, (today, reservations) ->
            if (loadedList.tab != tab) {
                KitchenUiState(isLoaded = false, selected = tab, sort = order, searching = open)
            } else {
                KitchenUiState(
                    isLoaded = true,
                    selected = tab,
                    sort = order,
                    searching = open,
                    query = loadedList.query,
                    sections = arrange(loadedList.entries, order).map { group ->
                        KitchenSection(
                            key = group.key,
                            header = group.header,
                            rows = group.entries.map { it.toRow(tab, today, s.useSoonWindowDays, expandedKeys, reservations) },
                        )
                    },
                )
            }
        }

    val uiState: StateFlow<KitchenUiState> =
        combine(list, useSoonCount) { state, count ->
            state.copy(useSoon = count?.takeIf { it.total > 0 })
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            KitchenUiState(selected = currentTab(), sort = currentSort(), searching = savedStateHandle[KEY_SEARCHING] ?: false),
        )

    fun onSelectTab(tab: KitchenTab) {
        savedStateHandle[KEY_TAB] = tab.name
    }

    fun onSortChange(sort: KitchenSort) {
        savedStateHandle[KEY_SORT] = sort.name
    }

    /** Shows the search field in the top bar. */
    fun onOpenSearch() {
        savedStateHandle[KEY_SEARCHING] = true
    }

    /** Hides the search field and clears the search, back to the full list. */
    fun onCloseSearch() {
        savedStateHandle[KEY_SEARCHING] = false
        onQueryChange("")
    }

    fun onQueryChange(text: String) {
        query = text
        savedStateHandle[KEY_QUERY] = text
    }

    /** Expands or collapses an ingredient row with several batches. */
    fun onToggleExpanded(key: String) {
        expanded.update { if (key in it) it - key else it + key }
    }

    /** Offers [action], returned by another screen, for undo. */
    fun onUndoable(action: UndoableAction) = offerUndo(action)

    /** Undoes [actionId]; says so when it can't. */
    fun onUndo(actionId: String) {
        offerUndo(null)
        viewModelScope.launch {
            inventory.undoOrProblem(actionId)?.let { _undoProblems.send(it) }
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

    private fun currentTab(): KitchenTab =
        KitchenTab.entries.firstOrNull { it.name == savedStateHandle.get<String>(KEY_TAB) } ?: KitchenTab.ALL

    private fun currentSort(): KitchenSort =
        KitchenSort.entries.firstOrNull { it.name == savedStateHandle.get<String>(KEY_SORT) } ?: KitchenSort.CATEGORY

    private data class Loaded(val tab: KitchenTab, val query: String, val entries: List<InventoryEntry>)

    private data class Options(val tab: KitchenTab, val sort: KitchenSort, val searching: Boolean)

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val KEY_TAB = "kitchen_tab"
        const val KEY_SORT = "kitchen_sort"
        const val KEY_SEARCHING = "kitchen_searching"
        const val KEY_QUERY = "kitchen_query"
        const val KEY_UNDO_MESSAGE = "kitchen_undo_message"
        const val KEY_UNDO_ACTION_ID = "kitchen_undo_action_id"
    }
}

/** A run of entries for one [KitchenSection]. */
internal data class EntryGroup(val key: String, val header: SectionHeader?, val entries: List<InventoryEntry>)

/**
 * Orders [entries] (in the repository's name, location order) for [sort]. Both sorts are stable,
 * so the repository's order breaks ties.
 *
 * - [KitchenSort.CATEGORY]: leftovers first under their own header (snack and dessert servings
 *   among them), then prepared items under Made ahead, then one group per category by its sort order (then name).
 * - [KitchenSort.USE_BY]: one headerless group; earliest use-by first, then entries that never
 *   expire, then Out staples.
 */
internal fun arrange(entries: List<InventoryEntry>, sort: KitchenSort): List<EntryGroup> = when (sort) {
    KitchenSort.CATEGORY -> {
        // A batch of a snack or dessert is counted in servings and shown as a leftover (#368 AC4).
        val leftovers = entries.filter { it is InventoryEntry.Leftover || (it is InventoryEntry.Prepared && it.servings != null) }
        val prepared = entries.filter { it is InventoryEntry.Prepared && it.servings == null }
        val byCategory = entries.filterIsInstance<InventoryEntry.Ingredient>()
            .groupBy { it.category }
            .entries
            .sortedWith(compareBy({ it.key.sortOrder }, { it.key.name }))
            .map { (category, items) -> EntryGroup("section-category-${category.id}", SectionHeader.Category(category.name), items) }
        listOfNotNull(
            leftovers.takeIf { it.isNotEmpty() }?.let { EntryGroup(SECTION_LEFTOVERS, SectionHeader.Leftovers, it) },
            prepared.takeIf { it.isNotEmpty() }?.let { EntryGroup(SECTION_MADE_AHEAD, SectionHeader.MadeAhead, it) },
        ) + byCategory
    }
    KitchenSort.USE_BY -> if (entries.isEmpty()) {
        emptyList()
    } else {
        listOf(EntryGroup(SECTION_ALL, null, entries.sortedWith(compareBy({ it.useByRank() }, { it.sortableUseBy() }))))
    }
}

/** The use-by to order by; null (ties in repository order) for entries without one and Out staples. */
private fun InventoryEntry.sortableUseBy(): LocalDate? = earliestUseBy.takeIf { useByRank() == 0 }

private const val SECTION_LEFTOVERS = "section-leftovers"
private const val SECTION_MADE_AHEAD = "section-made-ahead"
private const val SECTION_ALL = "section-all"

/** 0: has a use-by; 1: never expires; 2: an Out staple, whatever its stored date. */
private fun InventoryEntry.useByRank(): Int = when {
    this is InventoryEntry.Ingredient && (stock as? Stock.AtLevel)?.level == Level.OUT -> 2
    earliestUseBy == null -> 1
    else -> 0
}

/** [reservations] gives a batch's reservations for planned meals, by batch id. */
internal fun InventoryEntry.toRow(
    tab: KitchenTab,
    today: LocalDate,
    useSoonWindowDays: Int,
    expanded: Set<String>,
    reservations: (Long) -> List<Reservation> = { emptyList() },
): KitchenRow {
    val shownLocation = location.takeIf { tab == KitchenTab.ALL }
    return when (this) {
        is InventoryEntry.Ingredient -> {
            val key = "ingredient-$ingredientId-$location"
            val out = (stock as? Stock.AtLevel)?.level == Level.OUT
            fun summary(of: List<InventoryBatch>) = reservedSummary(of.flatMap { reservations(it.itemId) }, today, baseUnit, eachUnitName)
            val batchRows = if (batches.size > 1) {
                batches.map { it.toRow(this, today, useSoonWindowDays, summary(listOf(it))) }
            } else {
                emptyList()
            }
            KitchenRow.Ingredient(
                key = key,
                name = name,
                location = shownLocation,
                quantity = when (val s = stock) {
                    is Stock.Amount -> Quantity.Amount(formatAmount(s.total, baseUnit, eachUnitName))
                    is Stock.AtLevel -> Quantity.AtLevel(s.level)
                },
                useBy = if (out || alwaysOnHand) null else useByDisplay(earliestUseBy, today, useSoonWindowDays),
                batches = batchRows,
                expanded = batchRows.isNotEmpty() && key in expanded,
                itemId = batches.singleOrNull()?.itemId,
                opened = batches.singleOrNull()?.openedAt != null,
                lowOnStock = lowOnStock,
                reserved = summary(batches),
                alwaysOnHand = alwaysOnHand,
            )
        }
        is InventoryEntry.Leftover -> KitchenRow.Leftover(
            itemId = itemId,
            key = "leftover-$itemId",
            name = name,
            location = shownLocation,
            portions = UnitFormatter.format(portions, null),
            useBy = useByDisplay(useBy, today, useSoonWindowDays),
        )
        is InventoryEntry.Prepared -> if (level == null) {
            // A batch of a snack or dessert, counted in servings like a leftover (#368).
            KitchenRow.Leftover(
                itemId = itemId,
                key = "prepared-$itemId",
                name = name,
                location = shownLocation,
                portions = UnitFormatter.format(servings ?: 0.0, null),
                useBy = useByDisplay(useBy, today, useSoonWindowDays),
            )
        } else {
            KitchenRow.Prepared(
                key = "prepared-$itemId",
                name = name,
                location = shownLocation,
                level = level,
                useBy = useByDisplay(useBy, today, useSoonWindowDays),
                itemId = itemId,
            )
        }
    }
}

private fun InventoryBatch.toRow(entry: InventoryEntry.Ingredient, today: LocalDate, useSoonWindowDays: Int, reserved: ReservedSummary?) = BatchRow(
    itemId = itemId,
    quantity = when {
        level != null -> Quantity.AtLevel(level)
        else -> Quantity.Amount(formatAmount(amount ?: 0.0, entry.baseUnit, entry.eachUnitName))
    },
    useBy = if (level == Level.OUT) null else useByDisplay(useBy, today, useSoonWindowDays),
    opened = openedAt != null,
    reserved = reserved,
)

/** [reservations] (in base unit) summed: by day for one meal, by count for several; null for none. */
internal fun reservedSummary(reservations: List<Reservation>, today: LocalDate, baseUnit: BaseUnit, eachUnitName: String?): ReservedSummary? {
    if (reservations.isEmpty()) return null
    val amount = formatAmount(reservations.sumOf { it.amount }, baseUnit, eachUnitName)
    val meals = reservations.distinctBy { it.mealId }
    return meals.singleOrNull()?.let { ReservedSummary.OneMeal(amount, it.date, today) }
        ?: ReservedSummary.SeveralMeals(amount, meals.size)
}

/** An amount in the ingredient's base unit as it reads: "1.5 kg", "250 ml", "1 egg", "6 eggs" (a plain "6" without a name). */
internal fun formatAmount(amount: Double, baseUnit: BaseUnit, eachUnitName: String?): String = when (baseUnit) {
    BaseUnit.GRAM -> UnitFormatter.format(amount, "g")
    BaseUnit.MILLILITRE -> UnitFormatter.format(amount, "ml")
    BaseUnit.EACH -> UnitFormatter.format(amount, eachUnitName?.let { Plurals.forCount(it, amount) })
}

/** [unit] as read with [amount]: a named unit pluralises ("3 bulbs"); g, cup and the other global units stay as written. */
internal fun countedUnit(unit: String, amount: Double): String =
    if (GlobalUnit.of(UnitNames.normalise(unit)) == null) Plurals.forCount(unit, amount) else unit

internal fun useByDisplay(useBy: LocalDate?, today: LocalDate, useSoonWindowDays: Int): UseByDisplay? {
    val label = UseByLabel.of(useBy, today) ?: return null
    return UseByDisplay(UseByStatus.of(useBy, today, useSoonWindowDays), label)
}
