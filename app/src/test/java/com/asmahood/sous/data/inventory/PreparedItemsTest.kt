package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.catalog.assertThrowsIllegalArgument
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousTestRunner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Prepared items (spice rubs and marinades made ahead): listed, in Use soon, and changed like level items. */
@RunWith(SousTestRunner::class)
class PreparedItemsTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        f.db.ingredientSearchDao().rebuildAll()
    }

    @After
    fun tearDown() = f.db.close()

    private suspend fun marinade(name: String = "Garlic herb marinade", level: Level = Level.FULL) =
        f.prepared(name, RecipeType.MARINADE, level)

    private suspend fun list(location: Location? = null, query: String = "") = f.repository.observeInventory(location, query).first()

    private suspend fun recipeOf(itemId: Long): Long = checkNotNull(f.item(itemId)?.recipeId)

    // Listing

    @Test
    fun `a prepared item is its own entry with its label, level, location and use-by`() = runTest(dispatcher) {
        val rub = f.prepared()

        assertEquals(
            listOf(
                InventoryEntry.Prepared(
                    itemId = rub,
                    recipeId = recipeOf(rub),
                    name = "Smoky BBQ rub",
                    location = Location.PANTRY,
                    level = Level.FULL,
                    useBy = f.today.plusDays(180),
                    useByUserSet = false,
                    addedAt = f.now,
                ),
            ),
            list(),
        )
    }

    @Test
    fun `prepared items follow the location filter and sort by name with everything else`() = runTest(dispatcher) {
        val rub = f.prepared()
        val marinade = marinade()
        f.repository.addItem(InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel(Level.FULL)))

        assertEquals(listOf("Olive oil", "Smoky BBQ rub"), list(Location.PANTRY).map { it.name })
        assertEquals(listOf(marinade), list(Location.FRIDGE).map { (it as InventoryEntry.Prepared).itemId })
        assertEquals(listOf("Garlic herb marinade", "Olive oil", "Smoky BBQ rub"), list().map { it.name })
        assertTrue(list().any { it is InventoryEntry.Prepared && it.itemId == rub })
    }

    @Test
    fun `the search matches a prepared item's label`() = runTest(dispatcher) {
        f.prepared()
        marinade()
        f.repository.addItem(InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel(Level.FULL)))

        assertEquals(listOf("Smoky BBQ rub"), list(query = "bbq").map { it.name })
        assertEquals(listOf("Garlic herb marinade"), list(query = "marinades").map { it.name })
        assertEquals(listOf("Olive oil"), list(query = "oil").map { it.name })
    }

    // Use soon

    @Test
    fun `a marinade due soon is in Use soon and the count, a rub months away is not`() = runTest(dispatcher) {
        f.prepared()
        // Made yesterday: 2 days left, inside the 2-day window.
        val marinade = f.prepared("Garlic herb marinade", RecipeType.MARINADE, useBy = f.today.plusDays(2))

        val result = f.repository.observeUseSoon(f.today).first()

        assertEquals(listOf(marinade), result.useSoon.map { it.itemId })
        val item = result.useSoon.single()
        assertEquals("Garlic herb marinade", item.name)
        assertEquals(UseSoonQuantity.AtLevel(Level.FULL), item.quantity)
        assertNull(item.ingredientId)
        assertEquals(UseSoonCount(useSoon = 1, pastUseBy = 0), f.repository.observeUseSoonCount(f.today).first())
    }

    @Test
    fun `a prepared item past its use-by is in the past use-by section`() = runTest(dispatcher) {
        val old = f.prepared("Old rub", useBy = f.today.minusDays(2))

        val result = f.repository.observeUseSoon(f.today).first()

        assertEquals(listOf(old), result.pastUseBy.map { it.itemId })
        assertEquals(UseSoonCount(useSoon = 0, pastUseBy = 1), f.repository.observeUseSoonCount(f.today).first())
    }

    // Item detail

    @Test
    fun `the item detail carries the recipe type, null once the recipe is deleted`() = runTest(dispatcher) {
        val marinade = marinade()

        val detail = checkNotNull(f.repository.observeItem(marinade).first())
        assertEquals(RecipeType.MARINADE, detail.preparedType)
        assertNull(detail.ingredient)

        f.db.recipeDao().delete(recipeOf(marinade))
        assertNull(checkNotNull(f.repository.observeItem(marinade).first()).preparedType)
    }

    // Level

    @Test
    fun `setting a prepared item to Low keeps it, as an ADJUST`() = runTest(dispatcher) {
        val rub = f.prepared()

        val result = f.repository.setLevel(rub, Level.LOW).anyAction()

        assertEquals(AdjustResult.Updated(rub, removed = false, lowOnStock = false, actionId = ANY_ACTION), result)
        assertEquals(Level.LOW, f.item(rub)?.level)
        assertEquals(EventType.ADJUST, f.lastEvent().type)
        assertEquals(Level.LOW, f.lastEvent().levelAfter)
    }

    @Test
    fun `setting a prepared item to Out uses it up - a USE event, removed, and undo brings it back`() = runTest(dispatcher) {
        val rub = f.prepared()
        val before = f.item(rub)

        val result = f.repository.setLevel(rub, Level.OUT) as AdjustResult.Updated

        assertTrue(result.removed)
        assertNull(f.item(rub))
        val event = f.lastEvent()
        assertEquals(EventType.USE, event.type)
        assertEquals(rub, event.inventoryItemId)
        assertEquals(Level.OUT, event.levelAfter)
        assertEquals(emptyList<InventoryEntry>(), list())

        assertEquals(UndoResult.Undone, f.repository.undo(checkNotNull(result.actionId)))
        assertEquals(before, f.item(rub))
    }

    @Test
    fun `using all of a prepared item removes it`() = runTest(dispatcher) {
        val marinade = marinade(level = Level.LOW)

        val result = f.repository.useAll(marinade) as AdjustResult.Updated

        assertTrue(result.removed)
        assertNull(f.item(marinade))
        assertEquals(EventType.USE, f.lastEvent().type)
        assertEquals(emptyList<UseSoonItem>(), f.repository.observeUseSoon(f.today).first().useSoon)
    }

    // Throw out

    @Test
    fun `throwing out a prepared item removes all of it with the reason`() = runTest(dispatcher) {
        val marinade = marinade()

        val result = f.repository.throwOut(marinade, DiscardReason.EXPIRED) as AdjustResult.Updated

        assertTrue(result.removed)
        assertNull(f.item(marinade))
        val event = f.lastEvent()
        assertEquals(EventType.DISCARD, event.type)
        assertEquals(DiscardReason.EXPIRED, event.discardReason)
        assertNull(event.amountDelta)
        assertEquals(Level.FULL, event.itemSnapshot?.level)

        assertEquals(UndoResult.Undone, f.repository.undo(checkNotNull(result.actionId)))
        assertNotNull(f.item(marinade))
    }

    // Move

    @Test
    fun `a marinade moved to the freezer keeps 60 days and is frozen now`() = runTest(dispatcher) {
        val marinade = marinade()

        val result = f.repository.move(marinade, Location.FREEZER).anyAction()

        assertEquals(MoveResult.Moved(marinade, f.today.plusDays(60), wasPastUseBy = false, actionId = ANY_ACTION), result)
        val moved = checkNotNull(f.item(marinade))
        assertEquals(Location.FREEZER, moved.location)
        assertEquals(f.now, moved.frozenAt)
        assertEquals(EventType.MOVE, f.lastEvent().type)
    }

    @Test
    fun `a rub keeps its months in the pantry or fridge, and leaving the freezer clears frozen`() = runTest(dispatcher) {
        val rub = f.prepared()
        f.repository.move(rub, Location.FREEZER)

        f.repository.move(rub, Location.FRIDGE)

        val moved = checkNotNull(f.item(rub))
        assertEquals(Location.FRIDGE, moved.location)
        assertEquals(f.today.plusDays(180), moved.useBy)
        assertNull(moved.frozenAt)
    }

    @Test
    fun `a marinade going to the pantry needs a use-by, then takes the one given`() = runTest(dispatcher) {
        val marinade = marinade()

        assertEquals(MoveResult.NeedsUseBy(Location.PANTRY), f.repository.move(marinade, Location.PANTRY))
        assertEquals(Location.FRIDGE, f.item(marinade)?.location)

        f.repository.move(marinade, Location.PANTRY, useBy = f.today.plusDays(1))
        val moved = checkNotNull(f.item(marinade))
        assertEquals(f.today.plusDays(1), moved.useBy)
        assertTrue(moved.useByUserSet)
    }

    @Test
    fun `with its recipe deleted only the freezer has an estimate`() = runTest(dispatcher) {
        val rub = f.prepared()
        f.db.recipeDao().delete(recipeOf(rub))

        assertEquals(MoveResult.NeedsUseBy(Location.FRIDGE), f.repository.move(rub, Location.FRIDGE))
        assertTrue(f.repository.move(rub, Location.FREEZER) is MoveResult.Moved)
    }

    @Test
    fun `two prepared items never merge`() = runTest(dispatcher) {
        val first = marinade("Lemon marinade")
        val second = marinade("Lemon marinade")

        f.repository.move(first, Location.FREEZER)
        f.repository.move(second, Location.FREEZER)

        assertEquals(2, list(Location.FREEZER).size)
    }

    // Errors

    @Test
    fun `calls that don't fit a prepared item throw`() = runTest(dispatcher) {
        val rub = f.prepared()

        assertThrowsIllegalArgument { f.repository.throwOut(rub, DiscardReason.OTHER, 1.0, null) }
        assertThrowsIllegalArgument { f.repository.move(rub, Location.FREEZER, 1.0, null) }
        assertThrowsIllegalArgument { f.repository.useSome(rub, 1.0, null) }
        assertThrowsIllegalArgument { f.repository.setAmount(rub, 1.0, null) }
        assertThrowsIllegalArgument { f.repository.eatPortions(rub) }
        assertEquals(MarkOpenedResult.Unaffected, f.repository.markOpened(rub))
        assertEquals(0, f.count("inventory_event"))
    }
}
