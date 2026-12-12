package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.catalog.assertThrowsIllegalArgument
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.SousTestRunner
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Setting an exact batch's amount, using some or all of it, and setting a level item's level. */
@RunWith(SousTestRunner::class)
class AdjustItemTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        // The fixture's ingredients are kept stocked at 1 base unit; only the keep-stocked tests want that.
        listOf(f.chicken, f.garlic, f.salsa, f.cannedTomatoes).forEach { f.keepStocked(it, null) }
    }

    @After
    fun tearDown() = f.db.close()

    private suspend fun addChicken(grams: Double = 500.0, location: Location = Location.FRIDGE, useBy: LocalDate? = null) =
        f.repository.addItem(InventoryAdd(f.chicken, location, AddQuantity.Exact(grams, "g"), useBy = useBy)).outcome().itemId

    private suspend fun addGarlic(bulbs: Double) =
        f.repository.addItem(InventoryAdd(f.garlic, Location.PANTRY, AddQuantity.Exact(bulbs, null))).outcome().itemId

    private suspend fun addOil(level: Level = Level.FULL) =
        f.repository.addItem(InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel(level))).outcome().itemId

    private suspend fun addEvent(itemId: Long) = f.events(itemId).first()

    // Set amount

    @Test
    fun `setting an amount converts it and logs an ADJUST event`() = runTest(dispatcher) {
        val id = addChicken(500.0)
        val before = f.item(id)!!

        val result = f.repository.setAmount(id, 1.2, "kg")

        assertEquals(AdjustResult.Updated(id, removed = false, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertEquals(before.copy(amount = 1200.0), f.item(id))
        val event = f.events(id).last()
        assertEquals(EventType.ADJUST, event.type)
        assertEquals(f.now, event.occurredAt)
        assertEquals(f.chicken, event.ingredientId)
        assertEquals(700.0, event.amountDelta!!, 1e-9)
        assertNull(event.levelAfter)
        assertNull(event.locationFrom)
        assertNull(event.locationTo)
        assertEquals(before.toModel(), event.itemSnapshot)
        assertNotEquals(addEvent(id).actionId, event.actionId)
    }

    @Test
    fun `an ingredient unit converts with its factor`() = runTest(dispatcher) {
        val id = addGarlic(2.0)

        f.repository.setAmount(id, 5.0, "clove")

        assertEquals(0.5, f.item(id)!!.amount!!, 1e-9)
    }

    @Test
    fun `a unit with no known factor saves nothing`() = runTest(dispatcher) {
        val id = addChicken(500.0)

        val result = f.repository.setAmount(id, 2.0, "cup")

        assertEquals(AdjustResult.NeedsConversion("cup", BaseUnit.GRAM), result)
        assertEquals(500.0, f.item(id)!!.amount!!, 1e-9)
        assertEquals(1, f.count("inventory_event"))
    }

    @Test
    fun `setting zero removes the batch`() = runTest(dispatcher) {
        val id = addChicken(500.0)
        val before = f.item(id)!!

        val result = f.repository.setAmount(id, 0.0, "cup")

        assertEquals(AdjustResult.Updated(id, removed = true, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertNull(f.item(id))
        val event = f.lastEvent()
        assertEquals(EventType.ADJUST, event.type)
        assertEquals(-500.0, event.amountDelta!!, 1e-9)
        assertEquals(before.toModel(), event.itemSnapshot)
        assertEquals(f.chicken, event.ingredientId)
    }

    @Test
    fun `setting the amount it already has saves nothing`() = runTest(dispatcher) {
        val id = addChicken(500.0)

        val result = f.repository.setAmount(id, 0.5, "kg")

        assertEquals(AdjustResult.Updated(id, removed = false, lowOnStock = false, actionId = null), result)
        assertEquals(1, f.count("inventory_event"))
    }

    // Used some

    @Test
    fun `using some subtracts it in another unit and logs a USE event`() = runTest(dispatcher) {
        val id = addChicken(1000.0)
        val before = f.item(id)!!

        val result = f.repository.useSome(id, 0.25, "kg")

        assertEquals(AdjustResult.Updated(id, removed = false, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertEquals(before.copy(amount = 750.0), f.item(id))
        val event = f.events(id).last()
        assertEquals(EventType.USE, event.type)
        assertEquals(-250.0, event.amountDelta!!, 1e-9)
        assertEquals(before.toModel(), event.itemSnapshot)
        assertNotEquals(addEvent(id).actionId, event.actionId)
    }

    @Test
    fun `using more than the batch holds empties it`() = runTest(dispatcher) {
        val id = addChicken(300.0)

        val result = f.repository.useSome(id, 500.0, "g")

        assertEquals(AdjustResult.Updated(id, removed = true, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertNull(f.item(id))
        assertEquals(-300.0, f.lastEvent().amountDelta!!, 1e-9)
    }

    @Test
    fun `a rounding remainder counts as empty`() = runTest(dispatcher) {
        val id = addGarlic(0.3)

        val result = f.repository.useSome(id, 3.0, "clove")

        assertEquals(AdjustResult.Updated(id, removed = true, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertNull(f.item(id))
    }

    @Test
    fun `using some in a unit with no known factor saves nothing`() = runTest(dispatcher) {
        val id = addChicken(500.0)

        assertEquals(AdjustResult.NeedsConversion("cup", BaseUnit.GRAM), f.repository.useSome(id, 1.0, "cup"))
        assertEquals(500.0, f.item(id)!!.amount!!, 1e-9)
        assertEquals(1, f.count("inventory_event"))
    }

    @Test
    fun `using some leaves the ingredient's other batches alone`() = runTest(dispatcher) {
        val id = addChicken(500.0)
        val other = addChicken(400.0, Location.FREEZER)
        val otherBefore = f.item(other)

        f.repository.useSome(id, 100.0, "g")

        assertEquals(otherBefore, f.item(other))
    }

    // Used all

    @Test
    fun `using all removes the batch and logs a USE event`() = runTest(dispatcher) {
        val id = addChicken(500.0)
        val before = f.item(id)!!

        val result = f.repository.useAll(id)

        assertEquals(AdjustResult.Updated(id, removed = true, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertNull(f.item(id))
        val event = f.lastEvent()
        assertEquals(EventType.USE, event.type)
        assertEquals(-500.0, event.amountDelta!!, 1e-9)
        assertEquals(before.toModel(), event.itemSnapshot)
        assertEquals(id, event.itemSnapshot!!.id)
        assertEquals(f.chicken, event.ingredientId)
        assertTrue(f.repository.observeInventoryNow().none { it is InventoryEntry.Ingredient && it.ingredientId == f.chicken })
    }

    @Test
    fun `using all of a leftover removes it and logs a USE event with its portions`() = runTest(dispatcher) {
        val id = f.leftover(portions = 3.0)
        val before = f.item(id)!!

        val result = f.repository.useAll(id)

        assertEquals(AdjustResult.Updated(id, removed = true, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertNull(f.item(id))
        val event = f.lastEvent()
        assertEquals(EventType.USE, event.type)
        assertEquals(-3.0, event.amountDelta!!, 1e-9)
        assertNull(event.ingredientId)
        assertEquals(before.toModel(), event.itemSnapshot)
    }

    @Test
    fun `using all of a level item sets it to Out, keeps it listed and logs a USE event`() = runTest(dispatcher) {
        val id = addOil(Level.LOW)
        val before = f.item(id)!!

        val result = f.repository.useAll(id)

        assertEquals(AdjustResult.Updated(id, removed = false, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertEquals(before.copy(level = Level.OUT), f.item(id))
        val event = f.events(id).last()
        assertEquals(EventType.USE, event.type)
        assertEquals(Level.OUT, event.levelAfter)
        assertNull(event.amountDelta)
        assertEquals(before.toModel(), event.itemSnapshot)
        val entry = f.repository.observeInventoryNow().filterIsInstance<InventoryEntry.Ingredient>().single { it.ingredientId == f.oil }
        assertEquals(Stock.AtLevel(Level.OUT), entry.stock)
    }

    @Test
    fun `using all of a level item that is already Out saves nothing`() = runTest(dispatcher) {
        val id = addOil(Level.OUT)

        val result = f.repository.useAll(id)

        assertEquals(AdjustResult.Updated(id, removed = false, lowOnStock = false, actionId = null), result)
        assertEquals(1, f.count("inventory_event"))
    }

    // Set level

    @Test
    fun `setting a level logs an ADJUST event`() = runTest(dispatcher) {
        val id = addOil(Level.FULL)
        val before = f.item(id)!!

        val result = f.repository.setLevel(id, Level.LOW)

        assertEquals(AdjustResult.Updated(id, removed = false, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertEquals(before.copy(level = Level.LOW), f.item(id))
        val event = f.events(id).last()
        assertEquals(EventType.ADJUST, event.type)
        assertEquals(Level.LOW, event.levelAfter)
        assertNull(event.amountDelta)
        assertEquals(before.toModel(), event.itemSnapshot)
        assertNotEquals(addEvent(id).actionId, event.actionId)
    }

    @Test
    fun `an Out item stays listed`() = runTest(dispatcher) {
        val id = addOil(Level.LOW)

        f.repository.setLevel(id, Level.OUT)

        assertEquals(Level.OUT, f.item(id)!!.level)
        val entry = f.repository.observeInventoryNow().filterIsInstance<InventoryEntry.Ingredient>().single { it.ingredientId == f.oil }
        assertEquals(Stock.AtLevel(Level.OUT), entry.stock)
    }

    @Test
    fun `setting the level it already has saves nothing`() = runTest(dispatcher) {
        val id = addOil(Level.FULL)

        f.repository.setLevel(id, Level.FULL)

        assertEquals(1, f.count("inventory_event"))
    }

    @Test
    fun `each change is its own action`() = runTest(dispatcher) {
        val id = addChicken(1000.0)

        f.repository.useSome(id, 100.0, "g")
        f.repository.setAmount(id, 500.0, "g")
        f.repository.useSome(id, 100.0, "g")

        assertEquals(4, f.events(id).map { it.actionId }.toSet().size)
    }

    // Use soon

    @Test
    fun `was_use_soon records whether the item was in the use-soon window`() = runTest(dispatcher) {
        f.settings.setUseSoonWindowDays(3)
        val soon = addChicken(useBy = f.today.plusDays(3))
        val later = addChicken(useBy = f.today.plusDays(4))
        val expired = addChicken(useBy = f.today.minusDays(1))
        val today = addChicken(useBy = f.today)

        listOf(soon, later, expired, today).forEach { f.repository.useSome(it, 100.0, "g") }

        assertTrue(f.events(soon).last().wasUseSoon)
        assertFalse(f.events(later).last().wasUseSoon)
        assertFalse(f.events(expired).last().wasUseSoon)
        assertTrue(f.events(today).last().wasUseSoon)
    }

    @Test
    fun `was_use_soon uses the window from settings at the time`() = runTest(dispatcher) {
        f.settings.setUseSoonWindowDays(3)
        val id = addChicken(useBy = f.today.plusDays(5))

        f.repository.useSome(id, 100.0, "g")
        f.settings.setUseSoonWindowDays(5)
        f.repository.useSome(id, 100.0, "g")

        val (_, first, second) = f.events(id)
        assertFalse(first.wasUseSoon)
        assertTrue(second.wasUseSoon)
    }

    @Test
    fun `was_use_soon is set when the batch is removed and false for never-expiring items`() = runTest(dispatcher) {
        val chicken = addChicken(useBy = f.today.plusDays(1))
        val salt = f.repository.addItem(InventoryAdd(f.salt, Location.PANTRY, AddQuantity.AtLevel())).outcome().itemId

        f.repository.useAll(chicken)
        assertTrue(f.lastEvent().wasUseSoon)
        f.repository.setLevel(salt, Level.LOW)
        assertFalse(f.lastEvent().wasUseSoon)
    }

    // Invalid calls

    @Test
    fun `a missing item is not found`() = runTest(dispatcher) {
        assertEquals(AdjustResult.ItemNotFound, f.repository.setAmount(999, 1.0, null))
        assertEquals(AdjustResult.ItemNotFound, f.repository.useSome(999, 1.0, null))
        assertEquals(AdjustResult.ItemNotFound, f.repository.useAll(999))
        assertEquals(AdjustResult.ItemNotFound, f.repository.setLevel(999, Level.OUT))
    }

    @Test
    fun `calls that don't fit the item throw`() = runTest(dispatcher) {
        val chicken = addChicken()
        val oil = addOil()
        val leftover = f.leftover()

        assertThrowsIllegalArgument { f.repository.setAmount(oil, 1.0, null) }
        assertThrowsIllegalArgument { f.repository.useSome(oil, 1.0, null) }
        assertThrowsIllegalArgument { f.repository.setLevel(chicken, Level.LOW) }
        assertThrowsIllegalArgument { f.repository.setAmount(leftover, 1.0, null) }
        assertThrowsIllegalArgument { f.repository.setAmount(chicken, -1.0, "g") }
        assertThrowsIllegalArgument { f.repository.setAmount(chicken, Double.NaN, "g") }
        assertThrowsIllegalArgument { f.repository.useSome(chicken, 0.0, "g") }
        assertThrowsIllegalArgument { f.repository.useSome(chicken, Double.POSITIVE_INFINITY, "g") }
        assertEquals(2, f.count("inventory_event"))
    }
}

private suspend fun InventoryRepository.observeInventoryNow() = observeInventory(location = null).first()
