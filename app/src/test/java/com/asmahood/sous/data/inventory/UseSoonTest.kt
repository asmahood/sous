package com.asmahood.sous.data.inventory

import app.cash.turbine.test
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.SousTestRunner
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The use-soon list: items due within the window, items past their use-by, and the home count. */
@RunWith(SousTestRunner::class)
class UseSoonTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) { f.seed() }

    @After
    fun tearDown() = f.db.close()

    private suspend fun list(today: LocalDate = f.today) = f.repository.observeUseSoon(today).first()

    private suspend fun add(ingredientId: Long, location: Location, amount: Double, useBy: LocalDate) =
        f.repository.addItem(InventoryAdd(ingredientId, location, AddQuantity.Exact(amount, baseUnitOf(ingredientId)), useBy = useBy)).outcome().itemId

    /** The base unit to add [ingredientId] in; null (a plain count) for counted ingredients. */
    private fun baseUnitOf(ingredientId: Long): String? = when (ingredientId) {
        f.chicken -> "g"
        f.salsa -> "ml"
        else -> null
    }

    private suspend fun addLevel(ingredientId: Long, location: Location, level: Level, useBy: LocalDate) =
        f.repository.addItem(InventoryAdd(ingredientId, location, AddQuantity.AtLevel(level), useBy = useBy)).outcome().itemId

    private suspend fun leftover(name: String, useBy: LocalDate, portions: Double = 2.0): Long {
        val id = f.leftover(name, portions)
        f.db.inventoryItemDao().update(checkNotNull(f.item(id)).copy(useBy = useBy))
        return id
    }

    private fun day(offset: Long): LocalDate = f.today.plusDays(offset)

    private fun List<UseSoonItem>.ids() = map { it.itemId }

    @Test
    fun `items due today through the window are use soon, later ones are left out`() = runTest(dispatcher) {
        val today = add(f.chicken, Location.FRIDGE, 500.0, day(0))
        val tomorrow = add(f.chicken, Location.FRIDGE, 400.0, day(1))
        val edge = add(f.chicken, Location.FRIDGE, 300.0, day(2))
        add(f.chicken, Location.FRIDGE, 200.0, day(3))

        val result = list()

        assertEquals(listOf(today, tomorrow, edge), result.useSoon.ids())
        assertEquals(emptyList<UseSoonItem>(), result.pastUseBy)
    }

    @Test
    fun `an always-on-hand ingredient's batches are never use soon, but stay listed as not counted`() = runTest(dispatcher) {
        val soon = add(f.salsa, Location.FRIDGE, 250.0, day(1))
        val past = add(f.salsa, Location.FRIDGE, 100.0, day(-1))
        val chicken = add(f.chicken, Location.FRIDGE, 300.0, day(1))
        val salsa = checkNotNull(f.db.ingredientDao().getById(f.salsa))
        f.db.ingredientDao().update(salsa.copy(trackingMode = TrackingMode.ALWAYS_ON_HAND, keepStockedMin = null))

        val result = list()

        assertEquals(listOf(chicken), result.useSoon.ids())
        assertEquals(emptyList<UseSoonItem>(), result.pastUseBy)
        val entries = f.repository.observeInventory(null).first().filterIsInstance<InventoryEntry.Ingredient>()
        assertEquals(true, entries.single { it.ingredientId == f.salsa }.alwaysOnHand)
        assertEquals(false, entries.single { it.ingredientId == f.chicken }.alwaysOnHand)
        assertEquals(setOf(soon, past), entries.single { it.ingredientId == f.salsa }.batches.map { it.itemId }.toSet())
    }

    @Test
    fun `items before today are past use-by, separately and most overdue first`() = runTest(dispatcher) {
        val yesterday = add(f.chicken, Location.FRIDGE, 500.0, day(-1))
        val lastWeek = add(f.salsa, Location.FRIDGE, 250.0, day(-7))
        val soon = add(f.chicken, Location.FRIDGE, 300.0, day(1))

        val result = list()

        assertEquals(listOf(soon), result.useSoon.ids())
        assertEquals(listOf(lastWeek, yesterday), result.pastUseBy.ids())
    }

    @Test
    fun `an ingredient row carries what the screen shows`() = runTest(dispatcher) {
        val id = add(f.garlic, Location.PANTRY, 3.0, day(1))

        assertEquals(
            UseSoonItem(
                itemId = id,
                kind = InventoryKind.INGREDIENT,
                ingredientId = f.garlic,
                mealId = null,
                name = "Garlic",
                location = Location.PANTRY,
                quantity = UseSoonQuantity.Amount(3.0, BaseUnit.EACH, "bulb"),
                useBy = day(1),
                useByUserSet = true,
                openedAt = null,
            ),
            list().useSoon.single(),
        )
    }

    @Test
    fun `leftovers are listed with their portions`() = runTest(dispatcher) {
        val id = leftover("Chili", day(1), portions = 3.0)

        val item = list().useSoon.single()

        assertEquals(id, item.itemId)
        assertEquals(InventoryKind.LEFTOVER, item.kind)
        assertEquals(null, item.ingredientId)
        assertEquals("Chili", item.name)
        assertEquals(Location.FRIDGE, item.location)
        assertEquals(UseSoonQuantity.Portions(3.0), item.quantity)
    }

    @Test
    fun `same use-by is ordered by name, then location`() = runTest(dispatcher) {
        val salsaFridge = add(f.salsa, Location.FRIDGE, 100.0, day(1))
        val salsaPantry = add(f.salsa, Location.PANTRY, 100.0, day(1))
        val chili = leftover("chili", day(1))
        val chicken = add(f.chicken, Location.FRIDGE, 100.0, day(1))
        val earlier = add(f.salsa, Location.FRIDGE, 50.0, day(0))

        assertEquals(listOf(earlier, chicken, chili, salsaPantry, salsaFridge), list().useSoon.ids())
    }

    @Test
    fun `level items are listed unless Out`() = runTest(dispatcher) {
        val low = addLevel(f.oil, Location.PANTRY, Level.LOW, day(1))
        addLevel(f.soySauce, Location.PANTRY, Level.OUT, day(1))
        addLevel(f.soySauce, Location.FRIDGE, Level.OUT, day(-1))

        val result = list()

        assertEquals(listOf(low), result.useSoon.ids())
        assertEquals(UseSoonQuantity.AtLevel(Level.LOW), result.useSoon.single().quantity)
        assertEquals(emptyList<UseSoonItem>(), result.pastUseBy)
    }

    @Test
    fun `items with no use-by and empty batches never appear`() = runTest(dispatcher) {
        f.repository.addItem(InventoryAdd(f.salt, Location.PANTRY, AddQuantity.AtLevel(Level.FULL)))
        val empty = add(f.chicken, Location.FRIDGE, 100.0, day(1))
        f.db.inventoryItemDao().update(checkNotNull(f.item(empty)).copy(amount = 0.0))

        assertEquals(UseSoonList(emptyList(), emptyList()), list())
    }

    @Test
    fun `only the batch due soon is listed when an ingredient has several`() = runTest(dispatcher) {
        val soon = add(f.salsa, Location.FRIDGE, 100.0, day(2))
        add(f.salsa, Location.FRIDGE, 500.0, day(30))

        assertEquals(listOf(soon), list().useSoon.ids())
    }

    @Test
    fun `the window follows the setting`() = runTest(dispatcher) {
        val inTwo = add(f.chicken, Location.FRIDGE, 100.0, day(2))
        val inFive = add(f.chicken, Location.FRIDGE, 100.0, day(5))
        val todayItem = add(f.chicken, Location.FRIDGE, 100.0, day(0))

        f.repository.observeUseSoon(f.today).test {
            assertEquals(listOf(todayItem, inTwo), awaitItem().useSoon.ids())
            f.settings.setUseSoonWindowDays(5)
            assertEquals(listOf(todayItem, inTwo, inFive), awaitItem().useSoon.ids())
            f.settings.setUseSoonWindowDays(0)
            assertEquals(listOf(todayItem), awaitItem().useSoon.ids())
        }
    }

    @Test
    fun `today is the caller's, so a later day reclassifies the same item`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 100.0, day(3))

        assertEquals(UseSoonList(emptyList(), emptyList()), list(today = day(0)))
        assertEquals(listOf(id), list(today = day(1)).useSoon.ids())
        assertEquals(listOf(id), list(today = day(3)).useSoon.ids())
        assertEquals(listOf(id), list(today = day(4)).pastUseBy.ids())
    }

    @Test
    fun `items leave the list when used, thrown out or given a later use-by`() = runTest(dispatcher) {
        val used = add(f.chicken, Location.FRIDGE, 100.0, day(1))
        val thrown = add(f.salsa, Location.FRIDGE, 100.0, day(-1))
        val stillGood = add(f.salsa, Location.PANTRY, 100.0, day(-2))

        f.repository.observeUseSoon(f.today).test {
            val first = awaitItem()
            assertEquals(listOf(used), first.useSoon.ids())
            assertEquals(listOf(stillGood, thrown), first.pastUseBy.ids())

            f.repository.useAll(used)
            assertEquals(UseSoonList(emptyList(), first.pastUseBy), awaitItem())

            f.repository.throwOut(thrown, DiscardReason.EXPIRED)
            assertEquals(listOf(stillGood), awaitItem().pastUseBy.ids())

            f.repository.setUseBy(stillGood, day(10))
            assertEquals(UseSoonList(emptyList(), emptyList()), awaitItem())
        }
    }

    @Test
    fun `the count includes past use-by items`() = runTest(dispatcher) {
        add(f.chicken, Location.FRIDGE, 100.0, day(0))
        add(f.chicken, Location.FRIDGE, 100.0, day(1))
        leftover("Chili", day(-1))

        val count = f.repository.observeUseSoonCount(f.today).first()

        assertEquals(UseSoonCount(useSoon = 2, pastUseBy = 1), count)
        assertEquals(3, count.total)
    }

    @Test
    fun `the count emits only when it changes`() = runTest(dispatcher) {
        val soon = add(f.chicken, Location.FRIDGE, 100.0, day(1))

        f.repository.observeUseSoonCount(f.today).test {
            assertEquals(UseSoonCount(1, 0), awaitItem())
            // Changes that leave the sizes alone: a later item, and the listed one's amount.
            add(f.salsa, Location.FRIDGE, 100.0, day(20))
            f.repository.useSome(soon, 50.0, "g")
            add(f.salsa, Location.FRIDGE, 100.0, day(-1))
            assertEquals(UseSoonCount(1, 1), awaitItem())
            expectNoEvents()
        }
    }

    @Test
    fun `an empty kitchen has nothing to use soon`() = runTest(dispatcher) {
        val result = list()
        assertTrue(result.useSoon.isEmpty() && result.pastUseBy.isEmpty())
        assertEquals(0, f.repository.observeUseSoonCount(f.today).first().total)
    }
}
