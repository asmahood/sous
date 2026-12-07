package com.asmahood.sous.ui.kitchen

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.inventory.InventoryBatch
import com.asmahood.sous.data.inventory.InventoryEntry
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.inventory.Stock
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.engine.units.UnitFormatter
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** Lists what is in the kitchen on the Kitchen tab, one location (or all) at a time. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class KitchenViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    inventory: InventoryRepository,
    settings: SettingsRepository,
    private val clock: Clock,
) : ViewModel() {

    private val selected = savedStateHandle.getStateFlow(KEY_TAB, KitchenTab.ALL.name)
        .map { name -> KitchenTab.entries.firstOrNull { it.name == name } ?: KitchenTab.ALL }

    private val expanded = MutableStateFlow<Set<String>>(emptySet())

    /** The latest entries with the tab they were loaded for, so a tab switch shows loading until its list arrives. */
    private val loaded = selected.flatMapLatest { tab ->
        inventory.observeInventory(tab.location).map { entries -> tab to entries }
    }

    val uiState: StateFlow<KitchenUiState> =
        combine(selected, loaded, settings.settings, expanded) { tab, (loadedTab, entries), s, open ->
            if (loadedTab != tab) {
                KitchenUiState(isLoaded = false, selected = tab)
            } else {
                KitchenUiState(
                    isLoaded = true,
                    selected = tab,
                    rows = entries.map { it.toRow(tab, LocalDate.now(clock), s.useSoonWindowDays, open) },
                )
            }
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            KitchenUiState(selected = currentTab()),
        )

    fun onSelectTab(tab: KitchenTab) {
        savedStateHandle[KEY_TAB] = tab.name
    }

    /** Expands or collapses an ingredient row with several batches. */
    fun onToggleExpanded(key: String) {
        expanded.update { if (key in it) it - key else it + key }
    }

    private fun currentTab(): KitchenTab =
        KitchenTab.entries.firstOrNull { it.name == savedStateHandle.get<String>(KEY_TAB) } ?: KitchenTab.ALL

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val KEY_TAB = "kitchen_tab"
    }
}

internal fun InventoryEntry.toRow(tab: KitchenTab, today: LocalDate, useSoonWindowDays: Int, expanded: Set<String>): KitchenRow {
    val shownLocation = location.takeIf { tab == KitchenTab.ALL }
    return when (this) {
        is InventoryEntry.Ingredient -> {
            val key = "ingredient-$ingredientId-$location"
            val out = (stock as? Stock.AtLevel)?.level == Level.OUT
            val batchRows = if (batches.size > 1) {
                batches.map { it.toRow(this, today, useSoonWindowDays) }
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
                useBy = if (out) null else useByDisplay(earliestUseBy, today, useSoonWindowDays),
                batches = batchRows,
                expanded = batchRows.isNotEmpty() && key in expanded,
                itemId = batches.singleOrNull()?.itemId,
                opened = batches.singleOrNull()?.openedAt != null,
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
    }
}

private fun InventoryBatch.toRow(entry: InventoryEntry.Ingredient, today: LocalDate, useSoonWindowDays: Int) = BatchRow(
    itemId = itemId,
    quantity = when {
        level != null -> Quantity.AtLevel(level)
        else -> Quantity.Amount(formatAmount(amount ?: 0.0, entry.baseUnit, entry.eachUnitName))
    },
    useBy = if (level == Level.OUT) null else useByDisplay(useBy, today, useSoonWindowDays),
    opened = openedAt != null,
)

/** An amount in the ingredient's base unit as it reads: "1.5 kg", "250 ml", "6 egg" (a plain "6" without a name). */
internal fun formatAmount(amount: Double, baseUnit: BaseUnit, eachUnitName: String?): String = when (baseUnit) {
    BaseUnit.GRAM -> UnitFormatter.format(amount, "g")
    BaseUnit.MILLILITRE -> UnitFormatter.format(amount, "ml")
    BaseUnit.EACH -> UnitFormatter.format(amount, eachUnitName)
}

internal fun useByDisplay(useBy: LocalDate?, today: LocalDate, useSoonWindowDays: Int): UseByDisplay? {
    val label = UseByLabel.of(useBy, today) ?: return null
    return UseByDisplay(UseByStatus.of(useBy, today, useSoonWindowDays), label)
}
