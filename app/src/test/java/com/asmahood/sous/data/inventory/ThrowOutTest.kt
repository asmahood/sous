package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.catalog.assertThrowsIllegalArgument
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.EventType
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Throwing out all or part of an item with a reason, and the DISCARD event that records the waste. */
@RunWith(SousTestRunner::class)
class ThrowOutTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        listOf(f.chicken, f.garlic, f.salsa, f.cannedTomatoes).forEach { f.keepStocked(it, null) }
    }

    @After
    fun tearDown() = f.db.close()

    private suspend fun addChicken(grams: Double = 500.0, useBy: LocalDate? = null) =
        f.repository.addItem(InventoryAdd(f.chicken, Location.FRIDGE, AddQuantity.Exact(grams, "g"), useBy = useBy))
            .outcome().itemId

    private suspend fun addGarlic(bulbs: Double) =
        f.repository.addItem(InventoryAdd(f.garlic, Location.PANTRY, AddQuantity.Exact(bulbs, null))).outcome().itemId

    private suspend fun addOil(level: Level = Level.FULL) =
        f.repository.addItem(InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel(level))).outcome().itemId

    /** A leftover of [portions] from a cooked meal; returns the item id and the meal id. */
    private suspend fun leftoverFromMeal(portions: Double): Pair<Long, Long> {
        f.db.openHelper.writableDatabase.execSQL(
            "INSERT INTO meal (status, portions, rating_dismissed, created_at) VALUES ('COOKED', 4, 0, 0)",
        )
        val mealId = f.db.openHelper.readableDatabase.query("SELECT MAX(id) FROM meal").use { it.moveToFirst(); it.getLong(0) }
        val itemId = f.leftover(portions = portions)
        val item = checkNotNull(f.item(itemId))
        f.db.inventoryItemDao().update(item.copy(mealId = mealId))
        return itemId to mealId
    }

    // Always on hand (#380)

    private suspend fun makeOilAlwaysOnHand() {
        val oil = checkNotNull(f.db.ingredientDao().getById(f.oil))
        f.db.ingredientDao().update(oil.copy(trackingMode = TrackingMode.ALWAYS_ON_HAND))
    }

    @Test
    fun `throwing out a level item of an always-on-hand ingredient removes it, and undo brings it back`() = runTest(dispatcher) {
        val id = addOil(Level.LOW)
        makeOilAlwaysOnHand()

        val result = f.repository.throwOut(id, DiscardReason.OTHER) as AdjustResult.Updated

        assertTrue(result.removed)
        assertNull(f.item(id))
        assertEquals(UndoResult.Undone, f.repository.undo(checkNotNull(result.actionId)))
        assertEquals(Level.LOW, f.item(id)?.level)
    }

    @Test
    fun `an always-on-hand item already at Out is removed when thrown out`() = runTest(dispatcher) {
        val id = addOil(Level.OUT)
        makeOilAlwaysOnHand()

        val result = f.repository.throwOut(id, DiscardReason.OTHER) as AdjustResult.Updated

        assertTrue(result.removed)
        assertNull(f.item(id))
    }

    @Test
    fun `a staple's level item at Out stays listed`() = runTest(dispatcher) {
        val id = addOil(Level.LOW)

        val result = f.repository.throwOut(id, DiscardReason.OTHER) as AdjustResult.Updated

        assertFalse(result.removed)
        assertEquals(Level.OUT, f.item(id)?.level)
    }

    // Exact batches

    @Test
    fun `throwing out all of a batch removes it and records the waste`() = runTest(dispatcher) {
        val id = addChicken(useBy = f.today.plusDays(10))
        val before = checkNotNull(f.item(id))

        val result = f.repository.throwOut(id, DiscardReason.SPOILED)

        assertEquals(AdjustResult.Updated(id, removed = true, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertNull(f.item(id))
        val event = f.lastEvent()
        assertEquals(EventType.DISCARD, event.type)
        assertEquals(DiscardReason.SPOILED, event.discardReason)
        assertEquals(f.chicken, event.ingredientId)
        assertNull(event.mealId)
        assertEquals(-500.0, checkNotNull(event.amountDelta), 1e-9)
        assertNull(event.levelAfter)
        assertEquals(f.now, event.occurredAt)
        assertFalse(event.wasUseSoon)
        assertEquals(before.toModel(), event.itemSnapshot)
        assertEquals(listOf(event), f.actionEvents(event.actionId))
    }

    @Test
    fun `throwing out part converts it and reduces the batch`() = runTest(dispatcher) {
        val id = f.repository.addItem(InventoryAdd(f.chicken, Location.FRIDGE, AddQuantity.Exact(1.0, "kg"))).outcome().itemId

        val result = f.repository.throwOut(id, DiscardReason.EXPIRED, 0.25, "kg")

        assertEquals(AdjustResult.Updated(id, removed = false, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertEquals(750.0, checkNotNull(f.item(id)?.amount), 1e-9)
        val event = f.events(id).last()
        assertEquals(EventType.DISCARD, event.type)
        assertEquals(DiscardReason.EXPIRED, event.discardReason)
        assertEquals(-250.0, checkNotNull(event.amountDelta), 1e-9)
        assertEquals(1000.0, checkNotNull(event.itemSnapshot?.amount), 1e-9)
    }

    @Test
    fun `an ingredient unit converts with its factor`() = runTest(dispatcher) {
        val id = addGarlic(2.0)

        f.repository.throwOut(id, DiscardReason.SPOILED, 5.0, "clove")

        assertEquals(1.5, checkNotNull(f.item(id)?.amount), 1e-9)
        assertEquals(-0.5, checkNotNull(f.events(id).last().amountDelta), 1e-9)
    }

    @Test
    fun `a unit with no known factor saves nothing`() = runTest(dispatcher) {
        val id = addChicken()

        val result = f.repository.throwOut(id, DiscardReason.OTHER, 1.0, "cup")

        assertEquals(AdjustResult.NeedsConversion("cup", BaseUnit.GRAM), result)
        assertEquals(500.0, checkNotNull(f.item(id)?.amount), 1e-9)
        assertEquals(1, f.count("inventory_event"))
    }

    @Test
    fun `throwing out more than the batch holds empties it`() = runTest(dispatcher) {
        val id = addChicken(grams = 200.0)

        val result = f.repository.throwOut(id, DiscardReason.SPOILED, 1.0, "kg")

        assertEquals(AdjustResult.Updated(id, removed = true, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertNull(f.item(id))
        assertEquals(-200.0, checkNotNull(f.lastEvent().amountDelta), 1e-9)
    }

    @Test
    fun `a rounding remainder counts as empty`() = runTest(dispatcher) {
        val id = addGarlic(0.3)

        val result = f.repository.throwOut(id, DiscardReason.SPOILED, 3.0, "clove")

        assertEquals(AdjustResult.Updated(id, removed = true, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertNull(f.item(id))
    }

    @Test
    fun `throwing out one batch leaves the ingredient's other batches alone`() = runTest(dispatcher) {
        val first = addChicken(grams = 300.0)
        val second = addChicken(grams = 400.0)

        f.repository.throwOut(first, DiscardReason.EXPIRED)

        assertEquals(listOf(second), f.items(f.chicken).map { it.id })
        assertEquals(400.0, checkNotNull(f.item(second)?.amount), 1e-9)
    }

    @Test
    fun `the result says whether a kept-stocked ingredient is now low`() = runTest(dispatcher) {
        f.keepStocked(f.chicken, 300.0)
        val id = addChicken(grams = 500.0)

        assertEquals(AdjustResult.Updated(id, removed = false, lowOnStock = false, actionId = ANY_ACTION), f.repository.throwOut(id, DiscardReason.SPOILED, 100.0, "g").anyAction())
        assertEquals(AdjustResult.Updated(id, removed = false, lowOnStock = true, actionId = ANY_ACTION), f.repository.throwOut(id, DiscardReason.SPOILED, 200.0, "g").anyAction())
    }

    // Level items

    @Test
    fun `throwing out a level item sets it to Out and keeps it listed`() = runTest(dispatcher) {
        val id = addOil(Level.LOW)

        val result = f.repository.throwOut(id, DiscardReason.EXPIRED)

        assertEquals(AdjustResult.Updated(id, removed = false, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertEquals(Level.OUT, f.item(id)?.level)
        val event = f.events(id).last()
        assertEquals(EventType.DISCARD, event.type)
        assertEquals(DiscardReason.EXPIRED, event.discardReason)
        assertEquals(f.oil, event.ingredientId)
        assertNull(event.amountDelta)
        assertEquals(Level.OUT, event.levelAfter)
        assertEquals(Level.LOW, event.itemSnapshot?.level)
        val entry = f.repository.observeInventory(Location.PANTRY).first().single() as InventoryEntry.Ingredient
        assertEquals(Stock.AtLevel(Level.OUT), entry.stock)
    }

    @Test
    fun `throwing out a level item that is already Out saves nothing`() = runTest(dispatcher) {
        val id = addOil(Level.OUT)

        val result = f.repository.throwOut(id, DiscardReason.EXPIRED)

        assertEquals(AdjustResult.Updated(id, removed = false, lowOnStock = false, actionId = null), result)
        assertEquals(1, f.count("inventory_event"))
    }

    // Leftovers

    @Test
    fun `throwing out a whole leftover removes it and records the portions`() = runTest(dispatcher) {
        val (id, mealId) = leftoverFromMeal(portions = 3.0)

        val result = f.repository.throwOut(id, DiscardReason.SPOILED)

        assertEquals(AdjustResult.Updated(id, removed = true, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertNull(f.item(id))
        val event = f.lastEvent()
        assertEquals(EventType.DISCARD, event.type)
        assertEquals(DiscardReason.SPOILED, event.discardReason)
        assertNull(event.ingredientId)
        assertEquals(mealId, event.mealId)
        assertEquals(-3.0, checkNotNull(event.amountDelta), 1e-9)
        assertEquals(InventoryKind.LEFTOVER, event.itemSnapshot?.kind)
        assertEquals("Chili", event.itemSnapshot?.name)
    }

    @Test
    fun `throwing out some portions of a leftover leaves the rest`() = runTest(dispatcher) {
        val (id, _) = leftoverFromMeal(portions = 3.0)

        val result = f.repository.throwOut(id, DiscardReason.OTHER, 1.0)

        assertEquals(AdjustResult.Updated(id, removed = false, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertEquals(2.0, checkNotNull(f.item(id)?.amount), 1e-9)
        assertEquals(-1.0, checkNotNull(f.events(id).last().amountDelta), 1e-9)
    }

    @Test
    fun `throwing out at least the portions left removes the leftover`() = runTest(dispatcher) {
        val id = f.leftover(portions = 2.0)

        val result = f.repository.throwOut(id, DiscardReason.EXPIRED, 5.0)

        assertEquals(AdjustResult.Updated(id, removed = true, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertNull(f.item(id))
        assertEquals(-2.0, checkNotNull(f.lastEvent().amountDelta), 1e-9)
    }

    // Reasons, use soon, actions

    @Test
    fun `every reason is stored`() = runTest(dispatcher) {
        DiscardReason.entries.forEach { reason ->
            val id = addChicken()
            f.repository.throwOut(id, reason)
            assertEquals(reason, f.lastEvent().discardReason)
        }
    }

    @Test
    fun `was_use_soon records whether the item was in the use-soon window`() = runTest(dispatcher) {
        f.settings.setUseSoonWindowDays(3)
        val soon = addChicken(useBy = f.today.plusDays(3))
        val later = addChicken(useBy = f.today.plusDays(4))
        val expired = addChicken(useBy = f.today.minusDays(1))
        val leftover = f.leftover() // use-by in 3 days

        listOf(soon, later, expired).forEach { f.repository.throwOut(it, DiscardReason.EXPIRED, 100.0, "g") }
        f.repository.throwOut(leftover, DiscardReason.EXPIRED, 1.0)

        assertTrue(f.events(soon).last().wasUseSoon)
        assertFalse(f.events(later).last().wasUseSoon)
        assertFalse(f.events(expired).last().wasUseSoon)
        assertTrue(f.events(leftover).last().wasUseSoon)
    }

    @Test
    fun `was_use_soon uses the window from settings at the time`() = runTest(dispatcher) {
        f.settings.setUseSoonWindowDays(3)
        val id = addChicken(useBy = f.today.plusDays(5))

        f.repository.throwOut(id, DiscardReason.SPOILED, 100.0, "g")
        f.settings.setUseSoonWindowDays(5)
        f.repository.throwOut(id, DiscardReason.SPOILED, 100.0, "g")

        val (_, first, second) = f.events(id)
        assertFalse(first.wasUseSoon)
        assertTrue(second.wasUseSoon)
    }

    @Test
    fun `was_use_soon is set when the batch is removed and false for never-expiring items`() = runTest(dispatcher) {
        val chicken = addChicken(useBy = f.today.plusDays(1))
        val salt = f.repository.addItem(InventoryAdd(f.salt, Location.PANTRY, AddQuantity.AtLevel())).outcome().itemId

        f.repository.throwOut(chicken, DiscardReason.SPOILED)
        assertTrue(f.lastEvent().wasUseSoon)
        f.repository.throwOut(salt, DiscardReason.OTHER)
        assertFalse(f.lastEvent().wasUseSoon)
    }

    @Test
    fun `each throw-out is its own action`() = runTest(dispatcher) {
        val id = addChicken()

        f.repository.throwOut(id, DiscardReason.SPOILED, 100.0, "g")
        f.repository.throwOut(id, DiscardReason.SPOILED, 100.0, "g")

        assertEquals(3, f.events(id).map { it.actionId }.toSet().size)
    }

    // Invalid calls

    @Test
    fun `a missing item is not found`() = runTest(dispatcher) {
        assertEquals(AdjustResult.ItemNotFound, f.repository.throwOut(999, DiscardReason.OTHER))
    }

    @Test
    fun `calls that don't fit the item throw`() = runTest(dispatcher) {
        val chicken = addChicken()
        val oil = addOil()
        val leftover = f.leftover()
        assertThrowsIllegalArgument { f.repository.throwOut(chicken, DiscardReason.OTHER, 0.0, "g") }
        assertThrowsIllegalArgument { f.repository.throwOut(chicken, DiscardReason.OTHER, -1.0, "g") }
        assertThrowsIllegalArgument { f.repository.throwOut(chicken, DiscardReason.OTHER, Double.NaN, "g") }
        assertThrowsIllegalArgument { f.repository.throwOut(oil, DiscardReason.OTHER, 1.0, null) }
        assertThrowsIllegalArgument { f.repository.throwOut(leftover, DiscardReason.OTHER, 1.0, "g") }
        assertThrowsIllegalArgument { f.repository.useSome(leftover, 1.0, null) }
        assertEquals(2, f.count("inventory_event"))
    }
}
