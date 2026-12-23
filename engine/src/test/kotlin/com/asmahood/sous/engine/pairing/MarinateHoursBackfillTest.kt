package com.asmahood.sous.engine.pairing

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.pairing.MarinateHoursBackfill.Hours
import com.asmahood.sous.engine.pairing.MarinateHoursBackfill.RecipeHours
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** [MarinateHoursBackfill] (#387 AC3). */
class MarinateHoursBackfillTest {

    private fun main(id: Long, protein: Protein? = Protein.CHICKEN, seasoning: Seasoning = Seasoning.MARINATED, min: Double? = null, max: Double? = null) =
        RecipeHours(id, RecipeType.MAIN, seasoning, protein, min, max)

    private fun marinade(id: Long, min: Double?, max: Double? = null) = RecipeHours(id, RecipeType.MARINADE, Seasoning.NONE, null, min, max)

    private fun dish(id: Long, mealId: Long, recipeId: Long?, role: DishRole, forDishId: Long? = null) =
        MealDish(id = id, mealId = mealId, recipeId = recipeId, recipeName = "", role = role, forDishId = forDishId)

    /** Meal [mealId]: dish [baseDishId] of recipe [baseId], with marinade [marinadeId] as dish [baseDishId] + 1. */
    private fun meal(mealId: Long, baseDishId: Long, baseId: Long, marinadeId: Long?, linked: Boolean = true) = listOf(
        dish(baseDishId, mealId, baseId, DishRole.MAIN),
        dish(baseDishId + 1, mealId, marinadeId, DishRole.SEASONING, forDishId = baseDishId.takeIf { linked }),
    )

    @Test
    fun `a marinated main takes the hours of the marinade it used last`() {
        val recipes = listOf(main(1), marinade(10, 1.0, 2.0), marinade(11, 4.0))
        val dishes = meal(1, 1, baseId = 1, marinadeId = 11) + meal(2, 5, baseId = 1, marinadeId = 10)
        MarinateHoursBackfill.compute(recipes, dishes, emptyMap()) shouldBe mapOf(1L to Hours(1.0, 2.0))
    }

    @Test
    fun `a legacy seasoning dish without a link goes with the meal's main`() {
        val recipes = listOf(main(1), marinade(10, 3.0))
        MarinateHoursBackfill.compute(recipes, meal(1, 1, 1, 10, linked = false), emptyMap()) shouldBe mapOf(1L to Hours(3.0, null))
    }

    @Test
    fun `a used marinade without hours is skipped for the latest one with hours`() {
        val recipes = listOf(main(1), marinade(10, 2.0), marinade(11, null))
        val dishes = meal(1, 1, 1, 10) + meal(2, 5, 1, 11)
        MarinateHoursBackfill.compute(recipes, dishes, emptyMap()) shouldBe mapOf(1L to Hours(2.0, null))
    }

    @Test
    fun `never used, it takes the only marinade that suits its protein`() {
        val recipes = listOf(main(1), marinade(10, 6.0), marinade(11, 2.0))
        val suits = mapOf(10L to setOf(Protein.CHICKEN), 11L to setOf(Protein.BEEF))
        MarinateHoursBackfill.compute(recipes, emptyList(), suits) shouldBe mapOf(1L to Hours(6.0, null))
    }

    @Test
    fun `a marinade with no suits suits everything, so two suiting give nothing`() {
        val recipes = listOf(main(1), marinade(10, 6.0), marinade(11, 2.0))
        MarinateHoursBackfill.compute(recipes, emptyList(), mapOf(10L to setOf(Protein.CHICKEN))).shouldBeEmpty()
    }

    @Test
    fun `the only suiting marinade without hours gives nothing`() {
        val recipes = listOf(main(1), marinade(10, null), marinade(11, 2.0))
        val suits = mapOf(10L to setOf(Protein.CHICKEN), 11L to setOf(Protein.BEEF))
        MarinateHoursBackfill.compute(recipes, emptyList(), suits).shouldBeEmpty()
    }

    @Test
    fun `a dish with its own time, or that isn't a marinated main, is left alone`() {
        val recipes = listOf(
            main(1, min = 8.0),
            main(2, seasoning = Seasoning.RUBBED),
            RecipeHours(3, RecipeType.SIDE, Seasoning.NONE, null, null, null),
            marinade(10, 2.0),
        )
        val dishes = meal(1, 1, 1, 10) + meal(2, 5, 2, 10) + meal(3, 9, 3, 10)
        MarinateHoursBackfill.compute(recipes, dishes, emptyMap()).shouldBeEmpty()
    }

    @Test
    fun `a main without a protein takes only a marinade that suits everything`() {
        val recipes = listOf(main(1, protein = null), marinade(10, 6.0), marinade(11, 2.0))
        MarinateHoursBackfill.compute(recipes, emptyList(), mapOf(10L to setOf(Protein.CHICKEN))) shouldBe mapOf(1L to Hours(2.0, null))
    }

    @Test
    fun `nothing used and nothing suiting leaves the time not set`() {
        MarinateHoursBackfill.compute(listOf(main(1)), emptyList(), emptyMap()).shouldBeEmpty()
    }
}
