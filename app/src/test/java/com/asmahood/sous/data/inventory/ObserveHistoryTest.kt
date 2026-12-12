package com.asmahood.sous.data.inventory

import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.SousTestRunner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** An item's history: its events with their actions' other events, and a split batch's earlier events. */
@RunWith(SousTestRunner::class)
class ObserveHistoryTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) { f.seed() }

    @After
    fun tearDown() = f.db.close()

    private suspend fun add(ingredientId: Long, location: Location, amount: Double, unit: String? = "g") =
        f.repository.addItem(InventoryAdd(ingredientId, location, AddQuantity.Exact(amount, unit))).outcome().itemId

    private suspend fun addLevel(ingredientId: Long, location: Location) =
        f.repository.addItem(InventoryAdd(ingredientId, location, AddQuantity.AtLevel(Level.FULL))).outcome().itemId

    private suspend fun history(itemId: Long) = f.repository.observeHistory(itemId).first()

    /** Each history event as (item id, type, inherited). */
    private fun List<ItemHistoryEvent>.summary() = map { Triple(it.event.inventoryItemId, it.event.type, it.inherited) }

    @Test
    fun `an item's history is its own events, oldest first`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0)
        f.repository.useSome(id, 100.0, "g")
        f.repository.setUseBy(id, f.today.plusDays(3))

        val history = history(id)

        assertEquals(
            listOf(Triple(id, EventType.ADD, false), Triple(id, EventType.USE, false), Triple(id, EventType.ADJUST, false)),
            history.summary(),
        )
        assertTrue(history.all { it.related.isEmpty() })
    }

    @Test
    fun `a part moved off a batch has the batch's events from before the split, not after`() = runTest(dispatcher) {
        val original = add(f.chicken, Location.FRIDGE, 500.0)
        f.repository.useSome(original, 100.0, "g")
        val part = (f.repository.move(original, Location.FREEZER, 200.0, "g") as MoveResult.Moved).itemId
        f.repository.useSome(original, 50.0, "g")

        val history = history(part)

        assertEquals(
            listOf(
                Triple(original, EventType.ADD, true),
                Triple(original, EventType.USE, true),
                Triple(part, EventType.MOVE, false),
            ),
            history.summary(),
        )
        // The split's other side, for reading it.
        assertEquals(listOf(original to EventType.ADJUST), history.last().related.map { it.inventoryItemId to it.type })
    }

    @Test
    fun `a part of a part goes back to the first batch`() = runTest(dispatcher) {
        val first = add(f.chicken, Location.FRIDGE, 500.0)
        val second = (f.repository.move(first, Location.FREEZER, 300.0, "g") as MoveResult.Moved).itemId
        val third = (f.repository.move(second, Location.FRIDGE, 100.0, "g") as MoveResult.Moved).itemId

        assertEquals(
            listOf(
                Triple(first, EventType.ADD, true),
                Triple(second, EventType.MOVE, true),
                Triple(third, EventType.MOVE, false),
            ),
            history(third).summary(),
        )
    }

    @Test
    fun `the batch a part was split off keeps its own side of the split`() = runTest(dispatcher) {
        val original = add(f.cannedTomatoes, Location.PANTRY, 3.0, unit = null)
        f.repository.markOpened(original, 1.0)

        assertEquals(
            listOf(Triple(original, EventType.ADD, false), Triple(original, EventType.ADJUST, false)),
            history(original).summary(),
        )
        assertEquals(listOf(EventType.OPEN), history(original).last().related.map { it.type })
    }

    @Test
    fun `a level item merged into another stays out of its history`() = runTest(dispatcher) {
        val pantry = addLevel(f.soySauce, Location.PANTRY)
        val fridge = addLevel(f.soySauce, Location.FRIDGE)
        f.repository.markOpened(pantry)

        val history = history(fridge)

        assertEquals(listOf(Triple(fridge, EventType.ADD, false), Triple(fridge, EventType.ADJUST, false)), history.summary())
        assertEquals(listOf(pantry to EventType.OPEN), history.last().related.map { it.inventoryItemId to it.type })
    }

    @Test
    fun `an undone action leaves the history`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0)
        val result = f.repository.useSome(id, 100.0, "g") as AdjustResult.Updated
        f.repository.undo(checkNotNull(result.actionId))

        assertEquals(listOf(Triple(id, EventType.ADD, false)), history(id).summary())
    }

    @Test
    fun `a leftover has a history too`() = runTest(dispatcher) {
        val id = f.leftover(portions = 3.0)
        f.repository.throwOut(id, DiscardReason.EXPIRED, 1.0)

        val history = history(id)
        assertEquals(listOf(Triple(id, EventType.DISCARD, false)), history.summary())
        assertEquals(DiscardReason.EXPIRED, history.single().event.discardReason)
    }
}
