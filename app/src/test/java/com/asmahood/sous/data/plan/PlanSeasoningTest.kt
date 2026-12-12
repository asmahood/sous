package com.asmahood.sous.data.plan

import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.testing.SousTestRunner
import java.time.Instant
import java.time.LocalDateTime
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

/**
 * Rubs and marinades on planned meals (#38 AC1, AC2; #15 AC5): pre-selected when a rubbed or
 * marinated main is planned or swapped in, changed with setSeasoning.
 *
 * Now is Wednesday 12:00 UTC; dinner is at 18:00, so tomorrow's dinner is 30 hours away.
 */
@RunWith(SousTestRunner::class)
class PlanSeasoningTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(Instant.parse("2026-12-02T12:00:00Z"), dispatcher)
    private val repository by lazy { OfflinePlanRepository(f.db, f.clock, f.settings, f.repository) }
    private val dao get() = f.db.planDao()
    private val tomorrow get() = f.today.plusDays(1)
    private val dinner get() = SlotRef(tomorrow, MealType.DINNER)

    /** A second rub, needing oil and soy sauce (both missing): it ranks after the Cajun rub. */
    private var lemonPepper = 0L

    @Before
    fun setUp(): Unit = runTest(dispatcher) {
        f.seed()
        f.setSettings { it.copy(dinnerPortions = 2, lunchPortions = 1) }
        lemonPepper = f.recipe("Lemon pepper rub", RecipeType.SPICE_RUB)
        f.lines(lemonPepper, KitchenFixture.Line(f.inventory.oil, null), KitchenFixture.Line(f.inventory.soySauce, null))
    }

    @After
    fun tearDown() = f.close()

    private suspend fun edit(recipeId: Long, change: (RecipeEntity) -> RecipeEntity) {
        f.db.recipeDao().update(change(dao.getRecipes(listOf(recipeId)).single()))
    }

    /** Marks [recipeId] rubbed or marinated and waits until the kitchen state has seen it. */
    private suspend fun season(recipeId: Long, seasoning: Seasoning = Seasoning.RUBBED) {
        edit(recipeId) { it.copy(seasoning = seasoning) }
        f.awaitState { it.snapshot.recipe(recipeId)?.seasoning == seasoning }
    }

    /** A marinade with [minHours] minimum marinating time, known to the kitchen state. */
    private suspend fun marinade(name: String, minHours: Double): Long {
        val id = f.recipe(name, RecipeType.MARINADE)
        f.lines(id, KitchenFixture.Line(f.inventory.salt, null))
        edit(id) { it.copy(marinateMinHours = minHours) }
        f.awaitState { it.snapshot.recipe(id)?.marinateMinHours == minHours }
        return id
    }

    private suspend fun add(main: Long = f.garlicChicken, slot: SlotRef = dinner): AddMealResult.Added =
        repository.addMeal(slot, main) as AddMealResult.Added

    private suspend fun seasonings(mealId: Long): List<Long?> =
        dao.getDishes(mealId).filter { it.role == DishRole.SEASONING }.map { it.recipeId }

    // ---- Pre-select ----

    @Test
    fun `planning a rubbed main pre-selects the best rub`() = runTest(dispatcher) {
        season(f.garlicChicken)

        val added = add()

        assertEquals(f.cajunRub, added.seasoningId)
        assertNull(added.tooLate)
        val dishes = dao.getDishes(added.mealId).sortedBy { it.id }
        assertEquals(
            listOf(DishRole.MAIN to "Garlic chicken", DishRole.SEASONING to "Cajun rub"),
            dishes.map { it.role to it.recipeName },
        )
    }

    @Test
    fun `the pre-selected rub skips the one used the last time the main was cooked`() = runTest(dispatcher) {
        season(f.garlicChicken)
        val cooked = f.meal(f.garlicChicken, MealStatus.COOKED, f.today.minusDays(3))
        f.meals.dish(cooked, f.cajunRub, "Cajun rub", DishRole.SEASONING)
        f.awaitState { state -> state.snapshot.pairingsOf(f.garlicChicken).any { it.seasoningId == f.cajunRub } }

        val added = add()

        assertEquals(lemonPepper, added.seasoningId)
        assertEquals(listOf<Long?>(lemonPepper), seasonings(added.mealId))
    }

    @Test
    fun `a main that isn't rubbed or marinated gets no seasoning`() = runTest(dispatcher) {
        val added = add()

        assertNull(added.seasoningId)
        assertTrue(seasonings(added.mealId).isEmpty())
    }

    @Test
    fun `a marinated main whose marinade starts too late is planned with a warning`() = runTest(dispatcher) {
        season(f.garlicChicken, Seasoning.MARINATED)
        val overnight = marinade("Overnight marinade", 31.0) // tomorrow 18:00 - 31 h = today 11:00, passed

        val added = add()

        assertEquals(overnight, added.seasoningId)
        val tooLate = added.tooLate!!
        assertEquals(LocalDateTime.of(2026, 12, 2, 11, 0).atZone(ZoneOffset.UTC), tooLate.startAt)
        assertEquals(31.0, tooLate.marinateMinHours, 0.0)
    }

    // ---- setSeasoning ----

    @Test
    fun `setting a seasoning replaces the meal's, and None removes it`() = runTest(dispatcher) {
        season(f.garlicChicken)
        val mealId = add().mealId

        assertEquals(SetSeasoningResult.Set(), repository.setSeasoning(mealId, lemonPepper))
        assertEquals(listOf<Long?>(lemonPepper), seasonings(mealId))
        assertEquals("Lemon pepper rub", dao.getDishes(mealId).single { it.role == DishRole.SEASONING }.recipeName)

        assertEquals(SetSeasoningResult.Set(), repository.setSeasoning(mealId, lemonPepper))
        assertEquals(listOf<Long?>(lemonPepper), seasonings(mealId))

        assertEquals(SetSeasoningResult.Set(), repository.setSeasoning(mealId, null))
        assertTrue(seasonings(mealId).isEmpty())
        assertEquals(listOf(DishRole.MAIN), dao.getDishes(mealId).map { it.role })
    }

    @Test
    fun `a composed meal planned with None this time keeps its sides and has no seasoning dish`() = runTest(dispatcher) {
        season(f.garlicChicken)
        val added = repository.addMeal(dinner, f.garlicChicken, listOf(f.garlicBread), portions = 2) as AddMealResult.Added
        assertEquals(f.cajunRub, added.seasoningId)

        assertEquals(SetSeasoningResult.Set(), repository.setSeasoning(added.mealId, null))

        assertEquals(listOf(DishRole.MAIN, DishRole.SIDE), dao.getDishes(added.mealId).map { it.role })
        assertEquals(SlotKind.COOK, dao.getSlot(dinner.date, dinner.mealType)?.kind)
    }

    @Test
    fun `a marinade chosen too late reports its start and minimum hours`() = runTest(dispatcher) {
        season(f.garlicChicken, Seasoning.MARINATED)
        val quick = marinade("Express marinade", 2.0) // ranks before Overnight by name
        val overnight = marinade("Overnight marinade", 31.0)
        val mealId = add().mealId
        assertEquals(quick, seasonings(mealId).single())

        val result = repository.setSeasoning(mealId, overnight) as SetSeasoningResult.Set

        val tooLate = result.tooLate!!
        assertEquals(overnight, tooLate.marinadeId)
        assertEquals(LocalDateTime.of(2026, 12, 2, 11, 0).atZone(ZoneOffset.UTC), tooLate.startAt)
        assertEquals(31.0, tooLate.marinateMinHours, 0.0)
        assertEquals(listOf<Long?>(overnight), seasonings(mealId))
        assertNull((repository.setSeasoning(mealId, quick) as SetSeasoningResult.Set).tooLate)
    }

    @Test
    fun `setting a seasoning is refused for a missing or cooked meal, a missing recipe or the wrong kind`() = runTest(dispatcher) {
        season(f.garlicChicken)
        val mealId = add().mealId
        val plain = add(f.chickenStew, SlotRef(tomorrow, MealType.LUNCH)).mealId
        val cooked = f.meal(f.garlicChicken, MealStatus.COOKED, f.today.minusDays(1))
        val overnight = marinade("Overnight marinade", 8.0)

        assertEquals(SetSeasoningResult.MealNotFound, repository.setSeasoning(9_999, f.cajunRub))
        assertEquals(SetSeasoningResult.NotPlanned, repository.setSeasoning(cooked, f.cajunRub))
        assertEquals(SetSeasoningResult.RecipeNotFound, repository.setSeasoning(mealId, 9_999))
        assertEquals(SetSeasoningResult.NotApplicable, repository.setSeasoning(mealId, overnight))
        assertEquals(SetSeasoningResult.NotApplicable, repository.setSeasoning(mealId, f.garlicBread))
        assertEquals(SetSeasoningResult.NotApplicable, repository.setSeasoning(plain, f.cajunRub))
        assertEquals(listOf<Long?>(f.cajunRub), seasonings(mealId))
        assertTrue(seasonings(plain).isEmpty())
    }

    @Test
    fun `a seasoning that keeps leftovers fewer days clears the slots they no longer cover`() = runTest(dispatcher) {
        season(f.garlicChicken)
        val mealId = (repository.addMeal(dinner, f.garlicChicken, portions = 4) as AddMealResult.Added).mealId
        repository.setSeasoning(mealId, null)
        val later = SlotRef(tomorrow.plusDays(2), MealType.DINNER)
        f.meals.slot(mealId, later.date, SlotKind.LEFTOVERS, later.mealType)
        edit(lemonPepper) { it.copy(leftoversKeepDays = 1) }

        val result = repository.setSeasoning(mealId, lemonPepper)

        assertEquals(SetSeasoningResult.Set(clearedSlots = listOf(later)), result)
        assertNull(dao.getSlot(later.date, later.mealType))
    }

    // ---- Swapping the main ----

    @Test
    fun `swapping the main re-picks the seasoning for the new main`() = runTest(dispatcher) {
        season(f.garlicChicken)
        season(f.chickenStew)
        val mealId = add().mealId
        repository.setSeasoning(mealId, lemonPepper)
        val main = dao.getDishes(mealId).single { it.role == DishRole.MAIN }

        repository.swapDish(mealId, main.id, f.chickenStew)
        assertEquals(listOf<Long?>(f.cajunRub), seasonings(mealId))

        repository.swapDish(mealId, main.id, f.bigFeast)
        assertTrue(seasonings(mealId).isEmpty())
        assertEquals(listOf(f.bigFeast), dao.getDishes(mealId).map { it.recipeId })
    }

    @Test
    fun `swapping a side keeps the seasoning`() = runTest(dispatcher) {
        season(f.garlicChicken)
        val mealId = (repository.addMeal(dinner, f.garlicChicken, listOf(f.garlicBread)) as AddMealResult.Added).mealId
        val side = dao.getDishes(mealId).single { it.role == DishRole.SIDE }
        val otherSide = f.recipe("Green salad", RecipeType.SIDE)

        repository.swapDish(mealId, side.id, otherSide)

        assertEquals(listOf<Long?>(f.cajunRub), seasonings(mealId))
    }
}
