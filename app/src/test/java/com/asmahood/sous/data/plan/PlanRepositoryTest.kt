package com.asmahood.sous.data.plan

import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.testing.SousTestRunner
import java.time.Instant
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

/** Planning meals over a real database (#36 AC1, AC2, AC5, AC6 remove, AC7). */
@RunWith(SousTestRunner::class)
class PlanRepositoryTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(Instant.parse("2026-12-02T12:00:00Z"), dispatcher)
    private val repository by lazy { OfflinePlanRepository(f.db, f.clock, f.settings, f.repository) }
    private val dao get() = f.db.planDao()
    private val tomorrow get() = f.today.plusDays(1)
    private val dinner get() = SlotRef(tomorrow, MealType.DINNER)

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        f.setSettings { it.copy(dinnerPortions = 2, lunchPortions = 1) }
    }

    @After
    fun tearDown() = f.close()

    private suspend fun add(
        slot: SlotRef = dinner,
        main: Long = f.garlicChicken,
        sides: List<Long> = emptyList(),
        portions: Int? = null,
    ): AddMealResult.Added = repository.addMeal(slot, main, sides, portions) as AddMealResult.Added

    private fun leftovers(mealId: Long, slot: SlotRef) = f.meals.slot(mealId, slot.date, SlotKind.LEFTOVERS, slot.mealType)

    private fun rows(): Map<String, Int> = listOf("meal", "meal_dish", "plan_slot").associateWith { f.inventory.count(it) }

    // ---- Add ----

    @Test
    fun `adding a meal writes a planned meal, its dishes and a cook slot`() = runTest(dispatcher) {
        val added = add(sides = listOf(f.garlicBread), portions = 3)

        assertEquals(3, added.portions)
        val meal = dao.getMeal(added.mealId)!!
        assertEquals(MealStatus.PLANNED, meal.status)
        assertEquals(3, meal.portions)
        assertNull(meal.leftoverPortions)
        assertNull(meal.cookedAt)
        assertEquals(f.clock.now, meal.createdAt)
        val dishes = f.db.cookDao().getDishes(added.mealId)
        assertEquals(listOf(f.garlicChicken to DishRole.MAIN, f.garlicBread to DishRole.SIDE), dishes.map { it.recipeId to it.role })
        assertEquals(listOf("Garlic chicken", "Garlic bread"), dishes.map { it.recipeName })
        assertEquals(
            PlanSlot(tomorrow, MealType.DINNER, SlotKind.COOK, mealId = added.mealId, portions = null),
            dao.getSlot(tomorrow, MealType.DINNER)!!.let { PlanSlot(it.date, it.mealType, it.kind, it.mealId, it.portions, it.consumedAt) },
        )
    }

    @Test
    fun `portions default to the main's servings when that is larger than the slot's`() = runTest(dispatcher) {
        val feast = f.recipe("Feast", RecipeType.MAIN, servings = 6)

        assertEquals(6, add(main = feast, sides = listOf(f.garlicBread)).portions)
        assertEquals(6, repository.defaultPortions(MealType.DINNER, feast))
    }

    @Test
    fun `portions default to the slot's portions when those are larger than the servings`() = runTest(dispatcher) {
        f.setSettings { it.copy(dinnerPortions = 5, lunchPortions = 3) }

        assertEquals(5, add().portions)
        assertEquals(3, add(SlotRef(tomorrow, MealType.LUNCH)).portions)
        assertEquals(3, repository.defaultPortions(MealType.LUNCH, f.garlicChicken))
        assertNull(repository.defaultPortions(MealType.LUNCH, 9_999))
    }

    @Test
    fun `sides are added once and never repeat the main`() = runTest(dispatcher) {
        val added = add(sides = listOf(f.garlicBread, f.garlicChicken, f.garlicBread))

        assertEquals(listOf(DishRole.MAIN, DishRole.SIDE), f.db.cookDao().getDishes(added.mealId).map { it.role })
    }

    @Test
    fun `a taken slot, a skip included, is refused with its occupant and nothing is saved`() = runTest(dispatcher) {
        val first = add()
        val skipped = SlotRef(tomorrow, MealType.LUNCH)
        repository.skip(skipped)
        val leftoverSlot = SlotRef(f.today.plusDays(2), MealType.LUNCH)
        leftovers(first.mealId, leftoverSlot)
        val before = rows()

        val onCook = repository.addMeal(dinner, f.chickenStew)
        val onSkip = repository.addMeal(skipped, f.chickenStew)
        val onLeftovers = repository.addMeal(leftoverSlot, f.chickenStew)

        assertEquals(AddMealResult.SlotTaken(PlanSlot(tomorrow, MealType.DINNER, SlotKind.COOK, first.mealId)), onCook)
        assertEquals(AddMealResult.SlotTaken(PlanSlot(tomorrow, MealType.LUNCH, SlotKind.SKIP)), onSkip)
        assertEquals(
            AddMealResult.SlotTaken(PlanSlot(leftoverSlot.date, MealType.LUNCH, SlotKind.LEFTOVERS, first.mealId)),
            onLeftovers,
        )
        assertEquals(before, rows())
    }

    @Test
    fun `a deleted main or side is refused and nothing is saved`() = runTest(dispatcher) {
        val before = rows()

        assertEquals(AddMealResult.RecipeNotFound, repository.addMeal(dinner, 9_999))
        assertEquals(AddMealResult.RecipeNotFound, repository.addMeal(dinner, f.garlicChicken, listOf(9_999)))
        assertEquals(before, rows())
    }

    @Test
    fun `bad input is rejected`() = runTest(dispatcher) {
        assertThrows { repository.addMeal(dinner, f.garlicChicken, portions = 0) }
        assertThrows { repository.addMeal(dinner, f.cajunRub) }
        assertThrows { repository.addMeal(dinner, f.garlicChicken, listOf(f.cajunRub)) }
        // Snacks and desserts are never planned (#368).
        val snack = f.recipe("Protein balls", RecipeType.SNACK)
        val dessert = f.recipe("Brownies", RecipeType.DESSERT)
        assertThrows { repository.addMeal(dinner, snack) }
        assertThrows { repository.addMeal(dinner, f.garlicChicken, listOf(dessert)) }
        assertEquals(0, f.inventory.count("meal"))
    }

    // ---- Skip ----

    @Test
    fun `skip marks an empty slot and leaves an existing skip as it is`() = runTest(dispatcher) {
        assertEquals(SkipResult.Skipped, repository.skip(dinner))
        assertEquals(SkipResult.Skipped, repository.skip(dinner))

        val slot = dao.getSlot(tomorrow, MealType.DINNER)!!
        assertEquals(SlotKind.SKIP, slot.kind)
        assertNull(slot.mealId)
        assertNull(slot.portions)
        assertEquals(1, f.inventory.count("plan_slot"))
    }

    @Test
    fun `skip refuses a slot holding a meal or leftovers`() = runTest(dispatcher) {
        val meal = add()
        val leftoverSlot = SlotRef(f.today.plusDays(2), MealType.LUNCH)
        leftovers(meal.mealId, leftoverSlot)

        assertEquals(SkipResult.SlotTaken(PlanSlot(tomorrow, MealType.DINNER, SlotKind.COOK, meal.mealId)), repository.skip(dinner))
        assertEquals(
            SkipResult.SlotTaken(PlanSlot(leftoverSlot.date, MealType.LUNCH, SlotKind.LEFTOVERS, meal.mealId)),
            repository.skip(leftoverSlot),
        )
    }

    @Test
    fun `clearing a skip empties the slot and touches nothing else`() = runTest(dispatcher) {
        repository.skip(dinner)
        val meal = add(SlotRef(tomorrow, MealType.LUNCH))

        assertTrue(repository.clearSkip(dinner))
        assertNull(dao.getSlot(tomorrow, MealType.DINNER))
        assertFalse(repository.clearSkip(dinner))
        assertFalse(repository.clearSkip(SlotRef(tomorrow, MealType.LUNCH)))
        assertEquals(meal.mealId, dao.getSlot(tomorrow, MealType.LUNCH)!!.mealId)
    }

    // ---- Portions ----

    @Test
    fun `portions of a planned meal can be changed`() = runTest(dispatcher) {
        val meal = add()

        assertEquals(PlanChangeResult.Changed(), repository.setPortions(meal.mealId, 5))
        assertEquals(5, dao.getMeal(meal.mealId)!!.portions)
        assertNull(dao.getSlot(tomorrow, MealType.DINNER)!!.portions)
    }

    @Test
    fun `portions of a missing or cooked meal aren't changed`() = runTest(dispatcher) {
        val cooked = f.meal(f.garlicChicken, MealStatus.COOKED, f.today)

        assertEquals(PlanChangeResult.NotFound, repository.setPortions(9_999, 3))
        assertEquals(PlanChangeResult.NotPlanned, repository.setPortions(cooked, 3))
        assertEquals(4, dao.getMeal(cooked)!!.portions)
        assertThrows { repository.setPortions(add().mealId, 0) }
    }

    // ---- Remove ----

    @Test
    fun `removing a planned meal deletes it with its dishes and slots and reports emptied leftover slots`() = runTest(dispatcher) {
        val meal = add(sides = listOf(f.garlicBread), portions = 6)
        val other = add(SlotRef(tomorrow, MealType.LUNCH), main = f.chickenStew)
        val later = SlotRef(f.today.plusDays(3), MealType.LUNCH)
        val dayAfterDinner = SlotRef(f.today.plusDays(2), MealType.DINNER)
        val dayAfterLunch = SlotRef(f.today.plusDays(2), MealType.LUNCH)
        leftovers(meal.mealId, later)
        leftovers(meal.mealId, dayAfterDinner)
        leftovers(meal.mealId, dayAfterLunch)
        val othersLeftovers = SlotRef(f.today.plusDays(4), MealType.DINNER)
        leftovers(other.mealId, othersLeftovers)
        repository.skip(SlotRef(f.today.plusDays(5), MealType.DINNER))

        val result = repository.removeMeal(meal.mealId)

        assertEquals(RemoveMealResult.Removed(listOf(dayAfterLunch, dayAfterDinner, later)), result)
        assertNull(dao.getMeal(meal.mealId))
        assertTrue(f.db.cookDao().getDishes(meal.mealId).isEmpty())
        assertEquals(0, f.inventory.count("plan_slot WHERE meal_id = ${meal.mealId}"))
        // The other meal, its slots and the skip stay.
        assertEquals(other.mealId, dao.getSlot(tomorrow, MealType.LUNCH)!!.mealId)
        assertEquals(other.mealId, dao.getSlot(othersLeftovers.date, othersLeftovers.mealType)!!.mealId)
        assertEquals(3, f.inventory.count("plan_slot"))
    }

    @Test
    fun `removing a meal with no leftover slots reports none`() = runTest(dispatcher) {
        assertEquals(RemoveMealResult.Removed(emptyList()), repository.removeMeal(add().mealId))
        assertEquals(mapOf("meal" to 0, "meal_dish" to 0, "plan_slot" to 0), rows())
    }

    @Test
    fun `a missing or cooked meal isn't removed`() = runTest(dispatcher) {
        val cooked = f.meal(f.garlicChicken, MealStatus.COOKED, f.today)
        val before = rows()

        assertEquals(RemoveMealResult.NotFound, repository.removeMeal(9_999))
        assertEquals(RemoveMealResult.NotPlanned, repository.removeMeal(cooked))
        assertEquals(before, rows())
    }

    // ---- Skip a meal ----

    @Test
    fun `skipping a planned meal removes it and marks its cook slot skip`() = runTest(dispatcher) {
        val meal = add(sides = listOf(f.garlicBread), portions = 6)
        val laterLunch = SlotRef(f.today.plusDays(3), MealType.LUNCH)
        val dayAfter = SlotRef(f.today.plusDays(2), MealType.DINNER)
        leftovers(meal.mealId, laterLunch)
        leftovers(meal.mealId, dayAfter)

        val result = repository.skipMeal(meal.mealId)

        assertEquals(RemoveMealResult.Removed(listOf(dayAfter, laterLunch)), result)
        assertNull(dao.getMeal(meal.mealId))
        assertTrue(f.db.cookDao().getDishes(meal.mealId).isEmpty())
        val slot = dao.getSlot(dinner.date, dinner.mealType)!!
        assertEquals(SlotKind.SKIP, slot.kind)
        assertNull(slot.mealId)
        assertEquals(mapOf("meal" to 0, "meal_dish" to 0, "plan_slot" to 1), rows())
    }

    @Test
    fun `a missing or cooked meal isn't skipped`() = runTest(dispatcher) {
        val cooked = f.meal(f.garlicChicken, MealStatus.COOKED, f.today)
        val before = rows()

        assertEquals(RemoveMealResult.NotFound, repository.skipMeal(9_999))
        assertEquals(RemoveMealResult.NotPlanned, repository.skipMeal(cooked))
        assertEquals(before, rows())
    }

    // ---- Swap a dish ----

    @Test
    fun `swapping a dish keeps its role and portions and copies the new recipe's name`() = runTest(dispatcher) {
        val side = f.recipe("Rice", RecipeType.SIDE)
        val meal = add(sides = listOf(f.garlicBread), portions = 5)
        val dishes = f.db.cookDao().getDishes(meal.mealId)
        val main = dishes.first { it.role == DishRole.MAIN }
        val bread = dishes.first { it.role == DishRole.SIDE }

        assertEquals(SwapDishResult.Swapped(), repository.swapDish(meal.mealId, main.id, f.chickenStew))
        assertEquals(SwapDishResult.Swapped(), repository.swapDish(meal.mealId, bread.id, side))

        val after = f.db.cookDao().getDishes(meal.mealId).sortedBy { it.id }
        assertEquals(
            listOf(Triple(f.chickenStew, "Chicken stew", DishRole.MAIN), Triple(side, "Rice", DishRole.SIDE)),
            after.map { Triple(it.recipeId, it.recipeName, it.role) },
        )
        assertEquals(listOf(main.id, bread.id), after.map { it.id })
        assertEquals(5, dao.getMeal(meal.mealId)!!.portions)
        assertEquals(SlotKind.COOK, dao.getSlot(dinner.date, dinner.mealType)!!.kind)
    }

    @Test
    fun `a swap of a missing meal, dish or recipe, or of a cooked meal, changes nothing`() = runTest(dispatcher) {
        val meal = add()
        val main = f.db.cookDao().getDishes(meal.mealId).single()
        val cooked = f.meal(f.garlicChicken, MealStatus.COOKED, f.today)
        val cookedDish = f.db.cookDao().getDishes(cooked).first()

        assertEquals(SwapDishResult.NotFound, repository.swapDish(9_999, main.id, f.chickenStew))
        assertEquals(SwapDishResult.NotFound, repository.swapDish(meal.mealId, 9_999, f.chickenStew))
        assertEquals(SwapDishResult.RecipeNotFound, repository.swapDish(meal.mealId, main.id, 9_999))
        assertEquals(SwapDishResult.NotPlanned, repository.swapDish(cooked, cookedDish.id, f.chickenStew))
        assertEquals(SwapDishResult.Swapped(), repository.swapDish(meal.mealId, main.id, f.garlicChicken))
        assertEquals(f.garlicChicken, f.db.cookDao().getDishes(meal.mealId).single().recipeId)
    }

    @Test
    fun `a swap to a recipe of the wrong type or already in the meal is rejected`() = runTest(dispatcher) {
        val meal = add(sides = listOf(f.garlicBread))
        val dishes = f.db.cookDao().getDishes(meal.mealId)
        val main = dishes.first { it.role == DishRole.MAIN }
        val side = dishes.first { it.role == DishRole.SIDE }

        assertThrows { repository.swapDish(meal.mealId, main.id, f.garlicBread) }
        assertThrows { repository.swapDish(meal.mealId, side.id, f.chickenStew) }
        assertThrows { repository.swapDish(meal.mealId, main.id, f.cajunRub) }
    }

    // ---- Observe ----

    @Test
    fun `slots in range come with their meals, lunch before dinner`() = runTest(dispatcher) {
        val dinnerMeal = add(sides = listOf(f.garlicBread))
        val lunchMeal = add(SlotRef(tomorrow, MealType.LUNCH), main = f.chickenStew)
        val leftoverSlot = SlotRef(f.today.plusDays(2), MealType.LUNCH)
        leftovers(dinnerMeal.mealId, leftoverSlot)
        repository.skip(SlotRef(f.today, MealType.DINNER))
        add(SlotRef(f.today.plusDays(7), MealType.DINNER)) // out of range
        add(SlotRef(f.today.minusDays(1), MealType.DINNER)) // out of range

        val entries = repository.observeSlots(f.today, f.today.plusDays(6)).first()

        assertEquals(
            listOf(
                SlotRef(f.today, MealType.DINNER),
                SlotRef(tomorrow, MealType.LUNCH),
                SlotRef(tomorrow, MealType.DINNER),
                leftoverSlot,
            ),
            entries.map { SlotRef(it.slot.date, it.slot.mealType) },
        )
        val (skip, lunch, cook, eat) = entries
        assertNull(skip.meal)
        assertTrue(skip.dishes.isEmpty())
        assertEquals(lunchMeal.mealId, lunch.meal!!.id)
        assertEquals(listOf("Chicken stew"), lunch.dishes.map { it.recipeName })
        assertEquals(dinnerMeal.mealId, cook.meal!!.id)
        assertEquals(listOf("Garlic chicken", "Garlic bread"), cook.dishes.map { it.recipeName })
        assertEquals(SlotKind.LEFTOVERS, eat.slot.kind)
        assertEquals(dinnerMeal.mealId, eat.meal!!.id)
        assertEquals(cook.dishes, eat.dishes)
    }

    @Test
    fun `observed slots follow plan changes`() = runTest(dispatcher) {
        val flow = repository.observeSlots(f.today, f.today.plusDays(6))
        assertTrue(flow.first().isEmpty())

        val meal = add()
        flow.first { it.size == 1 && it.single().meal?.portions == 2 }
        repository.setPortions(meal.mealId, 4)
        flow.first { it.singleOrNull()?.meal?.portions == 4 }
        repository.removeMeal(meal.mealId)
        flow.first { it.isEmpty() }
    }

    // ---- Kitchen state (AC7) ----

    @Test
    fun `adding a meal reserves its stock and removing it releases it`() = runTest(dispatcher) {
        f.awaitState { it.bucketOf(f.garlicChicken) == Bucket.READY }

        // The stew for 4 needs all 600 g of chicken.
        val stew = add(main = f.chickenStew, portions = 4)
        val reserved = f.awaitState { it.bucketOf(f.garlicChicken) == Bucket.ALMOST }
        assertEquals(0.0, reserved.simulation.availableNow(f.inventory.chicken).amount, 1e-9)

        repository.removeMeal(stew.mealId)
        val released = f.awaitState { it.bucketOf(f.garlicChicken) == Bucket.READY }
        assertEquals(600.0, released.simulation.availableNow(f.inventory.chicken).amount, 1e-9)
    }

    @Test
    fun `a meal planned beyond next week is still in the kitchen state that reserves stock`() = runTest(dispatcher) {
        // Four weeks out: past the Plan tab's two weeks (#372 AC4), listed under Later. The
        // simulation plans it like any other meal (the fixture's chicken is gone by then).
        val far = SlotRef(dinner.date.plusWeeks(4), dinner.mealType)
        val stew = add(slot = far, main = f.chickenStew, portions = 4)

        val state = f.awaitState { state -> state.snapshot.planSlots.any { it.mealId == stew.mealId } }
        assertEquals(far.date, state.snapshot.planSlots.single { it.mealId == stew.mealId }.date)
        assertTrue(state.snapshot.meals.any { it.id == stew.mealId && it.status == MealStatus.PLANNED })
    }

    private fun KitchenState.bucketOf(recipeId: Long) = matches.getValue(recipeId).bucket

    private suspend fun assertThrows(block: suspend () -> Unit) {
        val thrown = runCatching { block() }.exceptionOrNull()
        assertTrue("expected IllegalArgumentException, got $thrown", thrown is IllegalArgumentException)
    }
}
