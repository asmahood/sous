package com.asmahood.sous.engine.cook

import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** [CookDeductionPlanner] with a side's glaze or dressing (#364 AC4). */
class CookSideSeasoningTest {

    private val today = FIXTURE_TODAY

    private lateinit var meal: Meal

    /** Steak with Roast carrots glazed with Honey glaze (40 g honey) and a dressed salad; [madeAhead] glaze and dressing batches. */
    private fun planned(madeAhead: Boolean = false): KitchenSnapshot = kitchen {
        val beef = ingredient("Beef")
        val carrots = ingredient("Carrots")
        val honey = ingredient("Honey")
        val leaves = ingredient("Leaves")
        val oil = ingredient("Olive oil")
        stock(beef, 500.0)
        stock(carrots, 500.0)
        stock(honey, 100.0)
        stock(leaves, 200.0)
        stock(oil, 200.0)
        val steak = recipe("Steak") { line(beef, 400.0, "g") }
        val side = recipe("Roast carrots", type = RecipeType.SIDE, seasoning = Seasoning.GLAZED) { line(carrots, 400.0, "g") }
        val salad = recipe("Green salad", type = RecipeType.SIDE, seasoning = Seasoning.DRESSED) { line(leaves, 100.0, "g") }
        val glaze = recipe("Honey glaze", type = RecipeType.GLAZE) { line(honey, 40.0, "g") }
        val dressing = recipe("Vinaigrette", type = RecipeType.DRESSING) { line(oil, 60.0, "g") }
        if (madeAhead) {
            prepared(glaze, location = Location.FRIDGE)
            prepared(dressing, location = Location.FRIDGE, level = Level.LOW)
        }
        meal = planned(steak, on = today, portions = 4, sides = listOf(side, salad), sideSeasonings = mapOf(side to glaze, salad to dressing))
    }

    @Test
    fun `cooking a meal deducts its sides' glaze and dressing`() {
        val k = planned()
        val plan = CookDeductionPlanner.planMeal(k, meal.id)
        plan.lines.map { it.ingredient.name to it.recipeAmount } shouldBe listOf(
            "Beef" to 400.0,
            "Carrots" to 400.0,
            "Leaves" to 100.0,
            "Honey" to 40.0,
            "Olive oil" to 60.0,
        )
        plan.madeAhead.shouldBeEmpty()
    }

    @Test
    fun `made-ahead glaze and dressing stand in for their lines and are set Out by default`() {
        val k = planned(madeAhead = true)
        val plan = CookDeductionPlanner.planMeal(k, meal.id)
        plan.lines.map { it.ingredient.name } shouldBe listOf("Beef", "Carrots", "Leaves")
        plan.madeAhead.map { it.recipe.name to it.defaultLevel } shouldBe listOf(
            "Honey glaze" to Level.OUT,
            "Vinaigrette" to Level.OUT,
        )
    }

    @Test
    fun `a glaze cooked on its own is a new batch, so its lines deduct`() {
        val k = planned(madeAhead = true)
        val glaze = k.recipes.single { it.name == "Honey glaze" }
        val plan = CookDeductionPlanner.plan(k, listOf(CookDish(glaze.id, 4)))
        plan.lines.map { it.ingredient.name } shouldBe listOf("Honey")
        plan.madeAhead.shouldBeEmpty()
    }
}
