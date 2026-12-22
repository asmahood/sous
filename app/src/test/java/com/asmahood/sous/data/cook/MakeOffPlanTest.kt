package com.asmahood.sous.data.cook

import com.asmahood.sous.data.inventory.AdjustResult
import com.asmahood.sous.data.inventory.InventoryEntry
import com.asmahood.sous.data.inventory.MoveResult
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.data.kitchen.KitchenEngine
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.rating.OfflineRatingRepository
import com.asmahood.sous.data.recipe.RecipeDefaults
import com.asmahood.sous.engine.cook.CookDeductionPlanner
import com.asmahood.sous.engine.cook.CookDish
import com.asmahood.sous.engine.cook.DeductionPlan
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousTestRunner
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Making a snack or dessert off-plan (#368): the cooked-meal action with one dish, no slot, and
 * the servings not eaten now kept as a prepared item counted in servings.
 */
@RunWith(SousTestRunner::class)
class MakeOffPlanTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(Instant.parse("2026-12-02T12:00:00Z"), dispatcher)
    private val repository by lazy { OfflineCookRepository(f.db, f.clock, f.settings, f.inventory.repository) }
    private val inv get() = f.inventory
    private val cookDao get() = f.db.cookDao()

    /** Seeded: chicken 600 g (fridge). */
    private var chickenBatch = 0L

    /** Protein balls: 50 g of chicken (an ingredient with exact stock) per 2 servings. */
    private var proteinBalls = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        chickenBatch = f.db.inventoryItemDao().getForIngredient(inv.chicken).single().id
        proteinBalls = f.recipe("Protein balls", RecipeType.SNACK)
        f.lines(proteinBalls, KitchenFixture.Line(inv.chicken, 50.0, "g"))
    }

    @After
    fun tearDown() = f.close()

    private suspend fun plan(recipeId: Long, servings: Int, vararg others: CookDish): DeductionPlan {
        val snapshot = KitchenEngine.snapshot(f.db.kitchenStateDao().load(f.today), f.settings.settings.value, f.clock.now, ZoneOffset.UTC)
        return CookDeductionPlanner.plan(snapshot, listOf(CookDish(recipeId, servings)) + others, null)
    }

    private suspend fun make(recipeId: Long, made: Int, eaten: Int, toFreezer: Int = 0): MarkCookedResult.Cooked =
        repository.markCooked(
            MarkCooked(plan(recipeId, made), portions = made, leftovers = Leftovers(made - eaten, toFreezer)),
        ) as MarkCookedResult.Cooked

    private fun setKeepDays(recipeId: Long, days: Int) =
        f.db.openHelper.writableDatabase.execSQL("UPDATE recipe SET leftovers_keep_days = $days WHERE id = $recipeId")

    @Test
    fun `making a snack deducts it, saves one snack dish with no slot and keeps the rest as servings`() = runTest(dispatcher) {
        val result = make(proteinBalls, made = 6, eaten = 1)

        // 6 servings of a 2-serving recipe: 150 g of chicken.
        assertEquals(450.0, inv.item(chickenBatch)?.amount)
        val meal = checkNotNull(cookDao.getMeal(result.mealId))
        assertEquals(MealStatus.COOKED, meal.status)
        assertEquals(6, meal.portions)
        assertEquals(5, meal.leftoverPortions)
        val dish = cookDao.getDishes(result.mealId).single()
        assertEquals(DishRole.SNACK, dish.role)
        assertEquals("Protein balls", dish.recipeName)
        assertEquals(0, inv.count("plan_slot"))

        val servings = checkNotNull(inv.item(result.leftoverItemIds.single()))
        assertEquals(InventoryKind.PREPARED, servings.kind)
        assertEquals(proteinBalls, servings.recipeId)
        assertNull(servings.mealId)
        assertEquals("Protein balls", servings.name)
        assertEquals(5.0, servings.amount)
        assertNull(servings.level)
        assertEquals(Location.FRIDGE, servings.location)
        assertEquals(f.today.plusDays(RecipeDefaults.SNACK_KEEP_DAYS.toLong()), servings.useBy)
        assertTrue(result.preparedItemIds.isEmpty())
        val add = inv.actionEvents(result.actionId).single { it.inventoryItemId == servings.id }
        assertEquals(EventType.ADD, add.type)
        assertEquals(5.0, add.amountDelta)
    }

    @Test
    fun `a dessert keeps its recipe's days in the fridge and part can go to the freezer`() = runTest(dispatcher) {
        val brownies = f.recipe("Brownies", RecipeType.DESSERT)
        setKeepDays(brownies, 5)

        val result = make(brownies, made = 9, eaten = 1, toFreezer = 4)

        assertEquals(DishRole.DESSERT, cookDao.getDishes(result.mealId).single().role)
        val (fridge, freezer) = result.leftoverItemIds.map { checkNotNull(inv.item(it)) }
        assertEquals(4.0, fridge.amount)
        assertEquals(Location.FRIDGE, fridge.location)
        assertEquals(f.today.plusDays(5), fridge.useBy)
        assertEquals(4.0, freezer.amount)
        assertEquals(Location.FREEZER, freezer.location)
        assertEquals(f.today.plusDays(RecipeDefaults.LEFTOVERS_FREEZER_DAYS.toLong()), freezer.useBy)
        assertEquals(f.clock.now, freezer.frozenAt)
    }

    @Test
    fun `a dessert with no days of its own keeps the dessert default`() = runTest(dispatcher) {
        val pudding = f.recipe("Chocolate pudding", RecipeType.DESSERT)
        val servings = checkNotNull(inv.item(make(pudding, made = 4, eaten = 2).leftoverItemIds.single()))
        assertEquals(f.today.plusDays(RecipeDefaults.DESSERT_KEEP_DAYS.toLong()), servings.useBy)
    }

    @Test
    fun `all eaten now keeps nothing`() = runTest(dispatcher) {
        val result = make(proteinBalls, made = 2, eaten = 2)
        assertTrue(result.leftoverItemIds.isEmpty())
        assertEquals(0, inv.count("plan_slot"))
    }

    @Test
    fun `undo puts the stock back and removes the servings and the meal`() = runTest(dispatcher) {
        val result = make(proteinBalls, made = 6, eaten = 1)

        assertEquals(UndoResult.Undone, repository.undoCook(result))

        assertEquals(600.0, inv.item(chickenBatch)?.amount)
        assertNull(inv.item(result.leftoverItemIds.single()))
        assertNull(cookDao.getMeal(result.mealId))
        assertEquals(0, inv.count("meal_dish"))
    }

    @Test
    fun `servings are eaten one at a time, the last removes them, and undo brings one back`() = runTest(dispatcher) {
        val id = make(proteinBalls, made = 3, eaten = 1).leftoverItemIds.single()

        val first = inv.repository.eatPortions(id) as AdjustResult.Updated
        assertEquals(1.0, inv.item(id)?.amount)
        assertEquals(EventType.EAT, inv.actionEvents(checkNotNull(first.actionId)).single().type)
        val last = inv.repository.eatPortions(id) as AdjustResult.Updated
        assertTrue(last.removed)
        assertNull(inv.item(id))

        assertEquals(UndoResult.Undone, inv.repository.undo(checkNotNull(last.actionId)))
        assertEquals(1.0, inv.item(id)?.amount)
    }

    @Test
    fun `the kitchen lists servings, and some can be moved to the freezer`() = runTest(dispatcher) {
        val id = make(proteinBalls, made = 6, eaten = 1).leftoverItemIds.single()
        val entry = inv.repository.observeInventory(null).first().filterIsInstance<InventoryEntry.Prepared>().single()
        assertEquals(5.0, entry.servings)
        assertNull(entry.level)

        val moved = inv.repository.move(id, Location.FREEZER, amount = 2.0) as MoveResult.Moved

        assertEquals(3.0, inv.item(id)?.amount)
        val frozen = checkNotNull(inv.item(moved.itemId))
        assertEquals(2.0, frozen.amount)
        assertEquals(InventoryKind.PREPARED, frozen.kind)
        assertEquals(f.today.plusDays(RecipeDefaults.LEFTOVERS_FREEZER_DAYS.toLong()), frozen.useBy)
        // Back to the fridge: the recipe's (default) snack days.
        inv.repository.move(moved.itemId, Location.FRIDGE)
        assertEquals(f.today.plusDays(RecipeDefaults.SNACK_KEEP_DAYS.toLong()), inv.item(moved.itemId)?.useBy)
    }

    @Test
    fun `a snack made is waiting for a rating`() = runTest(dispatcher) {
        val result = make(proteinBalls, made = 2, eaten = 2)

        val unrated = OfflineRatingRepository(f.db, f.clock).unratedMeals.first().single()

        assertEquals(result.mealId, unrated.mealId)
        assertEquals("Protein balls", unrated.offPlan?.recipeName)
        assertNull(unrated.main)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a snack with other dishes is refused`(): Unit = runTest(dispatcher) {
        repository.markCooked(MarkCooked(plan(proteinBalls, 2, CookDish(f.garlicChicken, 2)), portions = 2))
    }
}
