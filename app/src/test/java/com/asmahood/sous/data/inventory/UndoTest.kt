package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.db.entity.InventoryEventEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.SousTestRunner
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Undoing every kind of inventory action, including splits, level merges and bulk adds: the
 * inventory and its history end up exactly as they were before the action.
 */
@RunWith(SousTestRunner::class)
class UndoTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) { f.seed() }

    @After
    fun tearDown() = f.db.close()

    /** Every inventory item and event, by id. */
    private data class State(val items: List<InventoryItemEntity>, val events: List<InventoryEventEntity>)

    private suspend fun state(): State {
        fun ids(table: String): List<Long> =
            f.db.openHelper.readableDatabase.query("SELECT id FROM $table ORDER BY id").use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getLong(0)) }
            }
        val items = ids("inventory_item").map { checkNotNull(f.item(it)) }
        val actionIds = f.db.openHelper.readableDatabase.query("SELECT DISTINCT action_id FROM inventory_event").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
        return State(items, actionIds.flatMap { f.actionEvents(it) }.sortedBy { it.id })
    }

    private suspend fun add(ingredientId: Long, location: Location, amount: Double, unit: String? = null): Long =
        f.repository.addItem(InventoryAdd(ingredientId, location, AddQuantity.Exact(amount, unit))).outcome().itemId

    private suspend fun addLevel(ingredientId: Long, location: Location, level: Level = Level.FULL): Long =
        f.repository.addItem(InventoryAdd(ingredientId, location, AddQuantity.AtLevel(level))).outcome().itemId

    private fun AdjustResult.action() = checkNotNull((this as AdjustResult.Updated).actionId)
    private fun MoveResult.action() = (this as MoveResult.Moved).actionId
    private fun MarkOpenedResult.action() = (this as MarkOpenedResult.Opened).actionId

    /** Runs [action], undoes the action id it returns, and checks everything is back as it was. */
    private suspend fun assertUndoes(action: suspend () -> String) {
        val before = state()
        val actionId = action()
        assertNotEquals("the action changed nothing", before, state())

        assertEquals(UndoResult.Undone, f.repository.undo(actionId))

        assertEquals(before, state())
        assertEquals(emptyList<InventoryEventEntity>(), f.actionEvents(actionId))
    }

    // Adds

    @Test
    fun `undoing an add removes the new batch`() = runTest(dispatcher) {
        add(f.chicken, Location.FRIDGE, 300.0, "g")
        assertUndoes {
            (f.repository.addItem(InventoryAdd(f.chicken, Location.FRIDGE, AddQuantity.Exact(500.0, "g"))) as AddItemResult.Added)
                .actionId
        }
    }

    @Test
    fun `undoing an add that updated a level item restores its level and use-by`() = runTest(dispatcher) {
        val id = addLevel(f.oil, Location.PANTRY, Level.LOW)
        f.repository.setUseBy(id, f.today.plusDays(3))
        assertUndoes {
            val result = f.repository.addItem(InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel(Level.FULL)))
            assertEquals(AddOutcome.LevelUpdated(id), result.outcome())
            (result as AddItemResult.Added).actionId
        }
        assertEquals(Level.LOW, f.item(id)!!.level)
    }

    @Test
    fun `undoing a bulk add undoes every add in it together`() = runTest(dispatcher) {
        val soyFridge = addLevel(f.soySauce, Location.FRIDGE, Level.LOW)
        assertUndoes {
            val result = f.repository.addItems(
                listOf(
                    InventoryAdd(f.chicken, Location.FRIDGE, AddQuantity.Exact(500.0, "g")),
                    InventoryAdd(f.garlic, Location.PANTRY, AddQuantity.Exact(3.0, null)),
                    InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel(Level.LOW)),
                    InventoryAdd(f.soySauce, Location.FRIDGE, AddQuantity.AtLevel(Level.FULL)),
                    // Updates the oil item the third add created.
                    InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel(Level.FULL)),
                ),
            ) as AddItemsResult.Added
            assertEquals(soyFridge, result.outcomes[3].itemId)
            assertEquals(result.outcomes[2].itemId, result.outcomes[4].itemId)
            result.actionId
        }
        assertEquals(Level.LOW, f.item(soyFridge)!!.level)
        assertEquals(emptyList<InventoryItemEntity>(), f.items(f.oil))
    }

    // Adjustments

    @Test
    fun `undoing a set amount restores the amount`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")
        assertUndoes { f.repository.setAmount(id, 200.0, "g").action() }
        assertEquals(500.0, f.item(id)!!.amount)
    }

    @Test
    fun `undoing a set amount of zero recreates the batch`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")
        assertUndoes { f.repository.setAmount(id, 0.0, null).action() }
    }

    @Test
    fun `undoing used some restores the amount`() = runTest(dispatcher) {
        val id = add(f.garlic, Location.PANTRY, 2.0)
        assertUndoes { f.repository.useSome(id, 3.0, "clove").action() }
    }

    @Test
    fun `undoing used all recreates the batch under its id with its history`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")
        val history = f.events(id)
        assertUndoes { f.repository.useAll(id).action() }
        assertEquals(500.0, f.item(id)!!.amount)
        assertEquals(history, f.events(id))
        assertEquals(EventType.ADD, f.events(id).single().type)
    }

    @Test
    fun `undoing used all of a level item restores its level`() = runTest(dispatcher) {
        val id = addLevel(f.oil, Location.PANTRY, Level.LOW)
        assertUndoes { f.repository.useAll(id).action() }
        assertEquals(Level.LOW, f.item(id)!!.level)
    }

    @Test
    fun `undoing used all of a leftover recreates it with its portions`() = runTest(dispatcher) {
        val id = f.leftover(portions = 3.0)
        assertUndoes { f.repository.useAll(id).action() }
        assertEquals(3.0, f.item(id)!!.amount)
    }

    @Test
    fun `undoing eating leftovers restores the portions or the leftover`() = runTest(dispatcher) {
        val id = f.leftover(portions = 3.0)
        assertUndoes { f.repository.eatPortions(id, 1.5).action() }
        assertUndoes { f.repository.eatPortions(id, 5.0).action() }
    }

    @Test
    fun `undoing a set level restores the level`() = runTest(dispatcher) {
        val id = addLevel(f.oil, Location.PANTRY)
        assertUndoes { f.repository.setLevel(id, Level.OUT).action() }
        assertEquals(Level.FULL, f.item(id)!!.level)
    }

    @Test
    fun `undoing a set use-by restores the estimated use-by`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")
        assertUndoes { checkNotNull((f.repository.setUseBy(id, f.today.plusDays(9)) as SetUseByResult.Updated).actionId) }
        assertEquals(f.today.plusDays(2), f.item(id)!!.useBy)
    }

    // Throwing out

    @Test
    fun `undoing throwing out part of a batch restores it and removes the waste record`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")
        assertUndoes { f.repository.throwOut(id, DiscardReason.SPOILED, 100.0, "g").action() }
        assertEquals(0, discards())
    }

    @Test
    fun `undoing throwing out a whole batch recreates it and removes the waste record`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")
        assertUndoes { f.repository.throwOut(id, DiscardReason.EXPIRED).action() }
        assertEquals(0, discards())
    }

    @Test
    fun `undoing throwing out a level item restores its level`() = runTest(dispatcher) {
        val id = addLevel(f.oil, Location.PANTRY, Level.LOW)
        assertUndoes { f.repository.throwOut(id, DiscardReason.OTHER).action() }
    }

    @Test
    fun `undoing throwing out leftovers restores the portions or the leftover`() = runTest(dispatcher) {
        val id = f.leftover(portions = 3.0)
        assertUndoes { f.repository.throwOut(id, DiscardReason.SPOILED, 1.0).action() }
        assertUndoes { f.repository.throwOut(id, DiscardReason.SPOILED).action() }
    }

    @Test
    fun `undoing throwing out a leftover whose meal was deleted since recreates it without the meal`() = runTest(dispatcher) {
        val sql = f.db.openHelper.writableDatabase
        sql.execSQL("INSERT INTO meal (id, status, portions, rating_dismissed, created_at) VALUES (7, 'COOKED', 4, 0, 0)")
        val id = f.leftover(portions = 2.0)
        f.db.inventoryItemDao().update(f.item(id)!!.copy(mealId = 7))
        val actionId = f.repository.throwOut(id, DiscardReason.SPOILED).action()
        sql.execSQL("DELETE FROM meal WHERE id = 7")

        assertEquals(UndoResult.Undone, f.repository.undo(actionId))

        val leftover = f.item(id)!!
        assertNull(leftover.mealId)
        assertEquals(2.0, leftover.amount)
        assertEquals("Chili", leftover.name)
    }

    // Moves

    @Test
    fun `undoing a whole move restores the location, use-by and frozen date`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")
        assertUndoes { f.repository.move(id, Location.FREEZER).action() }
        assertNull(f.item(id)!!.frozenAt)
    }

    @Test
    fun `undoing a move out of the freezer restores the frozen date`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")
        f.repository.move(id, Location.FREEZER)
        assertUndoes { f.repository.move(id, Location.FRIDGE).action() }
        assertEquals(f.now, f.item(id)!!.frozenAt)
    }

    @Test
    fun `undoing a partial move deletes the new batch and restores the rest`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")
        assertUndoes {
            val result = f.repository.move(id, Location.FREEZER, amount = 200.0, unit = "g") as MoveResult.Moved
            assertNotEquals(id, result.itemId)
            result.actionId
        }
        assertEquals(listOf(id), f.items(f.chicken).map { it.id })
    }

    @Test
    fun `undoing a partial leftover move deletes the new leftover and restores the portions`() = runTest(dispatcher) {
        val id = f.leftover(portions = 3.0)
        assertUndoes { f.repository.move(id, Location.FREEZER, amount = 1.0).action() }
    }

    @Test
    fun `undoing a level merge on move recreates the moved item and restores the one it merged into`() = runTest(dispatcher) {
        val pantry = addLevel(f.soySauce, Location.PANTRY, Level.FULL)
        val fridge = addLevel(f.soySauce, Location.FRIDGE, Level.LOW)
        assertUndoes {
            val result = f.repository.move(pantry, Location.FRIDGE) as MoveResult.Moved
            assertEquals(fridge, result.itemId)
            assertNull(f.item(pantry))
            result.actionId
        }
        assertEquals(Level.FULL, f.item(pantry)!!.level)
        assertEquals(Level.LOW, f.item(fridge)!!.level)
    }

    // Opening

    @Test
    fun `undoing opening a whole item restores it unopened where it was`() = runTest(dispatcher) {
        val id = add(f.salsa, Location.PANTRY, 400.0, "ml")
        assertUndoes { f.repository.markOpened(id).action() }
        assertNull(f.item(id)!!.openedAt)
        assertEquals(Location.PANTRY, f.item(id)!!.location)
    }

    @Test
    fun `undoing opening part of a batch deletes the opened batch and restores the rest`() = runTest(dispatcher) {
        val id = add(f.cannedTomatoes, Location.PANTRY, 3.0)
        assertUndoes {
            val result = f.repository.markOpened(id, amount = 1.0) as MarkOpenedResult.Opened
            assertNotEquals(id, result.itemId)
            result.actionId
        }
        assertEquals(3.0, f.item(id)!!.amount)
    }

    @Test
    fun `undoing a level merge on opening recreates the opened item and restores the one it merged into`() = runTest(dispatcher) {
        val pantry = addLevel(f.soySauce, Location.PANTRY, Level.FULL)
        val fridge = addLevel(f.soySauce, Location.FRIDGE, Level.LOW)
        assertUndoes {
            val result = f.repository.markOpened(pantry) as MarkOpenedResult.Opened
            assertEquals(fridge, result.itemId)
            result.actionId
        }
        assertNull(f.item(pantry)!!.openedAt)
        assertNull(f.item(fridge)!!.openedAt)
    }

    // Refusals and order

    @Test
    fun `an action can't be undone after a later action touched the same item`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")
        val first = f.repository.useSome(id, 100.0, "g").action()
        f.repository.move(id, Location.FREEZER)
        val before = state()

        assertEquals(UndoResult.Superseded, f.repository.undo(first))

        assertEquals(before, state())
    }

    @Test
    fun `an add can't be undone after its batch was used up`() = runTest(dispatcher) {
        val added = f.repository.addItem(InventoryAdd(f.chicken, Location.FRIDGE, AddQuantity.Exact(500.0, "g"))) as AddItemResult.Added
        f.repository.useAll(added.outcome.itemId)
        val before = state()

        assertEquals(UndoResult.Superseded, f.repository.undo(added.actionId))

        assertEquals(before, state())
    }

    @Test
    fun `a split can't be undone after the new batch changed`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")
        val moved = f.repository.move(id, Location.FREEZER, amount = 200.0, unit = "g") as MoveResult.Moved
        f.repository.useAll(moved.itemId)
        val before = state()

        assertEquals(UndoResult.Superseded, f.repository.undo(moved.actionId))

        assertEquals(before, state())
    }

    @Test
    fun `a later action on another item doesn't block undo`() = runTest(dispatcher) {
        val chicken = add(f.chicken, Location.FRIDGE, 500.0, "g")
        val garlic = add(f.garlic, Location.PANTRY, 2.0)
        val actionId = f.repository.useAll(chicken).action()
        f.repository.useSome(garlic, 1.0, null)

        assertEquals(UndoResult.Undone, f.repository.undo(actionId))

        assertEquals(500.0, f.item(chicken)!!.amount)
        assertEquals(1.0, f.item(garlic)!!.amount)
    }

    @Test
    fun `undoing the latest action and then the one before restores the original`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")
        val before = state()
        val first = f.repository.useSome(id, 100.0, "g").action()
        val second = f.repository.move(id, Location.FREEZER).action()

        assertEquals(UndoResult.Superseded, f.repository.undo(first))
        assertEquals(UndoResult.Undone, f.repository.undo(second))
        assertEquals(UndoResult.Undone, f.repository.undo(first))

        assertEquals(before, state())
    }

    @Test
    fun `an unknown or already undone action is not found`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")
        val actionId = f.repository.useAll(id).action()
        f.repository.undo(actionId)
        val before = state()

        assertEquals(UndoResult.NotFound, f.repository.undo(actionId))
        assertEquals(UndoResult.NotFound, f.repository.undo("no-such-action"))

        assertEquals(before, state())
    }

    @Test
    fun `a used up batch can't be recreated once its ingredient is deleted`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")
        val actionId = f.repository.useAll(id).action()
        f.db.ingredientDao().deleteById(f.chicken)
        val before = state()

        assertEquals(UndoResult.Superseded, f.repository.undo(actionId))

        assertEquals(before, state())
    }

    private fun discards(): Int = f.db.openHelper.readableDatabase
        .query("SELECT COUNT(*) FROM inventory_event WHERE type = 'DISCARD'")
        .use { it.moveToFirst(); it.getInt(0) }
}
