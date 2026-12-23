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
 * Rubs and marinades on planned meals (#38 AC1, AC2; #15 AC5; #387 AC2, AC5): pre-selected when a
 * rubbed or marinated main is planned or swapped in (the one last used with it, else the one it
 * comes with), changed with setSeasoning; a marinade's lead time is the main's own.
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

    /**
     * Marks [recipeId] seasoned as [seasoning], coming with [comesWith] (the Cajun rub for a rubbed
     * main) and marinated [minHours], and waits until the kitchen state has seen it.
     */
    private suspend fun season(
        recipeId: Long,
        seasoning: Seasoning = Seasoning.RUBBED,
        comesWith: Long? = f.cajunRub.takeIf { seasoning == Seasoning.RUBBED },
        minHours: Double? = null,
    ) {
        edit(recipeId) { it.copy(seasoning = seasoning, defaultSeasoningId = comesWith, marinateMinHours = minHours) }
        f.awaitState { state ->
            state.snapshot.recipe(recipeId)?.let {
                it.seasoning == seasoning && it.defaultSeasoningId == comesWith && it.marinateMinHours == minHours
            } == true
        }
    }

    /** A marinade known to the kitchen state. */
    private suspend fun marinade(name: String): Long {
        val id = f.recipe(name, RecipeType.MARINADE)
        f.lines(id, KitchenFixture.Line(f.inventory.salt, null))
        f.awaitState { it.snapshot.recipe(id) != null }
        return id
    }

    private suspend fun add(main: Long = f.garlicChicken, slot: SlotRef = dinner): AddMealResult.Added =
        repository.addMeal(slot, main) as AddMealResult.Added

    private suspend fun seasonings(mealId: Long): List<Long?> =
        dao.getDishes(mealId).filter { it.role == DishRole.SEASONING }.map { it.recipeId }

    // ---- Pre-select ----

    @Test
    fun `planning a rubbed main pre-selects the rub it comes with`() = runTest(dispatcher) {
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
    fun `the pre-selected rub is the one used last with the main, never a different one`() = runTest(dispatcher) {
        season(f.garlicChicken)
        val cooked = f.meal(f.garlicChicken, MealStatus.COOKED, f.today.minusDays(3))
        f.meals.dish(cooked, lemonPepper, "Lemon pepper rub", DishRole.SEASONING)
        f.awaitState { state -> state.snapshot.pairingsOf(f.garlicChicken).any { it.seasoningId == lemonPepper } }

        val first = add()
        val second = add(slot = SlotRef(tomorrow, MealType.LUNCH))

        assertEquals(lemonPepper, first.seasoningId)
        assertEquals(listOf<Long?>(lemonPepper), seasonings(first.mealId))
        assertEquals(lemonPepper, second.seasoningId)
    }

    @Test
    fun `a seasoned main never used and coming with nothing is planned without a seasoning`() = runTest(dispatcher) {
        season(f.garlicChicken, comesWith = null)

        val added = add()

        assertNull(added.seasoningId)
        assertTrue(seasonings(added.mealId).isEmpty())
        assertEquals(SlotKind.COOK, dao.getSlot(dinner.date, dinner.mealType)?.kind)
    }

    @Test
    fun `a main that isn't rubbed or marinated gets no seasoning`() = runTest(dispatcher) {
        val added = add()

        assertNull(added.seasoningId)
        assertTrue(seasonings(added.mealId).isEmpty())
    }

    @Test
    fun `a marinated main whose own time starts too late is planned with a warning`() = runTest(dispatcher) {
        val overnight = marinade("Overnight marinade")
        season(f.garlicChicken, Seasoning.MARINATED, comesWith = overnight, minHours = 31.0) // tomorrow 18:00 - 31 h = today 11:00, passed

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
    fun `a marinade chosen too late for the main's time reports its start and minimum hours`() = runTest(dispatcher) {
        val quick = marinade("Express marinade")
        val overnight = marinade("Overnight marinade")
        season(f.garlicChicken, Seasoning.MARINATED, comesWith = quick, minHours = 2.0)
        val mealId = add().mealId
        assertEquals(quick, seasonings(mealId).single())
        assertNull((repository.setSeasoning(mealId, overnight) as SetSeasoningResult.Set).tooLate)

        // The same marinade, the main now marinating 31 hours: too late.
        season(f.garlicChicken, Seasoning.MARINATED, comesWith = quick, minHours = 31.0)
        val result = repository.setSeasoning(mealId, quick) as SetSeasoningResult.Set

        val tooLate = result.tooLate!!
        assertEquals(quick, tooLate.marinadeId)
        assertEquals(f.garlicChicken, tooLate.dishId)
        assertEquals(LocalDateTime.of(2026, 12, 2, 11, 0).atZone(ZoneOffset.UTC), tooLate.startAt)
        assertEquals(31.0, tooLate.marinateMinHours, 0.0)
        assertEquals(listOf<Long?>(quick), seasonings(mealId))
    }

    @Test
    fun `a marinated main without a time is never too late`() = runTest(dispatcher) {
        val overnight = marinade("Overnight marinade")
        season(f.garlicChicken, Seasoning.MARINATED, comesWith = overnight, minHours = null)

        val added = add()

        assertEquals(overnight, added.seasoningId)
        assertNull(added.tooLate)
        assertNull((repository.setSeasoning(added.mealId, overnight) as SetSeasoningResult.Set).tooLate)
    }

    @Test
    fun `setting a seasoning is refused for a missing or cooked meal, a missing recipe or the wrong kind`() = runTest(dispatcher) {
        season(f.garlicChicken)
        val mealId = add().mealId
        val plain = add(f.chickenStew, SlotRef(tomorrow, MealType.LUNCH)).mealId
        val cooked = f.meal(f.garlicChicken, MealStatus.COOKED, f.today.minusDays(1))
        val overnight = marinade("Overnight marinade")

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
    fun `swapping the main re-picks the seasoning for the new main, the one it comes with`() = runTest(dispatcher) {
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
