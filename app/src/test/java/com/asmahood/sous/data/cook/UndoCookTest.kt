package com.asmahood.sous.data.cook

import com.asmahood.sous.data.inventory.AdjustResult
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.data.kitchen.KitchenEngine
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.engine.cook.CookDeductionPlanner
import com.asmahood.sous.engine.cook.CookDish
import com.asmahood.sous.engine.cook.DeductionPlan
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.testing.SousTestRunner
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Undoing a cook over a real database: the inventory, the meal and the plan come back as they were. */
@RunWith(SousTestRunner::class)
class UndoCookTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(Instant.parse("2026-12-02T12:00:00Z"), dispatcher)
    private val inv get() = f.inventory
    private val repository by lazy { OfflineCookRepository(f.db, f.clock, f.settings, inv.repository) }
    private val cookDao get() = f.db.cookDao()

    /** Seeded: chicken 600 g (fridge, +10 d), garlic 1 bulb (pantry, +30 d), salt Full. */
    private var chickenBatch = 0L
    private var saltItem = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        val items = f.db.inventoryItemDao()
        chickenBatch = items.getForIngredient(inv.chicken).single().id
        saltItem = items.getForIngredient(inv.salt).single().id
    }

    @After
    fun tearDown() = f.close()

    private suspend fun plan(vararg dishes: CookDish, mealId: Long? = null): DeductionPlan {
        val snapshot = KitchenEngine.snapshot(f.db.kitchenStateDao().load(f.today), f.settings.settings.value, f.clock.now, ZoneOffset.UTC)
        return CookDeductionPlanner.plan(snapshot, dishes.toList(), mealId)
    }

    private suspend fun cook(request: MarkCooked): MarkCookedResult.Cooked = repository.markCooked(request) as MarkCookedResult.Cooked

    private suspend fun inventory() = f.db.kitchenStateDao().load(f.today).inventory

    private fun rows(): Map<String, Int> =
        listOf("meal", "meal_dish", "plan_slot", "inventory_item", "inventory_event").associateWith { inv.count(it) }

    @Test
    fun `an unplanned cook is undone exactly, with its meal, dishes and slot gone`() = runTest(dispatcher) {
        // Chicken stew opens the canned tomatoes; garlic bread uses garlic; salt is set Out.
        f.batch(inv.cannedTomatoes, 3.0, useBy = f.today.plusDays(700), location = Location.PANTRY)
        f.batch(inv.salsa, 100.0, useBy = f.today.plusDays(300), location = Location.PANTRY)
        val inventoryBefore = inventory()
        val rowsBefore = rows()
        val plan = plan(CookDish(f.chickenStew, 2), CookDish(f.garlicBread, 2))

        val result = cook(MarkCooked(plan, portions = 2, stapleLevels = mapOf(saltItem to Level.OUT), leftovers = Leftovers(1)))
        assertEquals(result.mealId, cookDao.getSlot(f.today, MealType.LUNCH)?.mealId)

        assertEquals(UndoResult.Undone, repository.undoCook(result))

        assertEquals(inventoryBefore, inventory())
        assertEquals(rowsBefore, rows())
        assertNull(cookDao.getMeal(result.mealId))
        assertTrue(cookDao.getDishes(result.mealId).isEmpty())
        assertNull(cookDao.getSlot(f.today, MealType.LUNCH))
        // Undoing again finds nothing to undo.
        assertEquals(UndoResult.NotFound, repository.undoCook(result))
        assertEquals(rowsBefore, rows())
    }

    @Test
    fun `a cook at a time finer than a millisecond is undone`() = runTest(dispatcher) {
        // The device clock can be finer than the database, which keeps epoch millis.
        f.clock.now = Instant.parse("2026-12-02T12:00:00.123456789Z")
        val rowsBefore = rows()
        val result = cook(MarkCooked(plan(CookDish(f.garlicChicken, 4)), portions = 4, leftovers = Leftovers(2)))

        assertEquals(UndoResult.Undone, repository.undoCook(result))
        assertEquals(rowsBefore, rows())
    }

    @Test
    fun `a planned meal goes back to planned with its portions, dishes and slot`() = runTest(dispatcher) {
        val mealId = f.meals.plannedMeal(f.garlicChicken, "Garlic chicken", f.today.plusDays(1))
        val mealBefore = checkNotNull(cookDao.getMeal(mealId))
        val dishesBefore = cookDao.getDishes(mealId)
        val slotBefore = cookDao.getSlot(f.today.plusDays(1), MealType.DINNER)
        val inventoryBefore = inventory()
        val rowsBefore = rows()

        val result = cook(MarkCooked(plan(CookDish(f.garlicChicken, 3), mealId = mealId), portions = 3, leftovers = Leftovers(2)))
        assertEquals(MealStatus.COOKED, cookDao.getMeal(mealId)?.status)

        assertEquals(UndoResult.Undone, repository.undoCook(result))

        val meal = checkNotNull(cookDao.getMeal(mealId))
        assertEquals(mealBefore, meal)
        assertEquals(MealStatus.PLANNED, meal.status)
        assertNull(meal.cookedAt)
        assertEquals(4, meal.portions)
        assertNull(meal.leftoverPortions)
        assertEquals(dishesBefore, cookDao.getDishes(mealId))
        assertEquals(slotBefore, cookDao.getSlot(f.today.plusDays(1), MealType.DINNER))
        assertEquals(inventoryBefore, inventory())
        assertEquals(rowsBefore, rows())
        assertEquals(UndoResult.NotFound, repository.undoCook(result))
    }

    @Test
    fun `leftovers in the fridge and freezer are removed`() = runTest(dispatcher) {
        val rowsBefore = rows()
        val result = cook(MarkCooked(plan(CookDish(f.garlicChicken, 4)), portions = 4, leftovers = Leftovers(3, toFreezer = 1)))
        assertEquals(2, result.leftoverItemIds.size)

        assertEquals(UndoResult.Undone, repository.undoCook(result))

        result.leftoverItemIds.forEach { assertNull(inv.item(it)) }
        assertEquals(0, inv.count("inventory_item WHERE kind = 'LEFTOVER'"))
        assertEquals(rowsBefore, rows())
    }

    @Test
    fun `a rub made ahead is undone, with its prepared item and meal gone`() = runTest(dispatcher) {
        val inventoryBefore = inventory()
        val rowsBefore = rows()
        val result = cook(MarkCooked(plan(CookDish(f.cajunRub, 2)), portions = 2))
        val rub = result.preparedItemIds.single()

        assertEquals(UndoResult.Undone, repository.undoCook(result))

        assertNull(inv.item(rub))
        assertNull(cookDao.getMeal(result.mealId))
        assertEquals(inventoryBefore, inventory())
        assertEquals(rowsBefore, rows())
    }

    @Test
    fun `a cook that changed no inventory still undoes its meal and slot`() = runTest(dispatcher) {
        val rowsBefore = rows()
        // The big feast needs nothing that's in stock.
        val result = cook(MarkCooked(plan(CookDish(f.bigFeast, 2)), portions = 2))
        assertTrue(inv.actionEvents(result.actionId).isEmpty())
        assertEquals(result.mealId, cookDao.getSlot(f.today, MealType.LUNCH)?.mealId)

        assertEquals(UndoResult.Undone, repository.undoCook(result))

        assertNull(cookDao.getMeal(result.mealId))
        assertNull(cookDao.getSlot(f.today, MealType.LUNCH))
        assertEquals(rowsBefore, rows())
        assertEquals(UndoResult.NotFound, repository.undoCook(result))
    }

    @Test
    fun `a later change to a deducted batch supersedes the undo and changes nothing`() = runTest(dispatcher) {
        val mealId = f.meals.plannedMeal(f.garlicChicken, "Garlic chicken", f.today)
        val result = cook(MarkCooked(plan(CookDish(f.garlicChicken, 2), mealId = mealId), portions = 2))
        val used = inv.repository.useSome(chickenBatch, 50.0, "g")
        assertTrue(used.toString(), used is AdjustResult.Updated)
        val inventoryAfter = inventory()
        val mealAfter = cookDao.getMeal(mealId)
        val rowsAfter = rows()

        assertEquals(UndoResult.Superseded, repository.undoCook(result))

        assertEquals(inventoryAfter, inventory())
        assertEquals(mealAfter, cookDao.getMeal(mealId))
        assertEquals(MealStatus.COOKED, mealAfter?.status)
        assertEquals(rowsAfter, rows())
    }

    @Test
    fun `eating the leftovers supersedes the undo`() = runTest(dispatcher) {
        val result = cook(MarkCooked(plan(CookDish(f.garlicChicken, 3)), portions = 3, leftovers = Leftovers(1)))
        inv.repository.useAll(result.leftoverItemIds.single())
        val rowsAfter = rows()

        assertEquals(UndoResult.Superseded, repository.undoCook(result))

        assertEquals(MealStatus.COOKED, cookDao.getMeal(result.mealId)?.status)
        assertEquals(rowsAfter, rows())
    }

    @Test
    fun `a rated meal can't be undone and nothing changes`() = runTest(dispatcher) {
        val result = cook(MarkCooked(plan(CookDish(f.garlicChicken, 2)), portions = 2, leftovers = Leftovers(1)))
        val dish = cookDao.getDishes(result.mealId).single()
        f.db.openHelper.writableDatabase.execSQL(
            "UPDATE meal_dish SET rating = ?, rated_at = ? WHERE id = ?",
            arrayOf<Any>(Rating.UP.name, 1_000L, dish.id),
        )
        val inventoryAfter = inventory()
        val rowsAfter = rows()

        assertEquals(UndoResult.Superseded, repository.undoCook(result))

        assertEquals(inventoryAfter, inventory())
        assertEquals(MealStatus.COOKED, cookDao.getMeal(result.mealId)?.status)
        assertEquals(rowsAfter, rows())
    }

    @Test
    fun `an edited meal can't be undone`() = runTest(dispatcher) {
        val result = cook(MarkCooked(plan(CookDish(f.garlicChicken, 2)), portions = 2))
        val meal = checkNotNull(cookDao.getMeal(result.mealId))
        cookDao.updateMeal(meal.copy(portions = 3))

        assertEquals(UndoResult.Superseded, repository.undoCook(result))

        assertEquals(3, cookDao.getMeal(result.mealId)?.portions)
    }
}
