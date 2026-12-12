package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.catalog.assertThrowsIllegalArgument
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.data.recipe.RecipeDefaults
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.SousTestRunner
import java.time.LocalDate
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

/** Moving an item between locations: use-by, frozen date, splits, level merges and leftovers. */
@RunWith(SousTestRunner::class)
class MoveItemTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) { f.seed() }

    @After
    fun tearDown() = f.db.close()

    private suspend fun add(ingredientId: Long, location: Location, amount: Double, unit: String? = null, useBy: LocalDate? = null) =
        f.repository.addItem(InventoryAdd(ingredientId, location, AddQuantity.Exact(amount, unit), useBy = useBy)).outcome().itemId

    private suspend fun addLevel(ingredientId: Long, location: Location, level: Level = Level.FULL) =
        f.repository.addItem(InventoryAdd(ingredientId, location, AddQuantity.AtLevel(level))).outcome().itemId

    private suspend fun update(id: Long, change: (InventoryItemEntity) -> InventoryItemEntity) =
        f.db.inventoryItemDao().update(change(f.item(id)!!))

    /** A leftover of [portions] from a cooked meal whose dishes' recipes keep for [keepDays]. */
    private suspend fun leftoverFromMeal(portions: Double, vararg keepDays: Int?): Long {
        val sql = f.db.openHelper.writableDatabase
        sql.execSQL("INSERT INTO meal (status, portions, rating_dismissed, created_at) VALUES ('COOKED', 4, 0, 0)")
        val mealId = f.db.openHelper.readableDatabase.query("SELECT MAX(id) FROM meal").use { it.moveToFirst(); it.getLong(0) }
        keepDays.forEachIndexed { index, days ->
            sql.execSQL(
                "INSERT INTO recipe (name, type, servings, leftovers_keep_days, freezes_well, seasoning, source, " +
                    "created_at, updated_at) VALUES ('Dish $index', 'MAIN', 4, ?, 0, 'NONE', 'MANUAL', 0, 0)",
                arrayOf<Any?>(days),
            )
            val recipeId = f.db.openHelper.readableDatabase.query("SELECT MAX(id) FROM recipe").use { it.moveToFirst(); it.getLong(0) }
            sql.execSQL(
                "INSERT INTO meal_dish (meal_id, recipe_id, recipe_name, role) VALUES (?, ?, 'Dish', ?)",
                arrayOf<Any>(mealId, recipeId, if (index == 0) "MAIN" else "SIDE"),
            )
        }
        val itemId = f.leftover(portions = portions)
        update(itemId) { it.copy(mealId = mealId) }
        return itemId
    }

    private fun MoveResult.moved() = this as MoveResult.Moved

    // Whole moves

    @Test
    fun `moving a whole batch to the freezer recalculates the use-by and records the frozen date`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g", useBy = f.today.plusDays(1))
        val before = f.item(id)!!

        val result = f.repository.move(id, Location.FREEZER)

        assertEquals(MoveResult.Moved(id, f.today.plusDays(270), wasPastUseBy = false, actionId = ANY_ACTION), result.anyAction())
        assertEquals(
            before.copy(location = Location.FREEZER, useBy = f.today.plusDays(270), useByUserSet = false, frozenAt = f.now),
            f.item(id),
        )
        val event = f.events(id).last()
        assertEquals(EventType.MOVE, event.type)
        assertEquals(f.now, event.occurredAt)
        assertEquals(f.chicken, event.ingredientId)
        assertEquals(Location.FRIDGE, event.locationFrom)
        assertEquals(Location.FREEZER, event.locationTo)
        assertEquals(before.toModel(), event.itemSnapshot)
        assertNull(event.amountDelta)
        assertFalse(event.wasUseSoon)
        assertEquals(listOf(event), f.actionEvents(event.actionId))
    }

    @Test
    fun `moving out of the freezer clears the frozen date`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")
        f.repository.move(id, Location.FREEZER)

        val result = f.repository.move(id, Location.FRIDGE).moved()

        assertEquals(f.today.plusDays(2), result.useBy)
        val item = f.item(id)!!
        assertEquals(Location.FRIDGE, item.location)
        assertNull(item.frozenAt)
        assertEquals(f.now, f.events(id).last().itemSnapshot?.frozenAt)
    }

    @Test
    fun `moving between the pantry and the fridge leaves no frozen date`() = runTest(dispatcher) {
        val id = add(f.salsa, Location.PANTRY, 400.0, "ml")

        f.repository.move(id, Location.FRIDGE)

        assertNull(f.item(id)!!.frozenAt)
    }

    @Test
    fun `with no shelf life at the new location the move needs a use-by`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")
        val before = f.item(id)!!
        val eventCount = f.count("inventory_event")

        assertEquals(MoveResult.NeedsUseBy(Location.PANTRY), f.repository.move(id, Location.PANTRY))
        assertEquals(MoveResult.NeedsUseBy(Location.PANTRY), f.repository.move(id, Location.PANTRY, amount = 100.0, unit = "g"))

        assertEquals(before, f.item(id))
        assertEquals(eventCount, f.count("inventory_event"))
    }

    @Test
    fun `a use-by from the user is used and stored as user-set`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")

        val result = f.repository.move(id, Location.PANTRY, useBy = f.today.plusDays(1))

        assertEquals(MoveResult.Moved(id, f.today.plusDays(1), wasPastUseBy = false, actionId = ANY_ACTION), result.anyAction())
        val item = f.item(id)!!
        assertEquals(Location.PANTRY, item.location)
        assertEquals(f.today.plusDays(1), item.useBy)
        assertTrue(item.useByUserSet)
    }

    @Test
    fun `a never-expiring ingredient has no use-by after moving`() = runTest(dispatcher) {
        val id = addLevel(f.salt, Location.PANTRY)

        val result = f.repository.move(id, Location.FRIDGE)

        assertEquals(MoveResult.Moved(id, null, wasPastUseBy = false, actionId = ANY_ACTION), result.anyAction())
        assertNull(f.item(id)!!.useBy)
    }

    @Test
    fun `an opened item moved out of the freezer keeps its after-opening limit`() = runTest(dispatcher) {
        val id = add(f.salsa, Location.FRIDGE, 400.0, "ml")
        f.repository.markOpened(id)
        update(id) { it.copy(location = Location.FREEZER) }

        val result = f.repository.move(id, Location.PANTRY).moved()

        assertEquals(f.today.plusDays(14), result.useBy)
        assertEquals(f.now, f.item(id)!!.openedAt)
    }

    @Test
    fun `an opened item moved into the freezer gets the freezer shelf life`() = runTest(dispatcher) {
        f.db.ingredientDao().update(f.db.ingredientDao().getById(f.salsa)!!.copy(freezerDays = 180))
        val id = add(f.salsa, Location.FRIDGE, 400.0, "ml")
        f.repository.markOpened(id)

        val result = f.repository.move(id, Location.FREEZER).moved()

        assertEquals(f.today.plusDays(180), result.useBy)
    }

    @Test
    fun `the result says whether the item was past its use-by`() = runTest(dispatcher) {
        val expired = add(f.chicken, Location.FRIDGE, 500.0, "g", useBy = f.today.minusDays(1))
        val lastDay = add(f.chicken, Location.FRIDGE, 500.0, "g", useBy = f.today)

        assertTrue(f.repository.move(expired, Location.FREEZER).moved().wasPastUseBy)
        assertFalse(f.repository.move(lastDay, Location.FREEZER).moved().wasPastUseBy)
    }

    // Partial moves

    @Test
    fun `moving part of a batch splits it`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g", useBy = f.today.plusDays(1))
        val before = f.item(id)!!

        val result = f.repository.move(id, Location.FREEZER, amount = 0.2, unit = "kg").moved()

        val partId = result.itemId
        assertTrue(partId != id)
        assertEquals(f.today.plusDays(270), result.useBy)
        assertEquals(before.copy(amount = 300.0), f.item(id))
        assertEquals(
            before.copy(
                id = partId,
                location = Location.FREEZER,
                amount = 200.0,
                useBy = f.today.plusDays(270),
                useByUserSet = false,
                frozenAt = f.now,
            ),
            f.item(partId),
        )
        val (rest, part) = f.actionEvents(f.events(partId).single().actionId)
        assertEquals(EventType.ADJUST, rest.type)
        assertEquals(id, rest.inventoryItemId)
        assertEquals(-200.0, rest.amountDelta!!, 1e-9)
        assertEquals(before.toModel(), rest.itemSnapshot)
        assertNull(rest.locationFrom)
        assertEquals(EventType.MOVE, part.type)
        assertEquals(partId, part.inventoryItemId)
        assertEquals(200.0, part.amountDelta!!, 1e-9)
        assertNull(part.itemSnapshot)
        assertEquals(Location.FRIDGE, part.locationFrom)
        assertEquals(Location.FREEZER, part.locationTo)
    }

    @Test
    fun `moving at least the whole batch moves all of it`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")

        val result = f.repository.move(id, Location.FREEZER, amount = 600.0, unit = "g")

        assertEquals(id, result.moved().itemId)
        assertEquals(listOf(f.item(id)), f.items(f.chicken))
        assertEquals(500.0, f.item(id)!!.amount!!, 1e-9)
        assertEquals(EventType.MOVE, f.events(id).last().type)
    }

    @Test
    fun `a unit with no known factor needs a conversion`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FRIDGE, 500.0, "g")
        val before = f.item(id)!!

        val result = f.repository.move(id, Location.FREEZER, amount = 1.0, unit = "cup")

        assertEquals(MoveResult.NeedsConversion("cup", BaseUnit.GRAM), result)
        assertEquals(before, f.item(id))
    }

    // Level items

    @Test
    fun `a level item moves whole when its ingredient has none at the new location`() = runTest(dispatcher) {
        val id = addLevel(f.soySauce, Location.PANTRY, Level.LOW)

        val result = f.repository.move(id, Location.FRIDGE)

        assertEquals(MoveResult.Moved(id, f.today.plusDays(365), wasPastUseBy = false, actionId = ANY_ACTION), result.anyAction())
        assertEquals(Location.FRIDGE, f.item(id)!!.location)
        assertEquals(Level.LOW, f.item(id)!!.level)
        assertEquals(Level.LOW, f.events(id).last().levelAfter)
    }

    @Test
    fun `a level item moved onto the ingredient's level item there merges into it`() = runTest(dispatcher) {
        val target = addLevel(f.soySauce, Location.FRIDGE, Level.LOW)
        f.repository.setUseBy(target, f.today.plusDays(10))
        val openedEarlier = f.now.minusSeconds(86_400)
        update(target) { it.copy(openedAt = openedEarlier) }
        val id = addLevel(f.soySauce, Location.PANTRY, Level.FULL)
        update(id) { it.copy(openedAt = f.now) }
        val targetBefore = f.item(target)!!
        val before = f.item(id)!!

        val result = f.repository.move(id, Location.FRIDGE)

        assertEquals(MoveResult.Moved(target, f.today.plusDays(10), wasPastUseBy = false, actionId = ANY_ACTION), result.anyAction())
        assertNull(f.item(id))
        assertEquals(
            targetBefore.copy(level = Level.FULL, openedAt = openedEarlier),
            f.item(target),
        )
        val (moved, merged) = f.actionEvents(f.events(target).last().actionId)
        assertEquals(EventType.MOVE, moved.type)
        assertEquals(before.toModel(), moved.itemSnapshot)
        assertEquals(Location.PANTRY, moved.locationFrom)
        assertEquals(Location.FRIDGE, moved.locationTo)
        assertEquals(EventType.ADJUST, merged.type)
        assertEquals(target, merged.inventoryItemId)
        assertEquals(targetBefore.toModel(), merged.itemSnapshot)
        assertEquals(Level.FULL, merged.levelAfter)
    }

    @Test
    fun `a merge takes the moved item's use-by when it is earlier`() = runTest(dispatcher) {
        val target = addLevel(f.soySauce, Location.FRIDGE, Level.LOW)
        f.repository.setUseBy(target, f.today.plusDays(400))
        val id = addLevel(f.soySauce, Location.PANTRY, Level.FULL)

        val result = f.repository.move(id, Location.FRIDGE).moved()

        assertEquals(f.today.plusDays(365), result.useBy)
        assertFalse(f.item(target)!!.useByUserSet)
    }

    // Leftovers

    @Test
    fun `leftovers moved to the freezer keep for the freezer default`() = runTest(dispatcher) {
        val id = leftoverFromMeal(portions = 4.0, 4)

        val result = f.repository.move(id, Location.FREEZER)

        assertEquals(MoveResult.Moved(id, f.today.plusDays(RecipeDefaults.LEFTOVERS_FREEZER_DAYS.toLong()), false, actionId = ANY_ACTION), result.anyAction())
        val item = f.item(id)!!
        assertEquals(Location.FREEZER, item.location)
        assertEquals(f.now, item.frozenAt)
        assertEquals(InventoryKind.LEFTOVER, f.events(id).last().itemSnapshot?.kind)
        assertEquals(item.mealId, f.events(id).last().mealId)
    }

    @Test
    fun `part of a leftover moves as a new leftover`() = runTest(dispatcher) {
        val id = leftoverFromMeal(portions = 4.0, 4)
        val before = f.item(id)!!

        val result = f.repository.move(id, Location.FREEZER, amount = 3.0).moved()

        assertEquals(before.copy(amount = 1.0), f.item(id))
        val part = f.item(result.itemId)!!
        assertEquals(3.0, part.amount!!, 1e-9)
        assertEquals(before.name, part.name)
        assertEquals(before.mealId, part.mealId)
        assertEquals(Location.FREEZER, part.location)
        assertEquals(listOf(EventType.ADJUST, EventType.MOVE), f.actionEvents(f.events(part.id).single().actionId).map { it.type })
    }

    @Test
    fun `leftovers moved to the fridge keep for the lowest keep days of the meal's recipes`() = runTest(dispatcher) {
        val id = leftoverFromMeal(portions = 2.0, 4, 2, null)
        update(id) { it.copy(location = Location.FREEZER, frozenAt = f.now) }

        assertEquals(f.today.plusDays(2), f.repository.move(id, Location.FRIDGE).moved().useBy)
        assertNull(f.item(id)!!.frozenAt)
    }

    @Test
    fun `leftovers with no recipe keep days moved to the fridge use the default`() = runTest(dispatcher) {
        val id = f.leftover(location = Location.FREEZER)

        val result = f.repository.move(id, Location.FRIDGE).moved()

        assertEquals(f.today.plusDays(RecipeDefaults.LEFTOVERS_KEEP_DAYS.toLong()), result.useBy)
    }

    @Test
    fun `leftovers moved to the pantry need a use-by`() = runTest(dispatcher) {
        val id = f.leftover()

        assertEquals(MoveResult.NeedsUseBy(Location.PANTRY), f.repository.move(id, Location.PANTRY))
        assertEquals(Location.FRIDGE, f.item(id)!!.location)
    }

    // Errors

    @Test
    fun `a missing item is not found`() = runTest(dispatcher) {
        assertEquals(MoveResult.ItemNotFound, f.repository.move(999, Location.FREEZER))
    }

    @Test
    fun `calls that don't fit the item throw`() = runTest(dispatcher) {
        val chicken = add(f.chicken, Location.FRIDGE, 500.0, "g")
        val oil = addLevel(f.oil, Location.PANTRY)
        val leftover = f.leftover()

        assertThrowsIllegalArgument { f.repository.move(chicken, Location.FRIDGE) }
        assertThrowsIllegalArgument { f.repository.move(chicken, Location.FREEZER, 0.0, "g") }
        assertThrowsIllegalArgument { f.repository.move(chicken, Location.FREEZER, Double.NaN, "g") }
        assertThrowsIllegalArgument { f.repository.move(oil, Location.FRIDGE, 1.0, null) }
        assertThrowsIllegalArgument { f.repository.move(leftover, Location.FREEZER, 1.0, "g") }
    }
}
