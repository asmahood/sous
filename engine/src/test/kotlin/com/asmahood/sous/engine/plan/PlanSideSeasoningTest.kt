package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.grocery.GroceryAutoItemBuilder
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

/** A planned side's dressing in the plan simulation and the grocery list (#364 AC4). */
class PlanSideSeasoningTest {

    private val today = FIXTURE_TODAY

    private lateinit var meal: Meal

    /** A planned salad dressed with a vinaigrette needing 60 g of oil, with [oil] g in stock. */
    private fun dressedSalad(oil: Double, madeAhead: Boolean = false): KitchenSnapshot = kitchen {
        val chicken = ingredient("Chicken")
        val leaves = ingredient("Leaves")
        val o = ingredient("Olive oil")
        stock(chicken, 500.0)
        stock(leaves, 200.0)
        if (oil > 0) stock(o, oil)
        val main = recipe("Roast chicken") { line(chicken, 400.0, "g") }
        val salad = recipe("Green salad", type = RecipeType.SIDE, seasoning = Seasoning.DRESSED) { line(leaves, 100.0, "g") }
        val dressing = recipe("Vinaigrette", type = RecipeType.DRESSING) { line(o, 60.0, "g") }
        if (madeAhead) prepared(dressing, location = Location.FRIDGE)
        meal = planned(main, on = today.plusDays(1), portions = 4, sides = listOf(salad), sideSeasonings = mapOf(salad to dressing))
    }

    @Test
    fun `the plan reserves a side's dressing and reports what it's short of`() {
        val k = dressedSalad(oil = 40.0)
        val simulation = PlanSimulator.simulate(k)
        val oil = k.ingredients.single { it.name == "Olive oil" }
        simulation.reservationsFor(meal.id).filter { it.ingredientId == oil.id }.sumOf { it.amount } shouldBe 40.0
        simulation.shortfallsOf(meal.id).single().let { it.ingredientId to it.missing } shouldBe (oil.id to 20.0)
    }

    @Test
    fun `the grocery list buys what a side's dressing is short of`() {
        val k = dressedSalad(oil = 0.0)
        GroceryAutoItemBuilder.build(k).items.map { it.ingredient.name } shouldBe listOf("Olive oil")
    }

    @Test
    fun `a made-ahead dressing takes no stock and adds nothing to buy`() {
        val k = dressedSalad(oil = 0.0, madeAhead = true)
        PlanSimulator.simulate(k).shortfallsOf(meal.id).shouldBeEmpty()
        GroceryAutoItemBuilder.build(k).items.shouldBeEmpty()
    }
}
