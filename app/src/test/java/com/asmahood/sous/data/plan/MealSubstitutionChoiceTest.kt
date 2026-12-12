package com.asmahood.sous.data.plan

import com.asmahood.sous.data.db.entity.MealSubstitutionEntity
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.kitchen.KitchenFixture.Line
import com.asmahood.sous.data.substitution.DeleteSubstitutionResult
import com.asmahood.sous.data.substitution.OfflineSubstitutionRepository
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.substitution.SubstituteChoice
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
 * A planned meal's substitution choice per recipe line (#30 AC3): saved by
 * [PlanRepository.setSubstitution], kept by the database's foreign keys, and cleared for planned
 * meals when their substitution is deleted.
 */
@RunWith(SousTestRunner::class)
class MealSubstitutionChoiceTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(Instant.parse("2026-12-02T12:00:00Z"), dispatcher)
    private val repository by lazy { OfflinePlanRepository(f.db, f.clock, f.settings, f.repository) }
    private val substitutions by lazy { OfflineSubstitutionRepository(f.db) }
    private val dao get() = f.db.mealSubstitutionDao()

    /** Chicken stew's lines: chicken, canned tomatoes, salsa. */
    private var chickenLine = 0L
    private var salsaLine = 0L

    /** Salsa by chicken. */
    private var bySalsa = 0L

    /** Two-way: garlic by chicken, so also chicken by garlic. */
    private var garlicChicken = 0L

    /** Salsa by chicken and garlic, hidden. */
    private var hidden = 0L

    /** Canned tomatoes by chicken: replaces neither salsa nor chicken. */
    private var byTomatoes = 0L

    private var meal = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        val lines = f.db.recipeDao().getIngredients(f.chickenStew)
        chickenLine = lines[0].id
        salsaLine = lines[2].id
        val i = f.inventory
        bySalsa = f.substitution(i.salsa, 100.0, "ml", Line(i.chicken, 50.0, "g"))
        garlicChicken = f.substitution(i.garlic, 1.0, "clove", Line(i.chicken, 10.0, "g"), twoWay = true)
        hidden = f.substitution(i.salsa, 100.0, "ml", Line(i.chicken, 50.0, "g"), Line(i.garlic, 1.0, "clove"), hidden = true)
        byTomatoes = f.substitution(i.cannedTomatoes, 1.0, "each", Line(i.chicken, 10.0, "g"))
        meal = f.meals.plannedMeal(f.chickenStew, "Chicken stew", f.today.plusDays(1))
    }

    @After
    fun tearDown() = f.close()

    private suspend fun rows() = dao.getForMeal(meal)

    private fun row(lineId: Long, substitutionId: Long?, mealId: Long = meal) = MealSubstitutionEntity(mealId, lineId, substitutionId)

    // ---- setSubstitution ----

    @Test
    fun `a pick is saved, replaced, set to the original and dropped back to auto`() = runTest(dispatcher) {
        assertEquals(SetSubstitutionResult.Set, repository.setSubstitution(meal, salsaLine, SubstituteChoice.Pick(bySalsa)))
        assertEquals(listOf(row(salsaLine, bySalsa)), rows())

        assertEquals(SetSubstitutionResult.Set, repository.setSubstitution(meal, salsaLine, SubstituteChoice.Original))
        assertEquals(listOf(row(salsaLine, null)), rows())

        assertEquals(SetSubstitutionResult.Set, repository.setSubstitution(meal, salsaLine, SubstituteChoice.Auto))
        assertEquals(emptyList<MealSubstitutionEntity>(), rows())
        // Auto with nothing saved is fine too.
        assertEquals(SetSubstitutionResult.Set, repository.setSubstitution(meal, salsaLine, SubstituteChoice.Auto))
    }

    @Test
    fun `a two-way substitution can be picked the other way round`() = runTest(dispatcher) {
        assertEquals(SetSubstitutionResult.Set, repository.setSubstitution(meal, chickenLine, SubstituteChoice.Pick(garlicChicken)))
        assertEquals(listOf(row(chickenLine, garlicChicken)), rows())
    }

    @Test
    fun `a substitution that doesn't replace the line, is hidden or is gone is refused`() = runTest(dispatcher) {
        for (id in listOf(byTomatoes, hidden, 999L)) {
            assertEquals(SetSubstitutionResult.NotApplicable, repository.setSubstitution(meal, salsaLine, SubstituteChoice.Pick(id)))
        }
        // One-way: salsa by chicken doesn't replace chicken.
        assertEquals(SetSubstitutionResult.NotApplicable, repository.setSubstitution(meal, chickenLine, SubstituteChoice.Pick(bySalsa)))
        assertEquals(emptyList<MealSubstitutionEntity>(), rows())
    }

    @Test
    fun `a missing meal, a cooked meal or a line of another recipe is refused`() = runTest(dispatcher) {
        val pick = SubstituteChoice.Pick(bySalsa)
        assertEquals(SetSubstitutionResult.MealNotFound, repository.setSubstitution(999, salsaLine, pick))
        val cooked = f.meal(f.chickenStew, MealStatus.COOKED, f.today.minusDays(1))
        assertEquals(SetSubstitutionResult.NotPlanned, repository.setSubstitution(cooked, salsaLine, pick))
        val otherLine = f.db.recipeDao().getIngredients(f.garlicChicken).first().id
        assertEquals(SetSubstitutionResult.LineNotInMeal, repository.setSubstitution(meal, otherLine, SubstituteChoice.Original))
        assertEquals(SetSubstitutionResult.LineNotInMeal, repository.setSubstitution(meal, 999, SubstituteChoice.Original))
        assertEquals(0, f.inventory.count("meal_substitution"))
    }

    // ---- Foreign keys and deletes ----

    @Test
    fun `removing the meal removes its choices`() = runTest(dispatcher) {
        repository.setSubstitution(meal, salsaLine, SubstituteChoice.Pick(bySalsa))
        assertTrue(repository.removeMeal(meal) is RemoveMealResult.Removed)
        assertEquals(0, f.inventory.count("meal_substitution"))
    }

    @Test
    fun `deleting a substitution sends planned picks back to auto and leaves cooked records without it`() = runTest(dispatcher) {
        repository.setSubstitution(meal, salsaLine, SubstituteChoice.Pick(bySalsa))
        repository.setSubstitution(meal, chickenLine, SubstituteChoice.Original)
        val cooked = f.meal(f.chickenStew, MealStatus.COOKED, f.today.minusDays(1))
        dao.insertAll(listOf(row(salsaLine, bySalsa, mealId = cooked)))

        assertTrue(substitutions.delete(bySalsa) is DeleteSubstitutionResult.Deleted)

        assertEquals(listOf(row(chickenLine, null)), rows())
        assertEquals(listOf(row(salsaLine, null, mealId = cooked)), dao.getForMeal(cooked))
    }
}
