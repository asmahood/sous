package com.asmahood.sous.ui.kitchen

import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.inventory.CategoryRef
import com.asmahood.sous.data.inventory.InventoryBatch
import com.asmahood.sous.data.inventory.InventoryEntry
import com.asmahood.sous.data.inventory.Stock
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.data.inventory.UseSoonCount
import com.asmahood.sous.data.inventory.UseSoonItem
import com.asmahood.sous.data.inventory.UseSoonList
import com.asmahood.sous.data.inventory.UseSoonQuantity
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.components.UndoableAction
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class KitchenViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val now = Instant.parse("2026-12-07T18:00:00Z")
    private val today = LocalDate.of(2026, 12, 7)
    private val days = MutableStateFlow(today)
    private val inventory = FakeInventoryRepository()
    private val settings = FakeSettingsRepository()
    private val kitchen = FakeKitchenStateRepository()
    private val savedState = SavedStateHandle()
    private val viewModel by lazy {
        KitchenViewModel(savedState, inventory, settings, DayTicker { days }, kitchen)
    }

    private val meat = CategoryRef(1, "Meat", 1)
    private val produce = CategoryRef(2, "Produce", 0)
    private val pantry = CategoryRef(3, "Pantry staples", 5)

    private fun runWithState(block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { viewModel.uiState.collect {} }
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collector.cancel()
        }
    }

    /** The state once the work queued so far has run. */
    private val state get() = mainDispatcherRule.dispatcher.scheduler.runCurrent().let { viewModel.uiState.value }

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
        category: CategoryRef = meat,
        lowOnStock: Boolean = false,
    ) = InventoryEntry.Ingredient(
        ingredientId = id,
        name = name,
        category = category,
        location = location,
        baseUnit = baseUnit,
        eachUnitName = eachUnitName,
        stock = batches.singleOrNull()?.level?.let { Stock.AtLevel(it) }
            ?: Stock.Amount(batches.sumOf { it.amount ?: 0.0 }),
        batches = batches,
        lowOnStock = lowOnStock,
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

    private fun prepared(id: Long, name: String, useBy: LocalDate?, location: Location = Location.PANTRY, level: Level = Level.FULL) =
        InventoryEntry.Prepared(
            itemId = id,
            recipeId = 5,
            name = name,
            location = location,
            level = level,
            useBy = useBy,
            useByUserSet = false,
            addedAt = now,
        )

    private fun row(index: Int = 0) = state.rows[index] as KitchenRow.Ingredient

    // ---- Reservations (#40 AC1) ----

    @Test
    fun `a row held for one planned meal says how much and for which day`() = runWithState {
        emitAll(ingredient(1, "Chicken", listOf(batch(10, amount = 800.0))))
        assertNull(row().reserved)

        kitchen.state.value = reservationState(now, listOf(reservation(10, mealId = 3, date = today.plusDays(3), amount = 300.0)))

        assertEquals(ReservedSummary.OneMeal("300 g", today.plusDays(3), today), row().reserved)
    }

    @Test
    fun `a row held for several meals sums them, and each batch says what it holds`() = runWithState {
        kitchen.state.value = reservationState(
            now,
            listOf(
                reservation(10, mealId = 3, date = today.plusDays(1), amount = 300.0),
                reservation(11, mealId = 3, date = today.plusDays(1), amount = 50.0),
                reservation(11, mealId = 4, date = today.plusDays(2), amount = 100.0),
            ),
        )
        emitAll(ingredient(1, "Chicken", listOf(batch(10, amount = 300.0), batch(11, amount = 400.0)), lowOnStock = false))
        viewModel.onToggleExpanded(row().key)

        assertEquals(ReservedSummary.SeveralMeals("450 g", 2), row().reserved)
        assertEquals(
            listOf(ReservedSummary.OneMeal("300 g", today.plusDays(1), today), ReservedSummary.SeveralMeals("150 g", 2)),
            row().batches.map { it.reserved },
        )
    }

    @Test
    fun `rows without reservations, staples and leftovers say nothing is reserved`() = runWithState {
        kitchen.state.value = reservationState(now, listOf(reservation(10, mealId = 3, date = today, amount = 300.0)))
        emitAll(
            ingredient(1, "Chicken", listOf(batch(12, amount = 800.0))),
            ingredient(2, "Salt", listOf(batch(13, level = Level.FULL)), category = pantry),
            leftover(14, "Chili", 2.0, today.plusDays(2)),
        )

        assertTrue(state.rows.filterIsInstance<KitchenRow.Ingredient>().all { it.reserved == null })
    }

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
    fun `a keep-stocked ingredient below its minimum is a low row, and stops being one once restocked`() = runWithState {
        emitAll(ingredient(1, "Milk", listOf(batch(1, amount = 200.0)), lowOnStock = true))
        assertTrue(row().lowOnStock)

        emitAll(ingredient(1, "Milk", listOf(batch(1, amount = 1200.0)), lowOnStock = false))
        assertFalse(row().lowOnStock)
    }

    @Test
    fun `an ingredient low in two locations is low on both rows`() = runWithState {
        emitAll(
            ingredient(1, "Chicken", listOf(batch(1, amount = 100.0)), location = Location.FRIDGE, lowOnStock = true),
            ingredient(1, "Chicken", listOf(batch(2, amount = 100.0)), location = Location.FREEZER, lowOnStock = true),
            ingredient(2, "Olive oil", listOf(batch(3, level = Level.LOW)), location = Location.PANTRY, category = pantry),
        )

        assertEquals(listOf(true, true, false), state.rows.map { (it as KitchenRow.Ingredient).lowOnStock })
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

        assertEquals(40L, (state.rows[0] as KitchenRow.Leftover).itemId)
        assertNull(row(1).itemId)
        assertFalse(row(1).opened)
        assertEquals(20L, row(2).itemId)
        assertTrue(row(2).opened)
        assertEquals(30L, row(3).itemId)
        assertFalse(row(3).opened)
    }

    @Test
    fun `the selected tab is saved and restored`() {
        runWithState { viewModel.onSelectTab(KitchenTab.FREEZER) }

        val restored = KitchenViewModel(savedState, inventory, settings, DayTicker { days }, kitchen)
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
            listOf("1.5 kg", "250 ml", "6 eggs", "2½"),
            state.rows.map { ((it as KitchenRow.Ingredient).quantity as Quantity.Amount).text },
        )
    }

    @Test
    fun `counted amounts read singular up to one and plural above`() {
        assertEquals("1 bulb", formatAmount(1.0, BaseUnit.EACH, "bulb"))
        assertEquals("3 bulbs", formatAmount(3.0, BaseUnit.EACH, "bulb"))
        assertEquals("2 potatoes", formatAmount(2.0, BaseUnit.EACH, "potato"))
        assertEquals("1½ tomatoes", formatAmount(1.5, BaseUnit.EACH, "tomato"))
        assertEquals("2", formatAmount(2.0, BaseUnit.EACH, null))
    }

    @Test
    fun `named units pluralise with the count and global units stay as written`() {
        assertEquals("bulb", countedUnit("bulb", 1.0))
        assertEquals("cloves", countedUnit("clove", 3.0))
        assertEquals("cup", countedUnit("cup", 2.0))
        assertEquals("g", countedUnit("g", 200.0))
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
    @Test
    fun `prepared items show their level, location on All, and use-by`() = runWithState {
        emitAll(
            prepared(1, "Garlic herb marinade", today.plusDays(2), Location.FRIDGE, Level.LOW),
            prepared(2, "Smoky BBQ rub", today.plusDays(180)),
        )

        assertEquals(
            KitchenRow.Prepared(
                key = "prepared-1",
                name = "Garlic herb marinade",
                location = Location.FRIDGE,
                level = Level.LOW,
                useBy = useByDisplay(today.plusDays(2), today, 2),
                itemId = 1,
            ),
            state.rows[0],
        )
        assertEquals(UseByStatus.USE_SOON, state.rows[0].useBy?.status)
        assertEquals(UseByStatus.FINE, state.rows[1].useBy?.status)

        viewModel.onSelectTab(KitchenTab.PANTRY)
        inventory.inventory(Location.PANTRY).emit(listOf(prepared(2, "Smoky BBQ rub", today.plusDays(180))))
        assertNull(state.rows.single().location)
    }

    @Test
    fun `prepared items get a Made ahead section after Leftovers, and sort in by use-by`() = runWithState {
        emitAll(
            ingredient(1, "Apples", listOf(batch(1, amount = 500.0, useBy = today.plusDays(10))), category = produce),
            leftover(2, "Chili", 2.0, today.plusDays(2)),
            prepared(3, "Garlic herb marinade", today.plusDays(1), Location.FRIDGE),
            prepared(4, "Smoky BBQ rub", today.plusDays(180)),
        )

        assertEquals(
            listOf(SectionHeader.Leftovers, SectionHeader.MadeAhead, SectionHeader.Category("Produce")),
            state.sections.map { it.header },
        )
        assertEquals(
            listOf(listOf("Chili"), listOf("Garlic herb marinade", "Smoky BBQ rub"), listOf("Apples")),
            state.sections.map { section -> section.rows.map { it.name } },
        )
        assertEquals(state.sections.size, state.sections.map { it.key }.toSet().size)

        viewModel.onSortChange(KitchenSort.USE_BY)
        assertEquals(listOf("Garlic herb marinade", "Chili", "Apples", "Smoky BBQ rub"), names())
    }

    private fun names() = state.rows.map { it.name }

    @Test
    fun `a snack's servings are a leftover row under Leftovers, not Made ahead`() = runWithState {
        emitAll(
            leftover(2, "Chili", 2.0, today.plusDays(2)),
            prepared(3, "Smoky BBQ rub", today.plusDays(180)),
            InventoryEntry.Prepared(
                itemId = 4,
                recipeId = 6,
                name = "Protein balls",
                location = Location.FRIDGE,
                level = null,
                servings = 11.0,
                useBy = today.plusDays(4),
                useByUserSet = false,
                addedAt = now,
            ),
        )

        assertEquals(listOf(SectionHeader.Leftovers, SectionHeader.MadeAhead), state.sections.map { it.header })
        assertEquals(listOf(listOf("Chili", "Protein balls"), listOf("Smoky BBQ rub")), state.sections.map { s -> s.rows.map { it.name } })
        val balls = state.sections.first().rows.last() as KitchenRow.Leftover
        assertEquals("11", balls.portions)
        assertEquals(4L, balls.itemId)
    }

    @Test
    fun `sorts by category by default, Leftovers first, then categories in store order`() = runWithState {
        emitAll(
            ingredient(1, "Apples", listOf(batch(1, amount = 500.0)), category = produce),
            leftover(2, "Chili", 2.0, today.plusDays(2)),
            ingredient(3, "Chicken", listOf(batch(3, amount = 500.0, useBy = today))),
            ingredient(4, "Rice", listOf(batch(4, amount = 1000.0)), category = pantry),
            ingredient(5, "Salt", listOf(batch(5, level = Level.OUT)), Location.PANTRY, category = pantry),
            ingredient(6, "Spinach", listOf(batch(6, amount = 100.0)), category = produce),
        )

        assertEquals(KitchenSort.CATEGORY, state.sort)
        assertEquals(
            listOf(SectionHeader.Leftovers, SectionHeader.Category("Produce"), SectionHeader.Category("Meat"), SectionHeader.Category("Pantry staples")),
            state.sections.map { it.header },
        )
        assertEquals(
            listOf(listOf("Chili"), listOf("Apples", "Spinach"), listOf("Chicken"), listOf("Rice", "Salt")),
            state.sections.map { section -> section.rows.map { it.name } },
        )
        assertEquals(state.sections.size, state.sections.map { it.key }.toSet().size)
    }

    @Test
    fun `categories with the same sort order are ordered by name`() = runWithState {
        emitAll(
            ingredient(1, "Tofu", listOf(batch(1, amount = 1.0)), category = CategoryRef(9, "Vegan", 3)),
            ingredient(2, "Bread", listOf(batch(2, amount = 1.0)), category = CategoryRef(8, "Bakery", 3)),
        )

        assertEquals(listOf(SectionHeader.Category("Bakery"), SectionHeader.Category("Vegan")), state.sections.map { it.header })
    }

    @Test
    fun `sorting by use-by puts the soonest first, then never-expiring, then Out staples`() = runWithState {
        emitAll(
            ingredient(1, "Apples", listOf(batch(1, amount = 500.0, useBy = today.plusDays(10))), category = produce),
            leftover(2, "Chili", 2.0, today.plusDays(2)),
            ingredient(3, "Honey", listOf(batch(3, amount = 500.0, useBy = null)), category = pantry),
            ingredient(4, "Mustard", listOf(batch(4, level = Level.OUT, useBy = today.minusDays(9))), category = pantry),
            ingredient(5, "Rice", listOf(batch(5, amount = 1000.0, useBy = null)), category = pantry),
            ingredient(6, "Salt", listOf(batch(6, level = Level.OUT, useBy = null)), category = pantry),
            ingredient(7, "Spinach", listOf(batch(7, amount = 100.0, useBy = today.minusDays(1))), category = produce),
            ingredient(8, "Yogurt", listOf(batch(8, amount = 500.0, useBy = today.plusDays(2)))),
        )

        viewModel.onSortChange(KitchenSort.USE_BY)

        assertEquals(KitchenSort.USE_BY, state.sort)
        assertEquals(1, state.sections.size)
        assertNull(state.sections.single().header)
        assertEquals(listOf("Spinach", "Chili", "Yogurt", "Apples", "Honey", "Rice", "Mustard", "Salt"), names())
    }

    @Test
    fun `use-by sort uses an ingredient's earliest batch`() = runWithState {
        emitAll(
            ingredient(1, "Chicken", listOf(batch(1, amount = 400.0, useBy = today.plusDays(1)), batch(2, amount = 1.0, useBy = today.plusDays(9)))),
            ingredient(2, "Beef", listOf(batch(3, amount = 400.0, useBy = today.plusDays(3)))),
        )

        viewModel.onSortChange(KitchenSort.USE_BY)

        assertEquals(listOf("Chicken", "Beef"), names())
    }

    @Test
    fun `an empty kitchen has no sections in either sort`() = runWithState {
        emitAll()
        assertEquals(emptyList<KitchenSection>(), state.sections)

        viewModel.onSortChange(KitchenSort.USE_BY)
        assertEquals(emptyList<KitchenSection>(), state.sections)
    }

    @Test
    fun `the sort stays when switching tabs and is saved and restored`() {
        runWithState {
            viewModel.onSortChange(KitchenSort.USE_BY)
            viewModel.onSelectTab(KitchenTab.PANTRY)
            inventory.inventory(Location.PANTRY).emit(emptyList())
            assertEquals(KitchenSort.USE_BY, state.sort)
        }

        val restored = KitchenViewModel(savedState, inventory, settings, DayTicker { days }, kitchen)
        assertEquals(KitchenSort.USE_BY, restored.uiState.value.sort)
    }

    @Test
    fun `searching passes the trimmed query for the selected location`() = runWithState {
        emitAll()
        assertEquals(listOf(""), inventory.requestedQueries)

        viewModel.onOpenSearch()
        assertTrue(state.searching)
        viewModel.onQueryChange(" chi ")

        assertEquals(" chi ", viewModel.query)
        testScheduler.runCurrent()
        assertEquals(null to "chi", inventory.requested.last() to inventory.requestedQueries.last())

        viewModel.onSelectTab(KitchenTab.FRIDGE)
        testScheduler.runCurrent()
        assertEquals(Location.FRIDGE to "chi", inventory.requested.last() to inventory.requestedQueries.last())
    }

    @Test
    fun `typing keeps the current rows until the results arrive, and results keep the sort`() = runWithState {
        val chili = leftover(2, "Chili", 2.0, null)
        val chicken = ingredient(1, "Chicken", listOf(batch(1, amount = 500.0)))
        emitAll(chicken, chili, ingredient(3, "Apples", listOf(batch(3, amount = 1.0)), category = produce))

        viewModel.onOpenSearch()
        viewModel.onQueryChange("chi")
        assertTrue("no loading for a new query", state.isLoaded)

        emitAll(chicken, chili)
        assertEquals("chi", state.query)
        assertEquals(listOf(SectionHeader.Leftovers, SectionHeader.Category("Meat")), state.sections.map { it.header })
    }

    @Test
    fun `no matches is an empty list carrying the query`() = runWithState {
        emitAll(ingredient(1, "Chicken", listOf(batch(1, amount = 500.0))))

        viewModel.onOpenSearch()
        viewModel.onQueryChange("saffron ")
        emitAll()

        assertTrue(state.isLoaded)
        assertEquals("saffron", state.query)
        assertEquals(emptyList<KitchenSection>(), state.sections)
    }

    @Test
    fun `closing search clears the query and shows the full list`() = runWithState {
        emitAll()
        viewModel.onOpenSearch()
        viewModel.onQueryChange("chi")

        viewModel.onCloseSearch()

        assertFalse(state.searching)
        assertEquals("", viewModel.query)
        assertEquals("", inventory.requestedQueries.last())
        assertEquals("", state.query)
    }

    @Test
    fun `an open search is saved and restored`() {
        runWithState {
            viewModel.onOpenSearch()
            viewModel.onQueryChange("chi")
        }

        val restored = KitchenViewModel(savedState, inventory, settings, DayTicker { days }, kitchen)
        assertTrue(restored.uiState.value.searching)
        assertEquals("chi", restored.query)
    }

    // ---- Undo of a change returned by the item screen ------------------------------------------

    private val usedAll = UndoableAction("Used all milk", "use-1")

    @Test
    fun `a returned change is offered for undo, and survives a restart`() = runWithState {
        viewModel.onUndoable(usedAll)
        assertEquals(usedAll, viewModel.undoAction)

        val restored = KitchenViewModel(savedState, inventory, settings, DayTicker { days }, kitchen)
        assertEquals(usedAll, restored.undoAction)
    }

    @Test
    fun `undo undoes the change and stops offering it`() = runWithState {
        val problems = mutableListOf<UndoProblem>()
        val collector = launch { viewModel.undoProblems.collect { problems += it } }
        viewModel.onUndoable(usedAll)
        viewModel.onUndo("use-1")
        testScheduler.runCurrent()

        assertEquals(listOf("use-1"), inventory.undos)
        assertNull(viewModel.undoAction)
        assertTrue(problems.isEmpty())
        collector.cancel()
    }

    @Test
    fun `undo that can't be done says why`() = runWithState {
        val problems = mutableListOf<UndoProblem>()
        val collector = launch { viewModel.undoProblems.collect { problems += it } }
        inventory.onUndo = { UndoResult.Superseded }
        viewModel.onUndo("a")
        testScheduler.runCurrent()
        inventory.onUndo = { UndoResult.NotFound }
        viewModel.onUndo("b")
        testScheduler.runCurrent()

        assertEquals(listOf(UndoProblem.SUPERSEDED, UndoProblem.ALREADY_UNDONE), problems)
        collector.cancel()
    }

    @Test
    fun `the change is no longer offered once its snackbar has gone`() = runWithState {
        viewModel.onUndoable(usedAll)
        viewModel.onUndoDismissed()

        assertNull(viewModel.undoAction)
        assertNull(KitchenViewModel(savedState, inventory, settings, DayTicker { days }, kitchen).undoAction)
    }

    // Use-soon banner

    private fun dueItem(id: Long, useBy: LocalDate) = UseSoonItem(
        itemId = id,
        kind = InventoryKind.INGREDIENT,
        ingredientId = id,
        mealId = null,
        name = "Item $id",
        location = Location.FRIDGE,
        quantity = UseSoonQuantity.Amount(100.0, BaseUnit.GRAM, null),
        useBy = useBy,
        useByUserSet = false,
        openedAt = null,
    )

    @Test
    fun `no banner until the count loads`() = runWithState {
        emitAll(ingredient(1, "Rice", listOf(batch(1, amount = 500.0))))

        assertTrue(state.isLoaded)
        assertNull(state.useSoon)
    }

    @Test
    fun `the banner counts the whole kitchen's use soon and past use-by`() = runWithState {
        viewModel.onSelectTab(KitchenTab.PANTRY)
        inventory.inventory(Location.PANTRY).emit(emptyList())
        inventory.useSoon(today).emit(
            UseSoonList(listOf(dueItem(1, today), dueItem(2, today.plusDays(1))), listOf(dueItem(3, today.minusDays(1)))),
        )

        assertEquals(UseSoonCount(useSoon = 2, pastUseBy = 1), state.useSoon)
    }

    @Test
    fun `no banner when nothing needs using soon`() = runWithState {
        emitAll()
        inventory.useSoon(today).emit(UseSoonList(emptyList(), emptyList()))

        assertNull(state.useSoon)
    }

    @Test
    fun `a new day asks for that day's count`() = runWithState {
        emitAll()
        inventory.useSoon(today).emit(UseSoonList(listOf(dueItem(1, today)), emptyList()))
        val tomorrow = today.plusDays(1)
        inventory.useSoon(tomorrow).emit(UseSoonList(emptyList(), listOf(dueItem(1, today))))

        days.value = tomorrow
        testScheduler.runCurrent()

        assertEquals(listOf(today, tomorrow), inventory.useSoonCountDays)
        assertEquals(UseSoonCount(useSoon = 0, pastUseBy = 1), state.useSoon)
    }

    @Test
    fun `use-by labels move on at midnight`() = runWithState {
        emitAll(ingredient(1, "Milk", listOf(batch(1, amount = 1000.0, useBy = today))))
        assertEquals(UseByLabel.Kind.TODAY, row().useBy?.label?.kind)

        days.value = today.plusDays(1)

        assertEquals(UseByStatus.EXPIRED, row().useBy?.status)
        assertEquals(UseByLabel.Kind.EXPIRED_YESTERDAY, row().useBy?.label?.kind)
    }
}
