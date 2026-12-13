package com.asmahood.sous.engine.compose

import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenBuilder.Part
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.LocalDate

class MealComposerMatchTest {

    private val today = FIXTURE_TODAY

    private fun KitchenSnapshot.id(name: String): Long = recipes.single { it.name == name }.id

    private fun KitchenSnapshot.composed(
        main: String,
        sides: List<String> = emptyList(),
        seasoning: String? = null,
        portions: Int = 2,
    ) = ComposedMeal(id(main), sides.map { id(it) }, seasoning?.let { id(it) }, portions)

    private fun match(k: KitchenSnapshot, composed: ComposedMeal, date: LocalDate = today): ComposedMealMatch =
        MealComposer.match(k, composed, date, MealType.DINNER)!!

    private fun KitchenSnapshot.names(match: ComposedMealMatch): Set<String> =
        match.missingIngredientIds.map { ingredient(it)!!.name }.toSet()

    /** A main and a side of 2 servings, each needing 200 ml of cream, with [cream] ml in stock. */
    private fun sharedCream(cream: Double) = kitchen {
        val c = ingredient("Cream", baseUnit = BaseUnit.MILLILITRE)
        if (cream > 0) stock(c, cream)
        recipe("Creamy chicken", servings = 2) { line(c, 200.0, "ml") }
        recipe("Creamed corn", type = RecipeType.SIDE, servings = 2) { line(c, 200.0, "ml") }
    }

    @Nested
    inner class SharedStock {

        @Test
        fun `an ingredient enough for each dish alone is short for both together`() {
            val k = sharedCream(300.0)
            val m = match(k, k.composed("Creamy chicken", listOf("Creamed corn")))
            m.dishes.map { it.bucket } shouldBe listOf(Bucket.READY, Bucket.READY)
            k.names(m) shouldBe setOf("Cream")
            m.bucket shouldBe Bucket.ALMOST
        }

        @Test
        fun `an ingredient every dish is missing counts once`() {
            val k = sharedCream(0.0)
            val m = match(k, k.composed("Creamy chicken", listOf("Creamed corn")))
            m.dishes.map { it.missingCount } shouldBe listOf(1, 1)
            m.missingIngredientIds.size shouldBe 1
            m.bucket shouldBe Bucket.ALMOST
        }

        @Test
        fun `a slightly short line is not missing`() {
            // The side gets 170 of its 200 ml: 85%, at least SLIGHTLY_SHORT_FRACTION.
            val k = sharedCream(370.0)
            val m = match(k, k.composed("Creamy chicken", listOf("Creamed corn")))
            m.missingIngredientIds.shouldBeEmpty()
            m.bucket shouldBe Bucket.READY
        }

        @Test
        fun `a required to-taste line with nothing in stock is missing`() {
            val k = kitchen {
                val pepper = ingredient("Pepper")
                val rice = ingredient("Rice")
                stock(rice, 1000.0)
                recipe("Rice bowl", servings = 2) { line(rice, 200.0, "g") }
                recipe("Peppered greens", type = RecipeType.SIDE, servings = 2) { line(pepper) }
            }
            val m = match(k, k.composed("Rice bowl", listOf("Peppered greens")))
            k.names(m) shouldBe setOf("Pepper")
            m.bucket shouldBe Bucket.ALMOST
        }

        @Test
        fun `a to-taste line with stock and an optional line are not missing`() {
            val k = kitchen {
                val pepper = ingredient("Pepper")
                val chives = ingredient("Chives")
                stock(pepper, 5.0)
                recipe("Rice bowl", servings = 2) { line(chives, 10.0, "g", optional = true) }
                recipe("Peppered greens", type = RecipeType.SIDE, servings = 2) { line(pepper) }
            }
            match(k, k.composed("Rice bowl", listOf("Peppered greens"))).bucket shouldBe Bucket.READY
        }

        @Test
        fun `an in-stock substitute covers a missing line`() {
            val k = kitchen {
                val butter = ingredient("Butter")
                val oil = ingredient("Oil")
                stock(oil, 500.0)
                substitution(butter, 100.0, "g", Part(oil, 80.0, "g"))
                recipe("Fried rice", servings = 2) { line(butter, 50.0, "g") }
                recipe("Fried greens", type = RecipeType.SIDE, servings = 2) { line(butter, 50.0, "g") }
            }
            val m = match(k, k.composed("Fried rice", listOf("Fried greens")))
            m.missingIngredientIds.shouldBeEmpty()
            m.bucket shouldBe Bucket.READY
        }

        @Test
        fun `meals planned before keep their stock, meals planned after give theirs up`() {
            val k = kitchen {
                val cream = ingredient("Cream", baseUnit = BaseUnit.MILLILITRE)
                stock(cream, 300.0)
                val stew = recipe("Stew", servings = 2) { line(cream, 300.0, "ml") }
                recipe("Creamy chicken", servings = 2) { line(cream, 200.0, "ml") }
                planned(stew, on = today.plusDays(1), portions = 2)
            }
            val composed = k.composed("Creamy chicken")
            match(k, composed, date = today).bucket shouldBe Bucket.READY
            k.names(match(k, composed, date = today.plusDays(2))) shouldBe setOf("Cream")
        }

        @Test
        fun `a slot that already holds a meal can be composed for`() {
            val k = kitchen {
                val cream = ingredient("Cream", baseUnit = BaseUnit.MILLILITRE)
                stock(cream, 300.0)
                val stew = recipe("Stew", servings = 2) { line(cream, 200.0, "ml") }
                recipe("Creamy chicken", servings = 2) { line(cream, 200.0, "ml") }
                planned(stew, on = today, portions = 2)
            }
            k.names(match(k, k.composed("Creamy chicken"))) shouldBe setOf("Cream")
        }
    }

