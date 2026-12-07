package com.asmahood.sous.ui.kitchen

import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.inventory.CategoryRef
import com.asmahood.sous.data.inventory.InventoryBatch
import com.asmahood.sous.data.inventory.InventoryEntry
import com.asmahood.sous.data.inventory.Stock
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.testing.MainDispatcherRule
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class KitchenViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val now = Instant.parse("2026-12-07T18:00:00Z")
    private val today = LocalDate.of(2026, 12, 7)
    private val inventory = FakeInventoryRepository()
    private val settings = FakeSettingsRepository()
    private val savedState = SavedStateHandle()
    private val viewModel by lazy {
        KitchenViewModel(savedState, inventory, settings, Clock.fixed(now, ZoneOffset.UTC))
    }

    private fun runWithState(block: suspend CoroutineScope.() -> Unit) = runTest {
        val collector = launch(mainDispatcherRule.dispatcher) { viewModel.uiState.collect {} }
        block()
        collector.cancel()
    }

    private val state get() = viewModel.uiState.value

    private suspend fun emitAll(vararg entries: InventoryEntry) = inventory.inventory(null).emit(entries.toList())

    private fun batch(
        id: Long,
        amount: Double? = null,
        level: Level? = null,
        useBy: LocalDate? = null,
        opened: Boolean = false,
    ) = InventoryBatch(
        itemId = id,
        amount = amount,
        level = level,
        useBy = useBy,
        useByUserSet = false,
        addedAt = now,
        openedAt = if (opened) now else null,
        frozenAt = null,
    )

    private fun ingredient(
        id: Long,
        name: String,
        batches: List<InventoryBatch>,
        location: Location = Location.FRIDGE,
        baseUnit: BaseUnit = BaseUnit.GRAM,
        eachUnitName: String? = null,
    ) = InventoryEntry.Ingredient(
        ingredientId = id,
        name = name,
        category = CategoryRef(1, "Meat", 1),
        location = location,
        baseUnit = baseUnit,
        eachUnitName = eachUnitName,
        stock = batches.singleOrNull()?.level?.let { Stock.AtLevel(it) }
            ?: Stock.Amount(batches.sumOf { it.amount ?: 0.0 }),
        batches = batches,
    )

    private fun leftover(id: Long, name: String, portions: Double, useBy: LocalDate?) = InventoryEntry.Leftover(
        itemId = id,
        mealId = 1,
        name = name,
        location = Location.FRIDGE,
        portions = portions,
        useBy = useBy,
        useByUserSet = false,
        addedAt = now,
        openedAt = null,
    )

    private fun row(index: Int = 0) = state.rows[index] as KitchenRow.Ingredient

    @Test
    fun `opens on All and is not loaded until the inventory emits`() = runWithState {
        assertEquals(KitchenTab.ALL, state.selected)
        assertFalse(state.isLoaded)
        assertEquals(listOf<Location?>(null), inventory.requested)
    }

    @Test
    fun `an empty kitchen is loaded with no rows`() = runWithState {
        emitAll()

        assertTrue(state.isLoaded)
        assertEquals(emptyList<KitchenRow>(), state.rows)
    }

    @Test
    fun `selecting a tab asks for that location and loads its list`() = runWithState {
        emitAll(ingredient(1, "Chicken", listOf(batch(1, amount = 500.0))))

        viewModel.onSelectTab(KitchenTab.PANTRY)

        assertEquals(KitchenTab.PANTRY, state.selected)
        assertFalse("waits for the pantry list", state.isLoaded)
        assertEquals(Location.PANTRY, inventory.requested.last())

        inventory.inventory(Location.PANTRY).emit(emptyList())
        assertTrue(state.isLoaded)
        assertEquals(emptyList<KitchenRow>(), state.rows)
    }

    @Test
    fun `a single-batch row carries its item and whether it is opened, a grouped row doesn't`() = runWithState {
        emitAll(
            ingredient(1, "Chicken", listOf(batch(10, amount = 400.0, opened = true), batch(11, amount = 800.0))),
            ingredient(2, "Ketchup", listOf(batch(20, level = Level.LOW, opened = true))),
            ingredient(3, "Salsa", listOf(batch(30, amount = 400.0))),
            leftover(40, "Chili", 2.0, null),
        )

        assertNull(row(0).itemId)
        assertFalse(row(0).opened)
        assertEquals(20L, row(1).itemId)
        assertTrue(row(1).opened)
        assertEquals(30L, row(2).itemId)
        assertFalse(row(2).opened)
        assertEquals(40L, (state.rows[3] as KitchenRow.Leftover).itemId)
    }

    @Test
    fun `the selected tab is saved and restored`() {
        runWithState { viewModel.onSelectTab(KitchenTab.FREEZER) }

        val restored = KitchenViewModel(savedState, inventory, settings, Clock.fixed(now, ZoneOffset.UTC))
        assertEquals(KitchenTab.FREEZER, restored.uiState.value.selected)
    }

    @Test
    fun `the location shows only on the All tab`() = runWithState {
        val chicken = ingredient(1, "Chicken", listOf(batch(1, amount = 500.0)))
        emitAll(chicken)
        assertEquals(Location.FRIDGE, row().location)

        viewModel.onSelectTab(KitchenTab.FRIDGE)
        inventory.inventory(Location.FRIDGE).emit(listOf(chicken))
        assertNull(row().location)
    }

    @Test
    fun `amounts are formatted in the ingredient's unit`() = runWithState {
        emitAll(
            ingredient(1, "Flour", listOf(batch(1, amount = 1500.0)), baseUnit = BaseUnit.GRAM),
            ingredient(2, "Milk", listOf(batch(2, amount = 250.0)), baseUnit = BaseUnit.MILLILITRE),
            ingredient(3, "Eggs", listOf(batch(3, amount = 6.0)), baseUnit = BaseUnit.EACH, eachUnitName = "egg"),
            ingredient(4, "Lemons", listOf(batch(4, amount = 2.5)), baseUnit = BaseUnit.EACH),
        )

        assertEquals(
            listOf("1.5 kg", "250 ml", "6 egg", "2½"),
            state.rows.map { ((it as KitchenRow.Ingredient).quantity as Quantity.Amount).text },
        )
    }

    @Test
    fun `level items show their level, and Out has no use-by`() = runWithState {
        emitAll(
            ingredient(1, "Olive oil", listOf(batch(1, level = Level.LOW, useBy = today.plusDays(30))), Location.PANTRY),
            ingredient(2, "Salt", listOf(batch(2, level = Level.OUT, useBy = today.minusDays(3))), Location.PANTRY),
        )

        assertEquals(Quantity.AtLevel(Level.LOW), row(0).quantity)
        assertEquals(UseByStatus.FINE, row(0).useBy?.status)
        assertEquals(Quantity.AtLevel(Level.OUT), row(1).quantity)
        assertNull(row(1).useBy)
    }

    @Test
    fun `never-expiring items have no use-by`() = runWithState {
        emitAll(ingredient(1, "Honey", listOf(batch(1, amount = 500.0, useBy = null))))

        assertNull(row().useBy)
    }

    @Test
    fun `the row's use-by is the earliest batch's, with its status and label`() = runWithState {
        emitAll(
            ingredient(
                1,
                "Chicken",
                listOf(batch(1, amount = 400.0, useBy = today.plusDays(1)), batch(2, amount = 800.0, useBy = today.plusDays(5))),
            ),
        )

        assertEquals(Quantity.Amount("1.2 kg"), row().quantity)
        assertEquals(UseByDisplay(UseByStatus.USE_SOON, UseByLabel.of(today.plusDays(1), today)!!), row().useBy)
    }

    @Test
    fun `status follows the use-soon window setting`() = runWithState {
        emitAll(ingredient(1, "Yogurt", listOf(batch(1, amount = 500.0, useBy = today.plusDays(4)))))
        assertEquals(UseByStatus.FINE, row().useBy?.status)

        settings.setUseSoonWindowDays(5)
        assertEquals(UseByStatus.USE_SOON, row().useBy?.status)
    }

    @Test
    fun `expired items are expired`() = runWithState {
        emitAll(ingredient(1, "Spinach", listOf(batch(1, amount = 100.0, useBy = today.minusDays(1)))))

        assertEquals(UseByStatus.EXPIRED, row().useBy?.status)
        assertEquals(UseByLabel.Kind.EXPIRED_YESTERDAY, row().useBy?.label?.kind)
    }

    @Test
    fun `a single batch isn't expandable`() = runWithState {
        emitAll(ingredient(1, "Chicken", listOf(batch(1, amount = 500.0))))

        assertFalse(row().expandable)
        assertEquals(emptyList<BatchRow>(), row().batches)

        viewModel.onToggleExpanded(row().key)
        assertFalse(row().expanded)
    }

    @Test
    fun `several batches expand and collapse to list each batch`() = runWithState {
        emitAll(
            ingredient(
                1,
                "Chicken",
                listOf(
                    batch(1, amount = 400.0, useBy = today.minusDays(2), opened = true),
                    batch(2, amount = 800.0, useBy = today.plusDays(8)),
                ),
            ),
        )
        assertTrue(row().expandable)
        assertFalse(row().expanded)

        viewModel.onToggleExpanded(row().key)
        assertTrue(row().expanded)
        assertEquals(
            listOf(
                BatchRow(1, Quantity.Amount("400 g"), UseByDisplay(UseByStatus.EXPIRED, UseByLabel.of(today.minusDays(2), today)!!), opened = true),
                BatchRow(2, Quantity.Amount("800 g"), UseByDisplay(UseByStatus.FINE, UseByLabel.of(today.plusDays(8), today)!!), opened = false),
            ),
            row().batches,
        )

        viewModel.onToggleExpanded(row().key)
        assertFalse(row().expanded)
    }

    @Test
    fun `the same ingredient in two locations has two rows that expand separately`() = runWithState {
        val batches = listOf(batch(1, amount = 1.0), batch(2, amount = 1.0))
        emitAll(
            ingredient(1, "Bread", batches, Location.PANTRY, BaseUnit.EACH, "loaf"),
            ingredient(1, "Bread", batches.map { it.copy(itemId = it.itemId + 10) }, Location.FREEZER, BaseUnit.EACH, "loaf"),
        )
        assertTrue(row(0).key != row(1).key)

        viewModel.onToggleExpanded(row(1).key)
        assertFalse(row(0).expanded)
        assertTrue(row(1).expanded)
    }

    @Test
    fun `leftovers show their portions and use-by`() = runWithState {
        emitAll(
            leftover(1, "Chili", 2.0, today.plusDays(2)),
            leftover(2, "Soup", 1.0, null),
            leftover(3, "Curry", 1.5, today),
        )

        val rows = state.rows.map { it as KitchenRow.Leftover }
        assertEquals(listOf("2", "1", "1½"), rows.map { it.portions })
        assertEquals(listOf(false, true, false), rows.map { it.singlePortion })
        assertEquals(UseByStatus.USE_SOON, rows[0].useBy?.status)
        assertNull(rows[1].useBy)
        assertEquals(Location.FRIDGE, rows[0].location)
    }
}
