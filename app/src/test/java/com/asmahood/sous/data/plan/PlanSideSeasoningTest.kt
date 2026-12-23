package com.asmahood.sous.data.plan

import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.testing.SousTestRunner
import java.time.Instant
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A side's own seasoning, glaze or dressing on planned meals (#364): pre-selected when a seasoned
 * side is planned or swapped in, changed per dish with setSeasoning, each going with its own dish.
 */
@RunWith(SousTestRunner::class)
class PlanSideSeasoningTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(Instant.parse("2026-12-02T12:00:00Z"), dispatcher)
    private val repository by lazy { OfflinePlanRepository(f.db, f.clock, f.settings, f.repository) }
    private val dao get() = f.db.planDao()
    private val dinner get() = SlotRef(f.today.plusDays(1), MealType.DINNER)

    private var honeyGlaze = 0L
    private var mapleGlaze = 0L

    @Before
    fun setUp(): Unit = runTest(dispatcher) {
        f.seed()
        f.setSettings { it.copy(dinnerPortions = 2, lunchPortions = 1) }
        honeyGlaze = glaze("Honey glaze")
        mapleGlaze = glaze("Maple glaze")
        season(f.garlicChicken, Seasoning.RUBBED, comesWith = f.cajunRub)
        season(f.garlicBread, Seasoning.GLAZED, comesWith = honeyGlaze)
    }

    @After
    fun tearDown() = f.close()

    private suspend fun glaze(name: String): Long {
        val id = f.recipe(name, RecipeType.GLAZE)
        f.lines(id, KitchenFixture.Line(f.inventory.salt, null))
        f.awaitState { it.snapshot.recipe(id) != null }
        return id
    }

    /** Seasons [recipeId] as [seasoning], coming with [comesWith] (its default, #387). */
    private suspend fun season(recipeId: Long, seasoning: Seasoning, comesWith: Long) {
        f.db.recipeDao().update(dao.getRecipes(listOf(recipeId)).single().copy(seasoning = seasoning, defaultSeasoningId = comesWith))
        f.awaitState { it.snapshot.recipe(recipeId)?.defaultSeasoningId == comesWith }
    }

    private suspend fun addWithBread(): AddMealResult.Added =
        repository.addMeal(dinner, f.garlicChicken, listOf(f.garlicBread)) as AddMealResult.Added

    private suspend fun dishes(mealId: Long): List<MealDishEntity> = dao.getDishes(mealId).sortedBy { it.id }

    /** Each seasoning dish's recipe id with the recipe id of the dish it goes with. */
    private suspend fun pairs(mealId: Long): Set<Pair<Long?, Long?>> {
        val dishes = dishes(mealId)
        return dishes.filter { it.role == DishRole.SEASONING }
            .map { seasoning -> seasoning.recipeId to dishes.single { it.id == seasoning.forDishId }.recipeId }
            .toSet()
    }

    @Test
    fun `planning a meal pre-selects the main's rub and the glazed side's glaze, each with its dish`() = runTest(dispatcher) {
        val added = addWithBread()

        assertEquals(f.cajunRub, added.seasoningId)
        assertEquals(mapOf(f.garlicBread to honeyGlaze), added.sideSeasoningIds)
        assertEquals(mapOf(f.garlicBread to dishes(added.mealId).single { it.role == DishRole.SIDE }.id), added.sideDishIds)
        assertEquals(setOf(f.cajunRub to f.garlicChicken, honeyGlaze to f.garlicBread), pairs(added.mealId))
        assertEquals(
            listOf(DishRole.MAIN, DishRole.SIDE, DishRole.SEASONING, DishRole.SEASONING),
            dishes(added.mealId).map { it.role },
        )
    }

    @Test
    fun `setting the side's glaze changes only the side's`() = runTest(dispatcher) {
        val mealId = addWithBread().mealId
        val bread = dishes(mealId).single { it.role == DishRole.SIDE }

        assertEquals(SetSeasoningResult.Set(), repository.setSeasoning(mealId, mapleGlaze, forDishId = bread.id))
        assertEquals(setOf(f.cajunRub to f.garlicChicken, mapleGlaze to f.garlicBread), pairs(mealId))

        assertEquals(SetSeasoningResult.Set(), repository.setSeasoning(mealId, null, forDishId = bread.id))
        assertEquals(setOf(f.cajunRub to f.garlicChicken), pairs(mealId))

        // None for the main leaves the side's glaze.
        repository.setSeasoning(mealId, honeyGlaze, forDishId = bread.id)
        assertEquals(SetSeasoningResult.Set(), repository.setSeasoning(mealId, null))
        assertEquals(setOf(honeyGlaze to f.garlicBread), pairs(mealId))
    }

    @Test
    fun `a side's seasoning must be the type its choice pairs with, on a main or side of the meal`() = runTest(dispatcher) {
        val mealId = addWithBread().mealId
        val bread = dishes(mealId).single { it.role == DishRole.SIDE }
        val rub = dishes(mealId).first { it.role == DishRole.SEASONING }

        assertEquals(SetSeasoningResult.NotApplicable, repository.setSeasoning(mealId, f.cajunRub, forDishId = bread.id))
        assertEquals(SetSeasoningResult.NotApplicable, repository.setSeasoning(mealId, honeyGlaze))
        assertEquals(SetSeasoningResult.NotApplicable, repository.setSeasoning(mealId, honeyGlaze, forDishId = rub.id))
        assertEquals(SetSeasoningResult.NotApplicable, repository.setSeasoning(mealId, null, forDishId = 9_999))
        assertEquals(setOf(f.cajunRub to f.garlicChicken, honeyGlaze to f.garlicBread), pairs(mealId))
    }

    @Test
    fun `swapping the side re-picks its seasoning and keeps the main's`() = runTest(dispatcher) {
        val mealId = addWithBread().mealId
        val bread = dishes(mealId).single { it.role == DishRole.SIDE }
        val carrots = f.recipe("Roast carrots", RecipeType.SIDE)
        season(carrots, Seasoning.GLAZED, comesWith = honeyGlaze)
        val plain = f.recipe("Green salad", RecipeType.SIDE)
        f.awaitState { it.snapshot.recipe(plain) != null }

        repository.swapDish(mealId, bread.id, carrots)
        assertEquals(setOf(f.cajunRub to f.garlicChicken, honeyGlaze to carrots), pairs(mealId))

        repository.swapDish(mealId, bread.id, plain)
        assertEquals(setOf(f.cajunRub to f.garlicChicken), pairs(mealId))
    }

    @Test
    fun `swapping the main keeps the side's glaze`() = runTest(dispatcher) {
        val mealId = addWithBread().mealId
        val main = dishes(mealId).single { it.role == DishRole.MAIN }

        repository.swapDish(mealId, main.id, f.chickenStew)

        assertEquals(setOf(honeyGlaze to f.garlicBread), pairs(mealId))
        assertTrue(dishes(mealId).none { it.role == DishRole.SEASONING && it.recipeId == f.cajunRub })
    }
}