    @Nested
    inner class Seasoning {

        private val k = kitchen {
            val chicken = ingredient("Chicken")
            val paprika = staple("Paprika")
            val sugar = ingredient("Sugar")
            stock(chicken, 1000.0)
            stock(sugar, 100.0)
            recipe("Grilled chicken", servings = 2) { line(chicken, 400.0, "g") }
            recipe("BBQ rub", type = RecipeType.SPICE_RUB, servings = 2) {
                line(paprika, 10.0, "g")
                line(sugar, 10.0, "g")
            }
        }

        @Test
        fun `the rub's lines count in the meal and in the main's match`() {
            val m = match(k, k.composed("Grilled chicken", seasoning = "BBQ rub"))
            k.names(m) shouldBe setOf("Paprika")
            m.dishes.single().missing.map { it.name } shouldBe listOf("Paprika")
            m.dishes.single().seasoning!!.recipe.name shouldBe "BBQ rub"
        }

        @Test
        fun `a rub sharing the side's stock is short only together`() {
            val k = kitchen {
                val chicken = ingredient("Chicken")
                val sugar = ingredient("Sugar")
                stock(chicken, 1000.0)
                stock(sugar, 30.0)
                recipe("Grilled chicken", servings = 2) { line(chicken, 400.0, "g") }
                recipe("Glazed carrots", type = RecipeType.SIDE, servings = 2) { line(sugar, 20.0, "g") }
                recipe("Sweet rub", type = RecipeType.SPICE_RUB, servings = 2) { line(sugar, 20.0, "g") }
            }
            val m = match(k, k.composed("Grilled chicken", listOf("Glazed carrots"), seasoning = "Sweet rub"))
            m.dishes.map { it.bucket } shouldBe listOf(Bucket.READY, Bucket.READY)
            k.names(m) shouldBe setOf("Sugar")
        }

        @Test
        fun `a made-ahead rub adds no lines`() {
            val k = kitchen {
                val chicken = ingredient("Chicken")
                val paprika = staple("Paprika")
                stock(chicken, 1000.0)
                recipe("Grilled chicken", servings = 2) { line(chicken, 400.0, "g") }
                val rub = recipe("BBQ rub", type = RecipeType.SPICE_RUB, servings = 2) { line(paprika, 10.0, "g") }
                prepared(rub, level = Level.LOW)
            }
            val m = match(k, k.composed("Grilled chicken", seasoning = "BBQ rub"))
            m.missingIngredientIds.shouldBeEmpty()
            m.dishes.single().lines.last().status shouldBe LineStatus.MadeAhead(k.inventory.single { it.recipeId != null }, Level.LOW)
        }

        @Test
        fun `an unknown rub is left out`() {
            val m = match(k, k.composed("Grilled chicken").copy(seasoningId = 99))
            m.missingIngredientIds.shouldBeEmpty()
            m.dishes.single().seasoning.shouldBeNull()
        }
    }

    @Nested
    inner class Portions {

        private val k = kitchen {
            val chicken = ingredient("Chicken")
            val rice = ingredient("Rice")
            val salt = staple("Salt")
            stock(chicken, 600.0)
            stock(rice, 1000.0)
            stock(salt)
            recipe("Roast chicken", servings = 2) { line(chicken, 400.0, "g") }
            recipe("Rice", type = RecipeType.SIDE, servings = 4) { line(rice, 400.0, "g") }
            recipe("Salt rub", type = RecipeType.SPICE_RUB, servings = 1) { line(salt, 5.0, "g") }
        }

        @Test
        fun `every dish is scaled to the meal's portions`() {
            val m = match(k, k.composed("Roast chicken", listOf("Rice"), seasoning = "Salt rub", portions = 3))
            m.dishes.map { it.recipe.portions } shouldBe listOf(3, 3)
            m.dishes[0].seasoning!!.portions shouldBe 3
            m.dishes[0].lines[0].line.amount shouldBe 600.0
            m.dishes[1].lines[0].line.amount shouldBe 300.0
            m.dishes[0].lines[1].line.amount shouldBe 15.0
        }

        @Test
        fun `stock enough at fewer portions falls short at more`() {
            match(k, k.composed("Roast chicken", listOf("Rice"), portions = 2)).bucket shouldBe Bucket.READY
            // 600 of 800 g is 75%: short.
            k.names(match(k, k.composed("Roast chicken", listOf("Rice"), portions = 4))) shouldBe setOf("Chicken")
        }
    }

