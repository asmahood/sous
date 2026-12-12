package com.asmahood.sous.data.rating

import com.asmahood.sous.data.catalog.assertThrowsIllegalArgument
import com.asmahood.sous.data.cook.Leftovers
import com.asmahood.sous.data.cook.MarkCooked
import com.asmahood.sous.data.cook.MarkCookedResult
import com.asmahood.sous.data.cook.OfflineCookRepository
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.data.kitchen.KitchenEngine
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.engine.cook.CookDeductionPlanner
import com.asmahood.sous.engine.cook.CookDish
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.testing.SousTestRunner
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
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

/** Rating cooked meals over a real database (#170). */
@RunWith(SousTestRunner::class)
class RatingRepositoryTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(Instant.parse("2026-12-02T12:00:00Z"), dispatcher)
    private val repository by lazy { OfflineRatingRepository(f.db, f.clock) }
    private val cookDao get() = f.db.cookDao()

    @Before
    fun setUp() = runTest(dispatcher) { f.seed() }

    @After
    fun tearDown() = f.close()

    /** A cooked meal with [dishes] (recipe id, role), cooked at [cookedAt]; returns its id. */
    private suspend fun cooked(cookedAt: Instant, vararg dishes: Pair<Long?, DishRole>, status: MealStatus = MealStatus.COOKED): Long {
        val mealId = cookDao.insertMeal(
            MealEntity(
                status = status,
                portions = 2,
                leftoverPortions = null,
                cookedAt = cookedAt.takeIf { status == MealStatus.COOKED },
                ratingDismissed = false,
                createdAt = cookedAt,
            ),
        )
        cookDao.insertDishes(
            dishes.mapIndexed { i, (recipeId, role) ->
                MealDishEntity(mealId = mealId, recipeId = recipeId, recipeName = "dish $i", role = role, rating = null, ratedAt = null)
            },
        )
        return mealId
    }

    private suspend fun dishes(mealId: Long) = cookDao.getDishes(mealId)

    private suspend fun unrated() = repository.unratedMeals.first().map { it.mealId }

    private val earlier = Instant.parse("2026-12-01T18:00:00Z")

    @Test
    fun `rating the main sets it with rated-at now, leaves the side and closes the prompt`() = runTest(dispatcher) {
        val mealId = cooked(earlier, f.garlicChicken to DishRole.MAIN, f.garlicBread to DishRole.SIDE)
        val prompt = repository.unratedMeals.first().single()
        assertEquals(mealId, prompt.mealId)
        val main = prompt.main!!

        assertEquals(RateResult.Saved, repository.rate(mealId, mapOf(main.dishId to Rating.UP)))

        val (mainRow, sideRow) = dishes(mealId)
        assertEquals(Rating.UP, mainRow.rating)
        assertEquals(f.clock.now, mainRow.ratedAt)
        assertNull(sideRow.rating)
        assertNull(sideRow.ratedAt)
        assertTrue(cookDao.getMeal(mealId)!!.ratingDismissed)
        assertTrue(unrated().isEmpty())
    }

    @Test
    fun `the main and a side are rated together and a changed rating gets a new rated-at`() = runTest(dispatcher) {
        val mealId = cooked(earlier, f.garlicChicken to DishRole.MAIN, f.garlicBread to DishRole.SIDE)
        val (main, side) = dishes(mealId).map { it.id }
        repository.rate(mealId, mapOf(main to Rating.UP, side to Rating.MEH))
        val firstRatedAt = f.clock.now

        f.clock.now = f.clock.now.plus(Duration.ofDays(2))
        assertEquals(RateResult.Saved, repository.rate(mealId, mapOf(main to Rating.UP, side to Rating.DOWN)))

        val (mainRow, sideRow) = dishes(mealId)
        assertEquals(Rating.UP, mainRow.rating)
        assertEquals("the same rating again keeps its rated-at", firstRatedAt, mainRow.ratedAt)
        assertEquals(Rating.DOWN, sideRow.rating)
        assertEquals(f.clock.now, sideRow.ratedAt)
    }

    @Test
    fun `clearing a rating nulls it and doesn't reopen the prompt`() = runTest(dispatcher) {
        val mealId = cooked(earlier, f.garlicChicken to DishRole.MAIN)
        val main = dishes(mealId).single().id
        repository.rate(mealId, mapOf(main to Rating.DOWN))

        assertEquals(RateResult.Saved, repository.rate(mealId, mapOf(main to null)))

        val row = dishes(mealId).single()
        assertNull(row.rating)
        assertNull(row.ratedAt)
        assertTrue(unrated().isEmpty())
    }

    @Test
    fun `dismissing closes the prompt without rating, twice is harmless`() = runTest(dispatcher) {
        val mealId = cooked(earlier, f.garlicChicken to DishRole.MAIN)

        assertEquals(RateResult.Saved, repository.dismiss(mealId))
        assertEquals(RateResult.Saved, repository.dismiss(mealId))

        assertTrue(cookDao.getMeal(mealId)!!.ratingDismissed)
        assertNull(dishes(mealId).single().rating)
        assertTrue(unrated().isEmpty())
        // Still rateable later, from history.
        assertEquals(RateResult.Saved, repository.rate(mealId, mapOf(dishes(mealId).single().id to Rating.MEH)))
        assertEquals(Rating.MEH, dishes(mealId).single().rating)
    }

    @Test
    fun `unrated meals are the open prompts, newest cooked first, with their dishes`() = runTest(dispatcher) {
        val older = cooked(earlier, f.chickenStew to DishRole.MAIN)
        val newer = cooked(
            earlier.plus(Duration.ofHours(20)),
            f.garlicChicken to DishRole.MAIN,
            f.cajunRub to DishRole.SEASONING,
            f.garlicBread to DishRole.SIDE,
        )
        cooked(earlier, f.bigFeast to DishRole.MAIN, status = MealStatus.PLANNED)
        cooked(earlier.plus(Duration.ofHours(30)), f.cajunRub to DishRole.SEASONING) // made ahead: nothing to rate
        val dismissed = cooked(earlier.plus(Duration.ofHours(1)), f.garlicChicken to DishRole.MAIN)
        repository.dismiss(dismissed)

        val meals = repository.unratedMeals.first()

        assertEquals(listOf(newer, older), meals.map { it.mealId })
        val first = meals.first()
        assertEquals(earlier.plus(Duration.ofHours(20)), first.cookedAt)
        assertEquals(listOf(DishRole.MAIN, DishRole.SEASONING, DishRole.SIDE), first.dishes.map { it.role })
        assertEquals(f.garlicChicken, first.main?.recipeId)
        assertEquals(listOf(f.garlicBread), first.sides.map { it.recipeId })
        assertEquals(listOf("dish 0", "dish 1", "dish 2"), first.dishes.map { it.recipeName })
    }

    @Test
    fun `unrated meals emit again when a meal is cooked or rated`() = runTest(dispatcher) {
        assertTrue(unrated().isEmpty())
        val mealId = cooked(earlier, f.garlicChicken to DishRole.MAIN)
        repository.unratedMeals.first { it.map(UnratedMeal::mealId) == listOf(mealId) }

        repository.rate(mealId, mapOf(dishes(mealId).single().id to Rating.UP))

        repository.unratedMeals.first { it.isEmpty() }
    }

    @Test
    fun `a missing or planned meal is refused and nothing changes`() = runTest(dispatcher) {
        val planned = cooked(earlier, f.garlicChicken to DishRole.MAIN, status = MealStatus.PLANNED)
        val dish = dishes(planned).single().id

        assertEquals(RateResult.MealNotFound, repository.rate(9_999, emptyMap()))
        assertEquals(RateResult.MealNotFound, repository.dismiss(9_999))
        assertEquals(RateResult.NotCooked, repository.rate(planned, mapOf(dish to Rating.UP)))
        assertEquals(RateResult.NotCooked, repository.dismiss(planned))

        assertNull(dishes(planned).single().rating)
        assertFalse(cookDao.getMeal(planned)!!.ratingDismissed)
    }

    @Test
    fun `the seasoning dish is rated as the pairing with the main and alone`() = runTest(dispatcher) {
        val mealId = cooked(earlier, f.garlicChicken to DishRole.MAIN, f.cajunRub to DishRole.SEASONING)
        val prompt = repository.unratedMeals.first().single()
        assertEquals(f.cajunRub, prompt.seasoning?.recipeId)
        val (main, rub) = dishes(mealId).map { it.id }

        assertEquals(RateResult.Saved, repository.rate(mealId, mapOf(main to Rating.UP, rub to Rating.MEH)))
        val (mainRow, rubRow) = dishes(mealId)
        assertEquals(Rating.UP, mainRow.rating)
        assertEquals(Rating.MEH, rubRow.rating)
        assertEquals(f.clock.now, rubRow.ratedAt)
        assertTrue(cookDao.getMeal(mealId)!!.ratingDismissed)

        repository.rate(mealId, mapOf(rub to null))
        assertNull(dishes(mealId)[1].rating)
        assertNull(dishes(mealId)[1].ratedAt)
        assertEquals("the main keeps its rating", Rating.UP, dishes(mealId)[0].rating)
    }

    @Test
    fun `a meal without a seasoning has no pairing to rate`() = runTest(dispatcher) {
        cooked(earlier, f.garlicChicken to DishRole.MAIN, f.garlicBread to DishRole.SIDE)
        assertNull(repository.unratedMeals.first().single().seasoning)
    }

    @Test
    fun `another meal's dish can't be rated and nothing changes`() = runTest(dispatcher) {
        val mealId = cooked(earlier, f.garlicChicken to DishRole.MAIN, f.cajunRub to DishRole.SEASONING)
        val other = cooked(earlier, f.chickenStew to DishRole.MAIN)
        val main = dishes(mealId).first().id
        val otherDish = dishes(other).single().id

        assertThrowsIllegalArgument { repository.rate(mealId, mapOf(main to Rating.UP, otherDish to Rating.UP)) }

        assertTrue(dishes(mealId).all { it.rating == null })
        assertNull(dishes(other).single().rating)
        assertFalse(cookDao.getMeal(mealId)!!.ratingDismissed)
    }

    @Test
    fun `the most recent cook's rating is the recipe's and clearing it falls back to the older one`() = runTest(dispatcher) {
        val older = f.meal(f.garlicChicken, MealStatus.COOKED, f.today.minusDays(5))
        val newer = f.meal(f.garlicChicken, MealStatus.COOKED, f.today.minusDays(1))
        repository.rate(older, mapOf(dishes(older).single().id to Rating.DOWN))
        repository.rate(newer, mapOf(dishes(newer).single().id to Rating.UP))

        suspend fun latest() = KitchenEngine.snapshot(
            f.db.kitchenStateDao().load(f.today), f.settings.settings.value, f.clock.now, ZoneOffset.UTC,
        ).historyOf(f.garlicChicken).latestRating

        assertEquals(Rating.UP, latest())
        repository.rate(newer, mapOf(dishes(newer).single().id to null))
        assertEquals(Rating.DOWN, latest())
        assertEquals("every rating stays on its cook", Rating.DOWN, dishes(older).single().rating)
    }

    @Test
    fun `rating a real cook writes no inventory events and its undo is refused`() = runTest(dispatcher) {
        val cook = OfflineCookRepository(f.db, f.clock, f.settings, f.inventory.repository)
        val snapshot = KitchenEngine.snapshot(f.db.kitchenStateDao().load(f.today), f.settings.settings.value, f.clock.now, ZoneOffset.UTC)
        val plan = CookDeductionPlanner.plan(snapshot, listOf(CookDish(f.garlicChicken, 2), CookDish(f.garlicBread, 2)), null)
        val result = cook.markCooked(MarkCooked(plan, portions = 2, mealType = MealType.DINNER, leftovers = Leftovers.NONE))
            as MarkCookedResult.Cooked
        val prompt = repository.unratedMeals.first().single()
        assertEquals(result.mealId, prompt.mealId)
        assertEquals(listOf(f.garlicBread), prompt.sides.map { it.recipeId })
        val events = f.inventory.count("inventory_event")

        repository.rate(result.mealId, mapOf(prompt.main!!.dishId to Rating.UP))

        assertEquals(events, f.inventory.count("inventory_event"))
        assertEquals(UndoResult.Superseded, cook.undoCook(result))
        assertEquals(MealStatus.COOKED, cookDao.getMeal(result.mealId)?.status)
    }
}
