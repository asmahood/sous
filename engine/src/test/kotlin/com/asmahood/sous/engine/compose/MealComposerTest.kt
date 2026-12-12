package com.asmahood.sous.engine.compose

import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.score.ScoreFactor
import com.asmahood.sous.engine.score.ScoredRecipe
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Cuisine ids are given from 1 in the order the fixture creates them. */
class MealComposerTest {

    private val today = FIXTURE_TODAY

    private fun mains(k: KitchenSnapshot, cuisineId: Long? = null, portions: Int = 2): List<ScoredRecipe> =
        MealComposer.mains(k, PlanSimulator.simulate(k), cuisineId, today, MealType.DINNER, portions)

    private fun List<ScoredRecipe>.names(): List<String> = map { it.match.recipe.recipe.name }

    @Nested
    inner class Cuisine {

        private val k = kitchen {
            val italian = cuisine("Italian")
            val french = cuisine("French")
            val mexican = cuisine("Mexican")
            recipe("Lasagne", cuisines = listOf(italian))
            recipe("Chicken cacciatore", cuisines = listOf(italian, french))
            recipe("Tacos", cuisines = listOf(mexican))
            recipe("Burgers")
            recipe("Caprese", type = RecipeType.SIDE, cuisines = listOf(italian))
            recipe("Italian rub", type = RecipeType.SPICE_RUB, cuisines = listOf(italian))
            recipe("Italian marinade", type = RecipeType.MARINADE, cuisines = listOf(italian))
        }

        @Test
        fun `a cuisine gives only mains tagged with it, untagged mains left out`() {
            mains(k, cuisineId = 1).names() shouldBe listOf("Chicken cacciatore", "Lasagne")
            mains(k, cuisineId = 3).names() shouldBe listOf("Tacos")
        }

        @Test
        fun `no cuisine gives every main and nothing else`() {
            mains(k).names() shouldBe listOf("Burgers", "Chicken cacciatore", "Lasagne", "Tacos")
        }

        @Test
        fun `an unknown cuisine or no mains gives an empty list`() {
            mains(k, cuisineId = 99).shouldBeEmpty()
            mains(kitchen { recipe("Slaw", type = RecipeType.SIDE) }).shouldBeEmpty()
        }

        @Test
        fun `portions must be positive`() {
            shouldThrow<IllegalArgumentException> { mains(k, portions = 0) }
        }
    }

    @Nested
    inner class Ranking {

        @Test
        fun `ranked by the Scorer, bucket first, then score, then name`() {
            val k = kitchen {
                val italian = cuisine("Italian")
                val spinach = ingredient("Spinach")
                val pasta = ingredient("Pasta")
                val veal = ingredient("Veal")
                stock(spinach, 200.0, useBy = today.plusDays(1))
                stock(pasta, 500.0)
                recipe("Osso buco", cuisines = listOf(italian)) { line(veal, 600.0, "g") }
                recipe("Spaghetti", cuisines = listOf(italian)) { line(pasta, 300.0, "g") }
                recipe("Spinach gnocchi", cuisines = listOf(italian)) { line(spinach, 200.0, "g") }
                recipe("Bruschetta", cuisines = listOf(italian))
            }
            val ranked = mains(k, cuisineId = 1)
            ranked.names() shouldBe listOf("Spinach gnocchi", "Bruschetta", "Spaghetti", "Osso buco")
            ranked.map { it.match.bucket } shouldBe listOf(Bucket.READY, Bucket.READY, Bucket.READY, Bucket.ALMOST)
            ranked.first().score.pointsFor(ScoreFactor.USE_SOON) shouldBe 22.5 // half the spinach, due tomorrow
        }

        @Test
        fun `the order doesn't depend on the order of recipes`() {
            fun build(reversed: Boolean) = kitchen {
                val names = listOf("Tacos", "Burgers", "Pizza", "burgers")
                (if (reversed) names.reversed() else names).forEach { recipe(it) }
            }
            mains(build(false)).names() shouldBe listOf("Burgers", "burgers", "Pizza", "Tacos")
            mains(build(true)).names() shouldBe listOf("Burgers", "burgers", "Pizza", "Tacos")
        }
    }

    @Nested
    inner class Stock {

        @Test
        fun `mains are matched at the given portions`() {
            val k = kitchen {
                val pasta = ingredient("Pasta")
                stock(pasta, 300.0)
                recipe("Spaghetti", servings = 4) { line(pasta, 400.0, "g") }
            }
            mains(k, portions = 2).single().match.lines.single().status shouldBe
                LineStatus.InStock(300.0, 200.0, BaseUnit.GRAM)
            mains(k, portions = 6).single().match.bucket shouldBe Bucket.ALMOST
        }

        @Test
        fun `mains are matched against the given simulation`() {
            val k = kitchen {
                val pasta = ingredient("Pasta")
                stock(pasta, 300.0)
                val carbonara = recipe("Carbonara", servings = 2) { line(pasta, 200.0, "g") }
                planned(carbonara, on = today.plusDays(1), portions = 2)
                recipe("Spaghetti", servings = 2) { line(pasta, 200.0, "g") }
            }
            val spaghetti = mains(k).single { it.match.recipe.recipe.name == "Spaghetti" }
            spaghetti.match.lines.single().status shouldBe LineStatus.Short(100.0, 200.0, BaseUnit.GRAM)
        }
    }
}
