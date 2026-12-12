package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.catalog.assertThrowsIllegalArgument
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.SousTestRunner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Marking an item opened: after-opening use-by, moving, partial opens and level merges. */
@RunWith(SousTestRunner::class)
class MarkOpenedTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) { f.seed() }

    @After
    fun tearDown() = f.db.close()

    private suspend fun add(ingredientId: Long, location: Location, amount: Double, unit: String? = null) =
        f.repository.addItem(InventoryAdd(ingredientId, location, AddQuantity.Exact(amount, unit))).outcome().itemId

    private suspend fun addLevel(ingredientId: Long, location: Location, level: Level = Level.FULL) =
        f.repository.addItem(InventoryAdd(ingredientId, location, AddQuantity.AtLevel(level))).outcome().itemId

    @Test
    fun `opening recalculates the use-by from today and moves to the after-opening location`() = runTest(dispatcher) {
        val id = add(f.salsa, Location.PANTRY, 400.0, "ml")
        val before = f.item(id)!!

        val result = f.repository.markOpened(id)

        assertEquals(MarkOpenedResult.Opened(id, f.today.plusDays(14), Location.FRIDGE, actionId = ANY_ACTION), result.anyAction())
        val after = f.item(id)!!
        assertEquals(
            before.copy(location = Location.FRIDGE, useBy = f.today.plusDays(14), openedAt = f.now),
            after,
        )
        val event = f.events(id).last()
        assertEquals(EventType.OPEN, event.type)
        assertEquals(f.now, event.occurredAt)
        assertEquals(f.salsa, event.ingredientId)
        assertEquals(before.toModel(), event.itemSnapshot)
        assertEquals(Location.PANTRY, event.locationFrom)
        assertEquals(Location.FRIDGE, event.locationTo)
        assertNull(event.amountDelta)
        assertEquals(listOf(event), f.actionEvents(event.actionId))
    }

    @Test
    fun `an item already at the after-opening location stays there`() = runTest(dispatcher) {
        val id = add(f.salsa, Location.FRIDGE, 400.0, "ml")

        val result = f.repository.markOpened(id)

        assertEquals(MarkOpenedResult.Opened(id, f.today.plusDays(14), movedTo = null, actionId = ANY_ACTION), result.anyAction())
        assertEquals(Location.FRIDGE, f.item(id)!!.location)
        val event = f.events(id).last()
        assertNull(event.locationFrom)
        assertNull(event.locationTo)
    }

    @Test
    fun `the use-by never gets later than it was`() = runTest(dispatcher) {
        val id = add(f.salsa, Location.PANTRY, 400.0, "ml")
        f.repository.setUseBy(id, f.today.plusDays(3))

        val result = f.repository.markOpened(id)

        assertEquals(MarkOpenedResult.Opened(id, f.today.plusDays(3), Location.FRIDGE, actionId = ANY_ACTION), result.anyAction())
        assertEquals(f.today.plusDays(3), f.item(id)!!.useBy)
    }

    @Test
    fun `opening replaces a user-set use-by`() = runTest(dispatcher) {
        val id = add(f.salsa, Location.PANTRY, 400.0, "ml")
        f.repository.setUseBy(id, f.today.plusDays(100))

        f.repository.markOpened(id)

        val item = f.item(id)!!
        assertEquals(f.today.plusDays(14), item.useBy)
        assertFalse(item.useByUserSet)
    }

    @Test
    fun `items opening doesn't affect are left alone`() = runTest(dispatcher) {
        val chicken = add(f.chicken, Location.FRIDGE, 500.0, "g")
        val salt = addLevel(f.salt, Location.PANTRY)
        val leftover = f.leftover()
        val items = listOf(chicken, salt, leftover).map { f.item(it) }
        val events = f.count("inventory_event")

        for (id in listOf(chicken, salt, leftover)) {
            assertEquals(MarkOpenedResult.Unaffected, f.repository.markOpened(id, amount = 1.0))
        }

        assertEquals(items, listOf(chicken, salt, leftover).map { f.item(it) })
        assertEquals(events, f.count("inventory_event"))
    }

    @Test
    fun `opening twice saves nothing the second time`() = runTest(dispatcher) {
        val id = add(f.salsa, Location.PANTRY, 400.0, "ml")
        f.repository.markOpened(id)
        val item = f.item(id)
        val events = f.count("inventory_event")

        assertEquals(MarkOpenedResult.AlreadyOpened, f.repository.markOpened(id))
        assertEquals(MarkOpenedResult.AlreadyOpened, f.repository.markOpened(id, amount = 100.0))

        assertEquals(item, f.item(id))
        assertEquals(events, f.count("inventory_event"))
    }

    @Test
    fun `an unknown item saves nothing`() = runTest(dispatcher) {
        assertEquals(MarkOpenedResult.ItemNotFound, f.repository.markOpened(999))
        assertEquals(0, f.count("inventory_event"))
    }

    @Test
    fun `an amount that isn't positive and finite is rejected`() = runTest(dispatcher) {
        val id = add(f.cannedTomatoes, Location.PANTRY, 3.0)
        for (amount in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertThrowsIllegalArgument { f.repository.markOpened(id, amount) }
        }
        assertEquals(1, f.count("inventory_event"))
    }

    @Test
    fun `opening part of a batch splits it`() = runTest(dispatcher) {
        val id = add(f.cannedTomatoes, Location.PANTRY, 3.0)
        val before = f.item(id)!!

        val result = f.repository.markOpened(id, amount = 1.0) as MarkOpenedResult.Opened

        assertEquals(f.today.plusDays(5), result.useBy)
        assertEquals(Location.FRIDGE, result.movedTo)
        val rest = f.item(id)!!
        assertEquals(before.copy(amount = 2.0), rest)
        val opened = f.item(result.itemId)!!
        assertEquals(
            before.copy(
                id = result.itemId,
                amount = 1.0,
                location = Location.FRIDGE,
                useBy = f.today.plusDays(5),
                openedAt = f.now,
            ),
            opened,
        )

        val restEvent = f.events(id).last()
        val events = f.actionEvents(restEvent.actionId)
        assertEquals(listOf(EventType.ADJUST, EventType.OPEN), events.map { it.type })
        val (adjust, open) = events
        assertEquals(id, adjust.inventoryItemId)
        assertEquals(-1.0, adjust.amountDelta)
        assertEquals(before.toModel(), adjust.itemSnapshot)
        assertNull(adjust.locationFrom)
        assertEquals(result.itemId, open.inventoryItemId)
        assertEquals(1.0, open.amountDelta)
        assertNull(open.itemSnapshot)
        assertEquals(Location.PANTRY, open.locationFrom)
        assertEquals(Location.FRIDGE, open.locationTo)
    }

    @Test
    fun `a split batch shows in both places`() = runTest(dispatcher) {
        val id = add(f.cannedTomatoes, Location.PANTRY, 3.0)

        f.repository.markOpened(id, amount = 1.0)

        val entries = f.repository.observeInventory(null).first().filterIsInstance<InventoryEntry.Ingredient>()
        assertEquals(
            listOf(Location.PANTRY to Stock.Amount(2.0), Location.FRIDGE to Stock.Amount(1.0)),
            entries.map { it.location to it.stock },
        )
    }

    @Test
    fun `an amount of the whole batch or more opens the whole batch`() = runTest(dispatcher) {
        val whole = add(f.cannedTomatoes, Location.PANTRY, 3.0)
        val more = add(f.cannedTomatoes, Location.PANTRY, 2.0)

        val wholeResult = f.repository.markOpened(whole, amount = 3.0)
        val moreResult = f.repository.markOpened(more, amount = 5.0)

        assertEquals(MarkOpenedResult.Opened(whole, f.today.plusDays(5), Location.FRIDGE, actionId = ANY_ACTION), wholeResult.anyAction())
        assertEquals(MarkOpenedResult.Opened(more, f.today.plusDays(5), Location.FRIDGE, actionId = ANY_ACTION), moreResult.anyAction())
        assertEquals(listOf(3.0, 2.0), f.items(f.cannedTomatoes).map { it.amount })
        assertEquals(2, f.items(f.cannedTomatoes).size)
    }

    @Test
    fun `a level item ignores the amount and moves whole`() = runTest(dispatcher) {
        val id = addLevel(f.soySauce, Location.PANTRY, Level.LOW)

        val result = f.repository.markOpened(id, amount = 1.0)

        assertEquals(MarkOpenedResult.Opened(id, f.today.plusDays(30), Location.FRIDGE, actionId = ANY_ACTION), result.anyAction())
        val item = f.items(f.soySauce).single()
        assertEquals(Location.FRIDGE, item.location)
        assertEquals(Level.LOW, item.level)
        assertEquals(Level.LOW, f.events(id).last().levelAfter)
    }

    @Test
    fun `a level item moving onto another is merged into it`() = runTest(dispatcher) {
        val fridge = addLevel(f.soySauce, Location.FRIDGE, Level.FULL)
        val pantry = addLevel(f.soySauce, Location.PANTRY, Level.LOW)
        val fridgeBefore = f.item(fridge)!!
        val pantryBefore = f.item(pantry)!!

        val result = f.repository.markOpened(pantry)

        assertEquals(MarkOpenedResult.Opened(fridge, f.today.plusDays(30), Location.FRIDGE, actionId = ANY_ACTION), result.anyAction())
        assertEquals(
            listOf(fridgeBefore.copy(level = Level.LOW, useBy = f.today.plusDays(30), openedAt = f.now)),
            f.items(f.soySauce),
        )
        assertNull(f.item(pantry))

        val adjust = f.events(fridge).last()
        val events = f.actionEvents(adjust.actionId)
        assertEquals(listOf(EventType.OPEN, EventType.ADJUST), events.map { it.type })
        val open = events.first()
        assertEquals(pantry, open.inventoryItemId)
        assertEquals(f.soySauce, open.ingredientId)
        assertEquals(pantryBefore.toModel(), open.itemSnapshot)
        assertEquals(Location.PANTRY, open.locationFrom)
        assertEquals(Location.FRIDGE, open.locationTo)
        assertEquals(fridgeBefore.toModel(), adjust.itemSnapshot)
        assertEquals(Level.LOW, adjust.levelAfter)
    }

    @Test
    fun `a merge keeps the earlier use-by and whether it was user-set`() = runTest(dispatcher) {
        val fridge = addLevel(f.soySauce, Location.FRIDGE, Level.FULL)
        f.repository.setUseBy(fridge, f.today.plusDays(10))
        val pantry = addLevel(f.soySauce, Location.PANTRY, Level.LOW)

        f.repository.markOpened(pantry)

        val merged = f.items(f.soySauce).single()
        assertEquals(f.today.plusDays(10), merged.useBy)
        assertTrue(merged.useByUserSet)
        assertEquals(f.now, merged.openedAt)
    }

    @Test
    fun `adding at the merged location still updates the one level item`() = runTest(dispatcher) {
        addLevel(f.soySauce, Location.FRIDGE, Level.LOW)
        val pantry = addLevel(f.soySauce, Location.PANTRY, Level.FULL)
        f.repository.markOpened(pantry)

        addLevel(f.soySauce, Location.FRIDGE, Level.FULL)

        assertEquals(1, f.items(f.soySauce).size)
    }
}
