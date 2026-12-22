package com.asmahood.sous.engine.match

import com.asmahood.sous.engine.cook.CookDeductionPlanner
import com.asmahood.sous.engine.cook.CookDish
import com.asmahood.sous.engine.digest.DigestBuilder
import com.asmahood.sous.engine.grocery.GroceryAutoItemBuilder
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenBuilder
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test

/** An always-on-hand ingredient (water) is always available and never tracked (#380). */
class AlwaysOnHandTest {

    private val today = FIXTURE_TODAY

    private fun match(k: KitchenSnapshot, recipeId: Long = 1): RecipeMatch =
        Matcher.match(k, PlanSimulator.simulate(k), recipeId, 4)!!

    /** Pasta (recipe 1): 2 l of Water (ingredient 1) and 400 g of Spaghetti (2), the pasta in stock. */
    private fun pasta(build: KitchenBuilder.(water: Ingredient, pasta: Recipe) -> Unit = { _, _ -> }) = kitchen {
        val water = alwaysOnHand("Water")
        val spaghetti = ingredient("Spaghetti", usualLocation = Location.PANTRY)
        stock(spaghetti, 1000.0)
        val pasta = recipe("Spaghetti") {
            line(water, 2.0, "l")
            line(spaghetti, 400.0, "g")
        }
        build(water, pasta)
    }

    // ---- Matching ----

    @Test
    fun `a water line is always on hand, so the recipe is ready with no water stocked`() {
        val m = match(pasta())
        m.lines.first().status shouldBe LineStatus.AlwaysOnHand
        m.lines.first().countsAsMissing shouldBe false
        m.lines.first().reserved.shouldBeEmpty()
        m.missing.shouldBeEmpty()
        m.bucket shouldBe Bucket.READY
    }

    @Test
    fun `water to taste or in an unconverted unit is always on hand too`() {
        val k = kitchen {
            val water = alwaysOnHand("Water")
            recipe("Brine") {
                line(water)
                line(water, 1.0, "splash")
            }
        }
        match(k).lines.map { it.status } shouldBe listOf(LineStatus.AlwaysOnHand, LineStatus.AlwaysOnHand)
    }

    @Test
    fun `old kitchen batches of an always-on-hand ingredient don't count anywhere`() {
        val k = pasta { water, _ -> stock(water, 500.0, useBy = today.plusDays(1)) }
        k.batchesOf(1).shouldBeEmpty()
        k.counts(k.inventory.first { it.ingredientId == 1L }) shouldBe false
        k.counts(k.inventory.first { it.ingredientId == 2L }) shouldBe true
        match(k).lines.first().status shouldBe LineStatus.AlwaysOnHand
        DigestBuilder.build(k)?.useSoon.orEmpty().map { it.name }.contains("Water") shouldBe false
    }

    @Test
    fun `a low level batch kept from when water was level-tracked doesn't count or go on the list`() {
        val k = pasta { water, pasta ->
            stock(water, level = Level.LOW, useBy = null)
            planned(pasta, on = today.plusDays(1))
        }
        k.batchesOf(1).shouldBeEmpty()
        match(k).lines.first().status shouldBe LineStatus.AlwaysOnHand
        match(k).bucket shouldBe Bucket.READY
        GroceryAutoItemBuilder.build(k).items.map { it.ingredient.name }.contains("Water") shouldBe false
        PlanSimulator.simulate(k).reservations.none { it.ingredientId == 1L } shouldBe true
    }

    // ---- Plan and grocery ----

    @Test
    fun `the plan reserves no water and never falls short of it`() {
        val k = pasta { _, pasta -> planned(pasta, on = today.plusDays(1)) }
        val sim = PlanSimulator.simulate(k)
        sim.reservations.map { it.ingredientId }.toSet() shouldBe setOf(2L)
        sim.shortfalls.shouldBeEmpty()
    }

    @Test
    fun `water never goes on the grocery list, even with a keep-stocked level or old stock`() {
        val k = kitchen {
            val water = alwaysOnHand("Water")
            val pasta = ingredient("Spaghetti")
            stock(water, 10.0)
            val spaghetti = recipe("Spaghetti") {
                line(water, 2.0, "l")
                line(pasta, 400.0, "g")
            }
            planned(spaghetti, on = today.plusDays(1))
        }
        val items = GroceryAutoItemBuilder.build(k).items
        items.map { it.ingredient.name } shouldBe listOf("Spaghetti")
    }

    // ---- Cooking ----

    @Test
    fun `cooking deducts no water, and doesn't list it as a staple or a line it skipped`() {
        val k = pasta { water, _ -> stock(water, 5000.0) }
        val plan = CookDeductionPlanner.plan(k, listOf(CookDish(1, 4)))
        plan.lines.map { it.ingredient.name } shouldBe listOf("Spaghetti")
        plan.staples.shouldBeEmpty()
        plan.notDeducted.shouldBeEmpty()
        plan.batches.none { it.batch.ingredientId == 1L } shouldBe true
    }

    // ---- Substitutes ----

    @Test
    fun `a substitute with a water part only needs its other parts`() {
        val k = kitchen {
            val water = alwaysOnHand("Water")
            val milk = ingredient("Milk", baseUnit = BaseUnit.MILLILITRE)
            val powder = ingredient("Milk powder")
            stock(powder, 100.0)
            substitution(
                milk, 250.0, "ml",
                KitchenBuilder.Part(powder, 30.0, "g"),
                KitchenBuilder.Part(water, 250.0, "ml"),
            )
            recipe("Pancakes") { line(milk, 250.0, "ml") }
        }
        val status = match(k).lines.single().status.shouldBeInstanceOf<LineStatus.Substitute>()
        status.parts.map { it.ingredient.name to it.tracked } shouldBe listOf("Milk powder" to true, "Water" to false)
        val plan = CookDeductionPlanner.plan(k, listOf(CookDish(1, 4)))
        plan.lines.map { it.ingredient.name } shouldBe listOf("Milk powder")
        plan.notDeducted.shouldBeEmpty()
    }

    @Test
    fun `an exact ingredient isn't always on hand`() {
        val k = pasta()
        k.ingredient(2).shouldNotBeNull().alwaysOnHand shouldBe false
        k.ingredient(1).shouldNotBeNull().alwaysOnHand shouldBe true
        DigestBuilder.build(kitchen { }).shouldBeNull()
    }
}
