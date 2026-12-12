package com.asmahood.sous.data.cook

import com.asmahood.sous.data.db.entity.MealSubstitutionEntity
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.data.kitchen.KitchenEngine
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.kitchen.KitchenFixture.Line
import com.asmahood.sous.engine.cook.CookDeductionPlanner
import com.asmahood.sous.engine.cook.CookDish
import com.asmahood.sous.engine.cook.CookEdits
import com.asmahood.sous.engine.cook.DeductionPlan
import com.asmahood.sous.testing.SousTestRunner
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The substitutions a cook records (#30 AC3, #46 AC1): written by markCooked, put back by undo, gone with a delete. */
@RunWith(SousTestRunner::class)
class CookSubstitutionsTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(Instant.parse("2026-12-02T12:00:00Z"), dispatcher)
    private val repository by lazy { OfflineCookRepository(f.db, f.clock, f.settings, f.inventory.repository) }
    private val dao get() = f.db.mealSubstitutionDao()

    /** Chicken stew's lines: chicken 300 g, 2 canned tomatoes (none in stock), salsa 100 ml (none in stock). */
    private var tomatoLine = 0L
    private var salsaLine = 0L

    /** 100 ml salsa = 50 g chicken + 1 clove garlic: both in stock. */
    private var bySalsa = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        val lines = f.db.recipeDao().getIngredients(f.chickenStew)
        tomatoLine = lines[1].id
        salsaLine = lines[2].id
        val i = f.inventory
        bySalsa = f.substitution(i.salsa, 100.0, "ml", Line(i.chicken, 50.0, "g"), Line(i.garlic, 1.0, "clove"))
    }

    @After
    fun tearDown() = f.close()

    private suspend fun plan(vararg dishes: CookDish, mealId: Long? = null, edits: CookEdits = CookEdits.NONE): DeductionPlan {
        val snapshot = KitchenEngine.snapshot(f.db.kitchenStateDao().load(f.today), f.settings.settings.value, f.clock.now, ZoneOffset.UTC)
        return CookDeductionPlanner.plan(snapshot, dishes.toList(), mealId, edits = edits)
    }

    private suspend fun cook(plan: DeductionPlan): MarkCookedResult.Cooked =
        repository.markCooked(MarkCooked(plan, portions = 2)) as MarkCookedResult.Cooked

    private fun row(mealId: Long, lineId: Long, substitutionId: Long?) = MealSubstitutionEntity(mealId, lineId, substitutionId)

    @Test
    fun `an unplanned cook records the substitute each line used, once per multi-part substitute`() = runTest(dispatcher) {
        val plan = plan(CookDish(f.chickenStew, 2))
        assertEquals(mapOf(salsaLine to bySalsa), plan.substitutions)
        // Both parts deduct under the one line.
        assertEquals(2, plan.lines.count { it.recipeLineId == salsaLine })

        val cooked = cook(plan)

        assertEquals(listOf(row(cooked.mealId, salsaLine, bySalsa)), dao.getForMeal(cooked.mealId))
    }

    @Test
    fun `a cook with nothing substituted records nothing`() = runTest(dispatcher) {
        val cooked = cook(plan(CookDish(f.chickenStew, 2), edits = CookEdits(substitutions = mapOf(salsaLine to null))))
        assertEquals(emptyList<MealSubstitutionEntity>(), dao.getForMeal(cooked.mealId))
    }

    @Test
    fun `a planned cook replaces the saved choices with what it used, and undo puts them back`() = runTest(dispatcher) {
        val mealId = f.meals.plannedMeal(f.chickenStew, "Chicken stew", f.today)
        val saved = listOf(row(mealId, tomatoLine, null), row(mealId, salsaLine, bySalsa))
        dao.insertAll(saved)

        val cooked = cook(plan(CookDish(f.chickenStew, 2), mealId = mealId))

        assertEquals(listOf(row(mealId, salsaLine, bySalsa)), dao.getForMeal(mealId))
        assertEquals(UndoResult.Undone, repository.undoCook(cooked))
        assertEquals(saved, dao.getForMeal(mealId))
    }

    @Test
    fun `undo leaves out a saved choice whose substitution was deleted since`() = runTest(dispatcher) {
        val i = f.inventory
        val other = f.substitution(i.cannedTomatoes, 1.0, "each", Line(i.chicken, 10.0, "g"))
        val mealId = f.meals.plannedMeal(f.chickenStew, "Chicken stew", f.today)
        dao.insertAll(listOf(row(mealId, tomatoLine, other), row(mealId, salsaLine, null)))
        val cooked = cook(plan(CookDish(f.chickenStew, 2), mealId = mealId))
        f.db.substitutionDao().delete(other)

        assertEquals(UndoResult.Undone, repository.undoCook(cooked))

        assertEquals(listOf(row(mealId, salsaLine, null)), dao.getForMeal(mealId))
    }

    @Test
    fun `undoing an unplanned cook removes its substitutions`() = runTest(dispatcher) {
        val cooked = cook(plan(CookDish(f.chickenStew, 2)))
        assertEquals(UndoResult.Undone, repository.undoCook(cooked))
        assertEquals(0, f.inventory.count("meal_substitution"))
    }

    @Test
    fun `deleting a cook removes its substitutions`() = runTest(dispatcher) {
        val cooked = cook(plan(CookDish(f.chickenStew, 2)))
        assertEquals(DeleteCookResult.Deleted(), repository.deleteCook(cooked.mealId, restoreInventory = false))
        assertEquals(0, f.inventory.count("meal_substitution"))
    }

    @Test
    fun `a substitution deleted since the plan makes the cook stale and saves nothing`() = runTest(dispatcher) {
        val plan = plan(CookDish(f.chickenStew, 2))
        f.db.substitutionDao().delete(bySalsa)
        val meals = f.inventory.count("meal")

        assertEquals(MarkCookedResult.Stale, repository.markCooked(MarkCooked(plan, portions = 2)))

        assertEquals(meals, f.inventory.count("meal"))
        assertEquals(0, f.inventory.count("meal_substitution"))
        assertEquals(0, f.inventory.count("inventory_event"))
    }
}