    @Nested
    inner class Buckets {

        /** A main missing [onMain] ingredients and a side missing [onSide] others; none in stock. */
        private fun missing(onMain: Int, onSide: Int): ComposedMealMatch {
            val k = kitchen {
                recipe("Main", servings = 2) {
                    repeat(onMain) { line(ingredient("Main $it"), 100.0, "g") }
                }
                recipe("Side", type = RecipeType.SIDE, servings = 2) {
                    repeat(onSide) { line(ingredient("Side $it"), 100.0, "g") }
                }
            }
            return match(k, k.composed("Main", listOf("Side")))
        }

        @Test
        fun `nothing missing is ready`() {
            missing(0, 0).bucket shouldBe Bucket.READY
        }

        @Test
        fun `exactly ALMOST_MAX_MISSING across the dishes is almost`() {
            val m = missing(2, Matcher.ALMOST_MAX_MISSING - 2)
            m.missingIngredientIds.size shouldBe Matcher.ALMOST_MAX_MISSING
            m.bucket shouldBe Bucket.ALMOST
        }

        @Test
        fun `one more needs shopping, though each dish alone is almost`() {
            val m = missing(2, Matcher.ALMOST_MAX_MISSING - 1)
            m.dishes.map { it.bucket } shouldBe List(2) { Bucket.ALMOST }
            m.bucket shouldBe Bucket.NEEDS_SHOPPING
        }
    }

    @Nested
    inner class PlannedMeal {

        /** Stew (main) and Corn (side) planned today at 2 portions, sharing [cream] ml of cream. */
        private fun planned(cream: Double) = kitchen {
            val c = ingredient("Cream", baseUnit = BaseUnit.MILLILITRE)
            if (cream > 0) stock(c, cream)
            val stew = recipe("Stew", servings = 2) { line(c, 300.0, "ml") }
            val corn = recipe("Corn", type = RecipeType.SIDE, servings = 2) { line(c, 200.0, "ml") }
            planned(stew, on = today, portions = 2, sides = listOf(corn))
        }

        private fun matchPlanned(k: KitchenSnapshot, chosen: Map<Long, Long?> = emptyMap()) =
            MealComposer.matchDishes(
                k, PlanSimulator.simulate(k), k.id("Stew"), listOf(k.id("Corn")), null, 2,
                forMealId = k.meals.single().id, chosen = chosen,
            )!!

        @Test
        fun `the meal's own reservations count as available`() {
            // The plan reserves all 500 ml for the meal: none is left unreserved.
            val m = matchPlanned(planned(500.0))
            m.missing.shouldBeEmpty()
            m.bucket shouldBe Bucket.READY
        }

        @Test
        fun `a slightly short dish isn't missing, a short one is`() {
            // The side gets 150 of its 200 ml: 75%.
            matchPlanned(planned(450.0)).missing.map { it.name } shouldBe listOf("Cream")
            // 170 of 200 ml: 85%.
            matchPlanned(planned(470.0)).missing.shouldBeEmpty()
        }

        @Test
        fun `lines are the main's then the sides', and an unknown dish is left out`() {
            val k = planned(500.0)
            val sim = PlanSimulator.simulate(k)
            val m = MealComposer.matchDishes(k, sim, k.id("Stew"), listOf(99, k.id("Corn")), 98, 2)!!
            m.lines.map { it.line.source.line.recipeId } shouldBe listOf(k.id("Stew"), k.id("Corn"))
            MealComposer.matchDishes(k, sim, 99, emptyList(), null, 2).shouldBeNull()
            MealComposer.matchDishes(k, sim, null, listOf(k.id("Corn")), null, 2)!!.recipe.recipe.name shouldBe "Corn"
        }
    }

    @Nested
    inner class Inputs {

        private val k = sharedCream(300.0)

        @Test
        fun `an unknown main or side gives null`() {
            MealComposer.match(k, ComposedMeal(mainId = 99, portions = 2), today, MealType.DINNER).shouldBeNull()
            MealComposer.match(k, k.composed("Creamy chicken").copy(sideIds = listOf(99)), today, MealType.DINNER)
                .shouldBeNull()
        }

        @Test
        fun `dishes keep the meal's order`() {
            val m = match(k, k.composed("Creamy chicken", listOf("Creamed corn")))
            m.dishes.map { it.recipe.recipe.name } shouldBe listOf("Creamy chicken", "Creamed corn")
        }

        @Test
        fun `portions must be positive`() {
            shouldThrow<IllegalArgumentException> { k.composed("Creamy chicken", portions = 0) }
        }

        @Test
        fun `a date before today is rejected`() {
            shouldThrow<IllegalArgumentException> { match(k, k.composed("Creamy chicken"), date = today.minusDays(1)) }
        }
    }
}
