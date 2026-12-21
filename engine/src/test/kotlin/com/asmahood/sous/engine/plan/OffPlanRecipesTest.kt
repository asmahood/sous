package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.compose.MealComposer
import com.asmahood.sous.engine.compose.SideSuggester
import com.asmahood.sous.engine.cook.CookDeductionPlanner
import com.asmahood.sous.engine.cook.CookDish
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test

/**
 * Snacks and desserts (#368) are never planned, composed or suggested as sides, but are matched
 * against the kitchen and deducted like any recipe.
 */
class OffPlanRecipesTest {

    private val today = FIXTURE_TODAY

    private val k = kitchen {
        val oats = ingredient("Oats")
        stock(oats, 500.0)
        recipe("Stew")
        recipe("Rice", type = RecipeType.SIDE)
        recipe("Protein balls", type = RecipeType.SNACK) { line(oats, 100.0, "g") }
        recipe("Brownies", type = RecipeType.DESSERT)
    }
    private val stew = 1L
    private val proteinBalls = 3L

    @Test
    fun `Compose offers only mains, and sides only sides`() {
        MealComposer.mains(k, PlanSimulator.simulate(k), null, today, MealType.DINNER, 2)
            .map { it.match.recipe.recipe.name } shouldContainExactly listOf("Stew")
        SideSuggester.suggest(k, stew, today, MealType.DINNER, 2)!!
            .map { it.scored.match.recipe.recipe.name } shouldContainExactly listOf("Rice")
    }

    @Test
    fun `Plan my week picks only mains`() {
        val proposal = WeekPlanner.propose(k, WeekPlanRequest(setOf(today), setOf(today), emptyList()))
        proposal.sessions.flatMap { session -> session.candidates.map { it.recipe.name } } shouldContainExactly listOf("Stew")
    }

    @Test
    fun `a snack's readiness comes from what's in stock`() {
        Matcher.match(k, PlanSimulator.simulate(k), proteinBalls, 4)!!.bucket shouldBe Bucket.READY
        Matcher.match(k, PlanSimulator.simulate(k), proteinBalls, 40)!!.bucket shouldNotBe Bucket.READY
    }

    @Test
    fun `making a snack deducts its ingredients at the servings made, with no made-ahead batch`() {
        val plan = CookDeductionPlanner.plan(k, listOf(CookDish(proteinBalls, 8)))
        plan.batches.single().deducted shouldBe 200.0
        plan.madeAhead.shouldBeEmpty()
    }
}
