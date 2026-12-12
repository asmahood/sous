package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.catalog.assertThrowsIllegalArgument
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryKind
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

/** Eating portions of a leftover, the EAT event it writes, and undoing it. */
@RunWith(SousTestRunner::class)
class EatPortionsTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) { f.seed() }

    @After
    fun tearDown() = f.db.close()

    /** A leftover of [portions] from a cooked meal; returns the item id and the meal id. */
    private suspend fun leftoverFromMeal(portions: Double): Pair<Long, Long> {
        f.db.openHelper.writableDatabase.execSQL(
            "INSERT INTO meal (status, portions, rating_dismissed, created_at) VALUES ('COOKED', 4, 0, 0)",
        )
        val mealId = f.db.openHelper.readableDatabase.query("SELECT MAX(id) FROM meal").use { it.moveToFirst(); it.getLong(0) }
        val itemId = f.leftover(portions = portions)
        f.db.inventoryItemDao().update(checkNotNull(f.item(itemId)).copy(mealId = mealId))
        return itemId to mealId
    }

    private fun AdjustResult.action() = checkNotNull((this as AdjustResult.Updated).actionId)

    @Test
    fun `eating a portion leaves the rest and records it`() = runTest(dispatcher) {
        val (id, mealId) = leftoverFromMeal(portions = 3.0)
        val before = checkNotNull(f.item(id))

        val result = f.repository.eatPortions(id, 1.0)

        assertEquals(AdjustResult.Updated(id, removed = false, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertEquals(2.0, checkNotNull(f.item(id)?.amount), 1e-9)
        val event = f.lastEvent()
        assertEquals(EventType.EAT, event.type)
        assertEquals(id, event.inventoryItemId)
        assertEquals(mealId, event.mealId)
        assertNull(event.ingredientId)
        assertEquals(-1.0, checkNotNull(event.amountDelta), 1e-9)
        assertNull(event.levelAfter)
        assertNull(event.discardReason)
        assertNull(event.locationFrom)
        assertNull(event.locationTo)
        assertEquals(f.now, event.occurredAt)
        assertEquals(before.toModel(), event.itemSnapshot)
        assertEquals(result.action(), event.actionId)
        assertEquals(listOf(event), f.actionEvents(event.actionId))
    }

    @Test
    fun `one portion is eaten by default`() = runTest(dispatcher) {
        val id = f.leftover(portions = 2.0)

        f.repository.eatPortions(id)

        assertEquals(1.0, checkNotNull(f.item(id)?.amount), 1e-9)
        assertEquals(-1.0, checkNotNull(f.lastEvent().amountDelta), 1e-9)
    }

    @Test
    fun `several portions can be eaten at once`() = runTest(dispatcher) {
        val id = f.leftover(portions = 4.0)

        f.repository.eatPortions(id, 3.0)

        assertEquals(1.0, checkNotNull(f.item(id)?.amount), 1e-9)
        assertEquals(-3.0, checkNotNull(f.lastEvent().amountDelta), 1e-9)
    }

    @Test
    fun `part of a portion can be eaten`() = runTest(dispatcher) {
        val id = f.leftover(portions = 2.0)

        f.repository.eatPortions(id, 1.5)
        assertEquals(0.5, checkNotNull(f.item(id)?.amount), 1e-9)
        assertEquals(-1.5, checkNotNull(f.lastEvent().amountDelta), 1e-9)

        val result = f.repository.eatPortions(id, 0.5)
        assertEquals(AdjustResult.Updated(id, removed = true, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertNull(f.item(id))
    }

    @Test
    fun `eating the last portions removes the leftover`() = runTest(dispatcher) {
        val id = f.leftover(portions = 2.0)

        val result = f.repository.eatPortions(id, 2.0)

        assertEquals(AdjustResult.Updated(id, removed = true, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertNull(f.item(id))
        assertEquals(emptyList<InventoryEntry>(), f.repository.observeInventory(null).first())
        val event = f.lastEvent()
        assertEquals(EventType.EAT, event.type)
        assertEquals(-2.0, checkNotNull(event.amountDelta), 1e-9)
        assertEquals(2.0, checkNotNull(event.itemSnapshot?.amount), 1e-9)
    }

    @Test
    fun `eating more than is left removes it and records only what was there`() = runTest(dispatcher) {
        val id = f.leftover(portions = 1.5)

        val result = f.repository.eatPortions(id, 2.0)

        assertEquals(AdjustResult.Updated(id, removed = true, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertNull(f.item(id))
        assertEquals(-1.5, checkNotNull(f.lastEvent().amountDelta), 1e-9)
    }

    @Test
    fun `a rounding remainder counts as empty`() = runTest(dispatcher) {
        val id = f.leftover(portions = 1.0)

        val result = f.repository.eatPortions(id, 0.9999999)

        assertEquals(AdjustResult.Updated(id, removed = true, lowOnStock = false, actionId = ANY_ACTION), result.anyAction())
        assertNull(f.item(id))
    }

    @Test
    fun `eating one leftover leaves the others alone`() = runTest(dispatcher) {
        val chili = f.leftover(name = "Chili", portions = 2.0)
        val curry = f.leftover(name = "Curry", portions = 3.0)

        f.repository.eatPortions(chili, 2.0)

        assertNull(f.item(chili))
        assertEquals(3.0, checkNotNull(f.item(curry)?.amount), 1e-9)
    }

    @Test
    fun `was_use_soon records whether the leftover was in the use-soon window`() = runTest(dispatcher) {
        f.settings.setUseSoonWindowDays(3)
        val soon = f.leftover(portions = 3.0) // use-by in 3 days

        f.repository.eatPortions(soon)
        assertTrue(f.lastEvent().wasUseSoon)

        f.settings.setUseSoonWindowDays(2)
        f.repository.eatPortions(soon)
        assertFalse(f.lastEvent().wasUseSoon)

        f.db.inventoryItemDao().update(checkNotNull(f.item(soon)).copy(useBy = null))
        f.repository.eatPortions(soon)
        assertFalse(f.lastEvent().wasUseSoon)
    }

    @Test
    fun `each eat is its own action`() = runTest(dispatcher) {
        val id = f.leftover(portions = 3.0)

        val first = f.repository.eatPortions(id).action()
        val second = f.repository.eatPortions(id).action()

        assertFalse(first == second)
        assertEquals(listOf(first, second), f.events(id).map { it.actionId })
    }

    // Undo

    @Test
    fun `undoing eating some portions restores them and removes the event`() = runTest(dispatcher) {
        val id = f.leftover(portions = 3.0)
        val before = checkNotNull(f.item(id))
        val actionId = f.repository.eatPortions(id, 2.0).action()

        assertEquals(UndoResult.Undone, f.repository.undo(actionId))

        assertEquals(before, f.item(id))
        assertEquals(0, f.count("inventory_event"))
    }

    @Test
    fun `undoing eating the last portions recreates the leftover under its id`() = runTest(dispatcher) {
        val (id, mealId) = leftoverFromMeal(portions = 1.5)
        val before = checkNotNull(f.item(id))
        val actionId = f.repository.eatPortions(id, 2.0).action()

        assertEquals(UndoResult.Undone, f.repository.undo(actionId))

        val restored = checkNotNull(f.item(id))
        assertEquals(before, restored)
        assertEquals(mealId, restored.mealId)
        assertEquals(1.5, checkNotNull(restored.amount), 1e-9)
        assertEquals(Location.FRIDGE, restored.location)
        assertEquals(f.today.plusDays(3), restored.useBy)
        assertEquals(0, f.count("inventory_event"))
        val entry = f.repository.observeInventory(null).first().single() as InventoryEntry.Leftover
        assertEquals(id, entry.itemId)
    }

    @Test
    fun `an eat can only be undone while it is the leftover's latest change`() = runTest(dispatcher) {
        val id = f.leftover(portions = 3.0)
        val first = f.repository.eatPortions(id).action()
        val second = f.repository.eatPortions(id).action()

        assertEquals(UndoResult.Superseded, f.repository.undo(first))
        assertEquals(1.0, checkNotNull(f.item(id)?.amount), 1e-9)

        assertEquals(UndoResult.Undone, f.repository.undo(second))
        assertEquals(UndoResult.Undone, f.repository.undo(first))
        assertEquals(3.0, checkNotNull(f.item(id)?.amount), 1e-9)
        assertEquals(UndoResult.NotFound, f.repository.undo(first))
    }

    // Invalid calls

    @Test
    fun `a missing item is not found`() = runTest(dispatcher) {
        assertEquals(AdjustResult.ItemNotFound, f.repository.eatPortions(999))
    }

    @Test
    fun `calls that don't fit the item throw and save nothing`() = runTest(dispatcher) {
        val leftover = f.leftover(portions = 2.0)
        val chicken = f.repository.addItem(InventoryAdd(f.chicken, Location.FRIDGE, AddQuantity.Exact(500.0, "g"))).outcome().itemId
        val oil = f.repository.addItem(InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel())).outcome().itemId
        val prepared = f.db.inventoryItemDao().insert(
            InventoryItemEntity(
                kind = InventoryKind.PREPARED,
                ingredientId = null,
                mealId = null,
                recipeId = null,
                name = "Smoky BBQ rub",
                location = Location.PANTRY,
                amount = null,
                level = Level.FULL,
                useBy = null,
                useByUserSet = false,
                addedAt = f.now,
                openedAt = null,
                frozenAt = null,
            ),
        )
        val events = f.count("inventory_event")

        listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { portions ->
            assertThrowsIllegalArgument { f.repository.eatPortions(leftover, portions) }
        }
        assertThrowsIllegalArgument { f.repository.eatPortions(chicken) }
        assertThrowsIllegalArgument { f.repository.eatPortions(oil) }
        assertThrowsIllegalArgument { f.repository.eatPortions(prepared) }

        assertEquals(events, f.count("inventory_event"))
        assertEquals(2.0, checkNotNull(f.item(leftover)?.amount), 1e-9)
        assertEquals(500.0, checkNotNull(f.item(chicken)?.amount), 1e-9)
        assertEquals(Level.FULL, f.item(oil)?.level)
    }
}
