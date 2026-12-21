package com.asmahood.sous.engine.compose

import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.MatchedDish
import com.asmahood.sous.engine.match.TonightCaveat
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** A meal whose sides have their own seasoning, glaze or dressing (#364 AC4), matched by [MealComposer]. */
class MealComposerSideSeasoningTest {

    private val today = FIXTURE_TODAY

    private fun KitchenSnapshot.id(name: String): Long = recipes.single { it.name == name }.id

    /**
     * Steak (2 servings, 300 g beef), Roast carrots (2 servings, 300 g carrots) glazed with Honey
     * glaze (2 servings, 40 g honey, a to-taste salt line), with [honey] g of honey in stock.
     */
    private fun glazedCarrots(honey: Double, madeAheadGlaze: Location? = null) = kitchen {
        val beef = ingredient("Beef")
        val carrots = ingredient("Carrots")
        val h = ingredient("Honey", baseUnit = BaseUnit.GRAM)
        val salt = ingredient("Salt")
        stock(beef, 300.0)
        stock(carrots, 300.0)
        stock(salt, 100.0)
        if (honey > 0) stock(h, honey)
        recipe("Steak", servings = 2) { line(beef, 300.0, "g") }
        recipe("Roast carrots", type = RecipeType.SIDE, servings = 2, seasoning = Seasoning.GLAZED) { line(carrots, 300.0, "g") }
        val glaze = recipe("Honey glaze", type = RecipeType.GLAZE, servings = 2) {
            line(h, 40.0, "g")
            line(salt)
        }
        madeAheadGlaze?.let { prepared(glaze, location = it) }
    }

    private fun KitchenSnapshot.composed(glazed: Boolean = true, portions: Int = 2) = ComposedMeal(
        mainId = id("Steak"),
        sideIds = listOf(id("Roast carrots")),
        portions = portions,
        sideSeasoningIds = if (glazed) mapOf(id("Roast carrots") to id("Honey glaze")) else emptyMap(),
    )

    @Test
    fun `a side's glaze counts in the side's and the meal's readiness`() {
        val k = glazedCarrots(honey = 0.0)
        val m = MealComposer.match(k, k.composed(), today, MealType.DINNER).shouldNotBeNull()
        val side = m.dishes[1]
        side.seasoning!!.recipe.name shouldBe "Honey glaze"
        side.bucket shouldBe Bucket.ALMOST
        side.missing.map { it.name } shouldBe listOf("Honey")
        m.missingIngredientIds.map { k.ingredient(it)!!.name } shouldBe listOf("Honey")
        m.bucket shouldBe Bucket.ALMOST

        val plain = MealComposer.match(k, k.composed(glazed = false), today, MealType.DINNER).shouldNotBeNull()
        plain.bucket shouldBe Bucket.READY
    }

    @Test
    fun `the glaze is scaled to the side's portions and shares stock with the meal`() {
        val k = glazedCarrots(honey = 70.0)
        // 4 portions: 80 g of honey, 70 in stock.
        val m = MealComposer.match(k, k.composed(portions = 4), today, MealType.DINNER).shouldNotBeNull()
        val combined = MealComposer.matchDishes(
            k, PlanSimulator.simulate(k), k.id("Steak"), listOf(k.id("Roast carrots")), seasoningId = null, portions = 4,
            sideSeasoningIds = mapOf(k.id("Roast carrots") to k.id("Honey glaze")),
        ).shouldNotBeNull()
        val honeyLine = combined.lines.single { it.ingredient.name == "Honey" }
        honeyLine.dish shouldBe MatchedDish.SEASONING
        honeyLine.seasoningId shouldBe k.id("Honey glaze")
        honeyLine.status shouldBe LineStatus.SlightlyShort(70.0, 80.0, BaseUnit.GRAM)
        combined.seasonings.map { it.recipe.name } shouldBe listOf("Honey glaze")
        combined.seasoning shouldBe null
        // The steak and carrots are short at 4 portions; the honey is only slightly short, so not missing.
        m.missingIngredientIds.map { k.ingredient(it)!!.name }.toSet() shouldBe setOf("Beef", "Carrots")
    }

    @Test
    fun `a made-ahead glaze stands in for its lines`() {
        val k = glazedCarrots(honey = 0.0, madeAheadGlaze = Location.FRIDGE)
        val m = MealComposer.match(k, k.composed(), today, MealType.DINNER).shouldNotBeNull()
        m.bucket shouldBe Bucket.READY
        val side = m.dishes[1]
        side.madeAhead.shouldNotBeNull()
        side.lines.filter { it.dish == MatchedDish.SEASONING }.map { it.status::class } shouldBe
            listOf(LineStatus.MadeAhead::class, LineStatus.MadeAhead::class)
        side.caveats.shouldBeEmpty()
    }

    @Test
    fun `a frozen made-ahead glaze needs thawing`() {
        val k = glazedCarrots(honey = 0.0, madeAheadGlaze = Location.FREEZER)
        val combined = MealComposer.matchDishes(
            k, PlanSimulator.simulate(k), k.id("Steak"), listOf(k.id("Roast carrots")), seasoningId = null, portions = 2,
            sideSeasoningIds = mapOf(k.id("Roast carrots") to k.id("Honey glaze")),
        ).shouldNotBeNull()
        val thaw = combined.caveats.filterIsInstance<TonightCaveat.Thaw>().single()
        thaw.madeAhead!!.recipeId shouldBe k.id("Honey glaze")
        thaw.madeAheads.map { it.recipeId } shouldBe listOf(k.id("Honey glaze"))
        combined.madeAheads.keys shouldBe setOf(k.id("Honey glaze"))
    }

    @Test
    fun `a glaze has no lead time`() {
        val k = glazedCarrots(honey = 100.0)
        val m = MealComposer.match(k, k.composed(), today, MealType.DINNER).shouldNotBeNull()
        m.dishes.flatMap { it.caveats }.filterIsInstance<TonightCaveat.MarinadeWontFit>().shouldBeEmpty()
    }
}
