package com.asmahood.sous.engine.compose

import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.score.ScoreFactor
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.LocalDate

class SideSuggesterTest {

    private val today = FIXTURE_TODAY

    private fun suggest(
        k: KitchenSnapshot,
        mainId: Long = 1,
        date: LocalDate = today,
        mealType: MealType = MealType.DINNER,
        portions: Int = 2,
        cuisineIds: Set<Long>? = null,
    ): List<SideSuggestion> = SideSuggester.suggest(k, mainId, date, mealType, portions, cuisineIds)!!

    private fun List<SideSuggestion>.names(): List<String> = map { it.recipe.name }

    @Nested
    inner class Cuisine {

        @Test
        fun `offers sides sharing the main's cuisine and untagged sides, not other cuisines`() {
            val k = kitchen {
                val italian = cuisine("Italian")
                val mexican = cuisine("Mexican")
                recipe("Lasagne", cuisines = listOf(italian))
                recipe("Caprese", type = RecipeType.SIDE, cuisines = listOf(italian))
                recipe("Green salad", type = RecipeType.SIDE)
                recipe("Elote", type = RecipeType.SIDE, cuisines = listOf(mexican))
                recipe("Elote and caprese", type = RecipeType.SIDE, cuisines = listOf(mexican, italian))
            }
            val sides = suggest(k)
            sides.names() shouldBe listOf("Caprese", "Elote and caprese", "Green salad")
            sides.associate { it.recipe.name to it.sharesCuisine } shouldBe
                mapOf("Caprese" to true, "Elote and caprese" to true, "Green salad" to false)
        }

        @Test
        fun `a main with no cuisine gets every side`() {
            val k = kitchen {
                val mexican = cuisine("Mexican")
                recipe("Burgers")
                recipe("Elote", type = RecipeType.SIDE, cuisines = listOf(mexican))
                recipe("Green salad", type = RecipeType.SIDE)
            }
            val sides = suggest(k)
            sides.names() shouldBe listOf("Elote", "Green salad")
            sides.map { it.sharesCuisine } shouldBe listOf(false, false)
        }

        @Test
        fun `only sides are offered`() {
            val k = kitchen {
                recipe("Burgers")
                recipe("Hot dogs")
                recipe("Dry rub", type = RecipeType.SPICE_RUB)
                recipe("Mojo", type = RecipeType.MARINADE)
                recipe("Slaw", type = RecipeType.SIDE)
            }
            suggest(k).names() shouldBe listOf("Slaw")
        }

        @Test
        fun `no sides gives an empty list and an unknown main gives null`() {
            val k = kitchen { recipe("Burgers") }
            suggest(k).shouldBeEmpty()
            SideSuggester.suggest(k, mainId = 99, date = today, mealType = MealType.DINNER, portions = 2).shouldBeNull()
        }

        @Test
        fun `portions must be positive`() {
            val k = kitchen { recipe("Burgers") }
            shouldThrow<IllegalArgumentException> { suggest(k, portions = 0) }
        }
    }

    @Nested
    inner class Repeats {

        @Test
        fun `a side sharing one of the main's heaviest ingredients is left out`() {
            val k = kitchen {
                val chicken = ingredient("Chicken thighs", protein = Protein.CHICKEN)
                val potato = ingredient("Potatoes")
                val onion = ingredient("Onion")
                val butter = ingredient("Butter")
                val lettuce = ingredient("Lettuce")
                recipe("Roast chicken and potatoes") {
                    line(chicken, 800.0, "g")
                    line(potato, 600.0, "g")
                    line(onion, 100.0, "g")
                }
                recipe("Mashed potatoes", type = RecipeType.SIDE) {
                    line(potato, 800.0, "g")
                    line(butter, 50.0, "g")
                }
                recipe("Salad with croutons", type = RecipeType.SIDE) {
                    line(lettuce, 200.0, "g")
                    line(onion, 50.0, "g")
                    line(butter, 20.0, "g")
                    line(potato, 10.0, "g")
                }
            }
            suggest(k).names() shouldBe listOf("Salad with croutons")
        }

        @Test
        fun `a side with the same main protein is left out, set or suggested`() {
            val k = kitchen {
                val thighs = ingredient("Chicken thighs", protein = Protein.CHICKEN)
                val breast = ingredient("Chicken breast", protein = Protein.CHICKEN)
                val lettuce = ingredient("Lettuce")
                val rice = ingredient("Rice")
                val bacon = ingredient("Bacon", protein = Protein.PORK)
                val stock = ingredient("Chicken stock", baseUnit = BaseUnit.MILLILITRE)
                recipe("Grilled chicken", protein = Protein.CHICKEN) { line(thighs, 800.0, "g") }
                recipe("Chicken Caesar", type = RecipeType.SIDE) {
                    line(lettuce, 300.0, "g")
                    line(rice, 250.0, "g")
                    line(breast, 50.0, "g")
                }
                recipe("Chicken bits", type = RecipeType.SIDE, protein = Protein.CHICKEN) { line(lettuce, 300.0, "g") }
                recipe("Rice", type = RecipeType.SIDE) { line(rice, 300.0, "g") }
                recipe("Bacon salad", type = RecipeType.SIDE, protein = Protein.PORK) {
                    line(lettuce, 300.0, "g")
                    line(bacon, 50.0, "g")
                }
                recipe("Pilaf", type = RecipeType.SIDE) {
                    line(rice, 300.0, "g")
                    line(stock, 500.0, "ml")
                }
            }
            suggest(k).names().sorted() shouldBe listOf("Bacon salad", "Pilaf", "Rice")
        }

        @Test
        fun `no main protein never repeats`() {
            val k = kitchen {
                val pasta = ingredient("Pasta")
                val lettuce = ingredient("Lettuce")
                val kale = ingredient("Kale")
                recipe("Pasta al pomodoro", protein = Protein.NONE) { line(pasta, 400.0, "g") }
                recipe("Green salad", type = RecipeType.SIDE, protein = Protein.NONE) { line(lettuce, 200.0, "g") }
                recipe("Kale chips", type = RecipeType.SIDE, protein = Protein.VEGETABLES) { line(kale, 200.0, "g") }
            }
            suggest(k).names() shouldBe listOf("Green salad", "Kale chips")
        }

        @Test
        fun `shared staples and optional lines don't repeat`() {
            val k = kitchen {
                val beef = ingredient("Steak", protein = Protein.BEEF)
                val oil = staple("Olive oil")
                val parsley = ingredient("Parsley")
                val beans = ingredient("Green beans")
                recipe("Steak") {
                    line(beef, 500.0, "g")
                    line(oil, 2.0, "tbsp")
                    line(parsley, 100.0, "g", optional = true)
                }
                recipe("Green beans", type = RecipeType.SIDE) {
                    line(beans, 400.0, "g")
                    line(oil, 1.0, "tbsp")
                    line(parsley, 200.0, "g", optional = true)
                }
            }
            suggest(k).names() shouldBe listOf("Green beans")
        }
    }

    @Nested
    inner class MainIngredients {

        @Test
        fun `the protein lines and the two heaviest lines`() {
            val k = kitchen {
                val beef = ingredient("Ground beef", protein = Protein.BEEF)
                val tomatoes = ingredient("Tomatoes")
                val beans = ingredient("Kidney beans", protein = Protein.LEGUMES)
                val onion = ingredient("Onion")
                recipe("Chili") {
                    line(beef, 300.0, "g")
                    line(onion, 100.0, "g")
                    line(tomatoes, 400.0, "g")
                    line(beans, 500.0, "g")
                }
            }
            SideSuggester.mainIngredients(k, 1) shouldBe setOf(1L, 2L, 3L)
        }

        @Test
        fun `lines of one ingredient add up`() {
            val k = kitchen {
                val a = ingredient("A")
                val b = ingredient("B")
                val c = ingredient("C")
                recipe("R") {
                    line(a, 300.0, "g")
                    line(b, 200.0, "g")
                    line(c, 150.0, "g")
                    line(c, 150.0, "g")
                }
            }
            SideSuggester.mainIngredients(k, 1) shouldBe setOf(1L, 3L)
        }

        @Test
        fun `counted ingredients weigh through their g unit, ml counts as grams, unweighable lines are skipped`() {
            val k = kitchen {
                val potato = ingredient("Potato", baseUnit = BaseUnit.EACH, eachUnitName = "potato")
                unit(potato, "g", 1.0 / 200)
                val egg = ingredient("Egg", baseUnit = BaseUnit.EACH, eachUnitName = "egg")
                val cream = ingredient("Cream", baseUnit = BaseUnit.MILLILITRE)
                val flour = ingredient("Flour")
                val salt = ingredient("Salt")
                recipe("Gratin", protein = Protein.NONE) {
                    line(egg, 12.0)
                    line(salt)
                    line(flour, 2.0, "handful")
                    line(flour, 20.0, "g")
                    line(cream, 300.0, "ml")
                    line(potato, 3.0)
                }
            }
            // potato 600 g, cream 300 g, flour 20 g; eggs can't be weighed.
            SideSuggester.mainIngredients(k, 1) shouldBe setOf(1L, 3L)
        }

        @Test
        fun `a tie goes to the earlier line`() {
            val k = kitchen {
                val a = ingredient("A")
                val b = ingredient("B")
                val c = ingredient("C")
                recipe("R") {
                    line(a, 100.0, "g")
                    line(b, 100.0, "g")
                    line(c, 100.0, "g")
                }
            }
            SideSuggester.mainIngredients(k, 1) shouldBe setOf(1L, 2L)
        }

        @Test
        fun `a suggested protein counts all its lines, and an unknown recipe has none`() {
            val k = kitchen {
                val shrimp = ingredient("Shrimp", protein = Protein.SEAFOOD)
                val scallops = ingredient("Scallops", protein = Protein.SEAFOOD)
                val rice = ingredient("Rice")
                val peas = ingredient("Peas")
                recipe("Paella") {
                    line(rice, 400.0, "g")
                    line(peas, 300.0, "g")
                    line(shrimp, 100.0, "g")
                    line(scallops, 100.0, "g")
                }
            }
            SideSuggester.mainIngredients(k, 1) shouldBe setOf(1L, 2L, 3L, 4L)
            SideSuggester.mainIngredients(k, 99) shouldBe emptySet()
        }
    }

    /** Cuisine ids are given from 1 in the order the fixture creates them. */
    @Nested
    inner class ChosenCuisine {

        @Test
        fun `chosen cuisines replace the main's, plus untagged sides`() {
            val k = kitchen {
                val italian = cuisine("Italian")
                val french = cuisine("French")
                recipe("Chicken cacciatore", cuisines = listOf(italian, french))
                recipe("Caprese", type = RecipeType.SIDE, cuisines = listOf(italian))
                recipe("Gratin", type = RecipeType.SIDE, cuisines = listOf(french))
                recipe("Green salad", type = RecipeType.SIDE)
            }
            val sides = suggest(k, cuisineIds = setOf(1L)) // Italian
            sides.names() shouldBe listOf("Caprese", "Green salad")
            sides.map { it.sharesCuisine } shouldBe listOf(true, false)
            suggest(k).names() shouldBe listOf("Caprese", "Gratin", "Green salad")
        }

        @Test
        fun `a side sharing any chosen cuisine is offered, even one the main doesn't have`() {
            val k = kitchen {
                val italian = cuisine("Italian")
                val mexican = cuisine("Mexican")
                val french = cuisine("French")
                recipe("Lasagne", cuisines = listOf(italian))
                recipe("Elote", type = RecipeType.SIDE, cuisines = listOf(mexican))
                recipe("Gratin", type = RecipeType.SIDE, cuisines = listOf(french))
                recipe("Caprese", type = RecipeType.SIDE, cuisines = listOf(italian))
            }
            val sides = suggest(k, cuisineIds = setOf(2L, 3L)) // Mexican, French
            sides.names() shouldBe listOf("Elote", "Gratin")
            sides.map { it.sharesCuisine } shouldBe listOf(true, true)
        }

        @Test
        fun `chosen cuisines filter the sides of an untagged main`() {
            val k = kitchen {
                val italian = cuisine("Italian")
                val mexican = cuisine("Mexican")
                recipe("Burgers")
                recipe("Caprese", type = RecipeType.SIDE, cuisines = listOf(italian))
                recipe("Elote", type = RecipeType.SIDE, cuisines = listOf(mexican))
                recipe("Slaw", type = RecipeType.SIDE)
            }
            suggest(k, cuisineIds = setOf(2L)).names() shouldBe listOf("Elote", "Slaw") // Mexican
            suggest(k).names() shouldBe listOf("Caprese", "Elote", "Slaw")
        }

        @Test
        fun `an empty choice offers only untagged sides`() {
            val k = kitchen {
                val italian = cuisine("Italian")
                recipe("Lasagne", cuisines = listOf(italian))
                recipe("Caprese", type = RecipeType.SIDE, cuisines = listOf(italian))
                recipe("Green salad", type = RecipeType.SIDE)
            }
            suggest(k, cuisineIds = emptySet()).names() shouldBe listOf("Green salad")
        }

        @Test
        fun `sides repeating the main are still left out`() {
            val k = kitchen {
                val italian = cuisine("Italian")
                val chicken = ingredient("Chicken", protein = Protein.CHICKEN)
                recipe("Chicken parm", protein = Protein.CHICKEN, cuisines = listOf(italian)) {
                    line(chicken, 400.0, "g")
                }
                recipe("Chicken salad", type = RecipeType.SIDE, cuisines = listOf(italian)) {
                    line(chicken, 200.0, "g")
                }
                recipe("Green salad", type = RecipeType.SIDE)
            }
            suggest(k, cuisineIds = setOf(1L)).names() shouldBe listOf("Green salad") // Italian
        }
    }

    @Nested
    inner class Ranking {

        @Test
        fun `ranked by the Scorer, bucket first`() {
            val k = kitchen {
                val spinach = ingredient("Spinach")
                val carrots = ingredient("Carrots")
                val corn = ingredient("Corn")
                stock(spinach, 200.0, useBy = today.plusDays(1))
                stock(carrots, 500.0)
                recipe("Burgers")
                recipe("Buttered corn", type = RecipeType.SIDE) { line(corn, 300.0, "g") }
                recipe("Glazed carrots", type = RecipeType.SIDE) { line(carrots, 300.0, "g") }
                recipe("Creamed spinach", type = RecipeType.SIDE) { line(spinach, 200.0, "g") }
            }
            val sides = suggest(k)
            sides.names() shouldBe listOf("Creamed spinach", "Glazed carrots", "Buttered corn")
            sides.map { it.scored.match.bucket } shouldBe listOf(Bucket.READY, Bucket.READY, Bucket.ALMOST)
            sides.first().scored.score.pointsFor(ScoreFactor.USE_SOON) shouldBe 22.5 // half the spinach, due tomorrow
        }

        @Test
        fun `sides are matched at the meal's portions`() {
            val k = kitchen {
                val carrots = ingredient("Carrots")
                stock(carrots, 300.0)
                recipe("Burgers")
                recipe("Glazed carrots", type = RecipeType.SIDE, servings = 4) { line(carrots, 400.0, "g") }
            }
            val line = suggest(k, portions = 2).single().scored.match.lines.single()
            line.status shouldBe LineStatus.InStock(300.0, 200.0, BaseUnit.GRAM)
            suggest(k, portions = 6).single().scored.match.bucket shouldBe Bucket.ALMOST
        }

        @Test
        fun `the order doesn't depend on the order of recipes`() {
            fun build(reversed: Boolean) = kitchen {
                recipe("Burgers")
                val names = listOf("Slaw", "Fries", "Pickles", "fries")
                (if (reversed) names.reversed() else names).forEach { recipe(it, type = RecipeType.SIDE) }
            }
            suggest(build(false)).names() shouldBe listOf("Fries", "fries", "Pickles", "Slaw")
            suggest(build(true)).names() shouldBe listOf("Fries", "fries", "Pickles", "Slaw")
        }
    }

    @Nested
    inner class MainsStock {

        @Test
        fun `an unplanned main takes its share of stock before the sides`() {
            val k = kitchen {
                val potato = ingredient("Potatoes")
                val cream = ingredient("Cream", baseUnit = BaseUnit.MILLILITRE)
                val chicken = ingredient("Chicken", protein = Protein.CHICKEN)
                stock(cream, 300.0)
                stock(chicken, 800.0)
                stock(potato, 800.0)
                recipe("Creamy chicken", servings = 2) {
                    line(chicken, 400.0, "g")
                    line(potato, 500.0, "g")
                    line(cream, 200.0, "ml")
                }
                val corn = ingredient("Corn")
                stock(corn, 1000.0)
                recipe("Creamed corn", type = RecipeType.SIDE, servings = 2) {
                    line(corn, 300.0, "g")
                    line(cream, 200.0, "ml")
                }
            }
            val line = suggest(k).single().scored.match.lines[1]
            line.status shouldBe LineStatus.Short(100.0, 200.0, BaseUnit.MILLILITRE)
        }

        @Test
        fun `a main already planned in the slot isn't counted twice`() {
            val k = kitchen {
                val cream = ingredient("Cream", baseUnit = BaseUnit.MILLILITRE)
                val chicken = ingredient("Chicken", protein = Protein.CHICKEN)
                val corn = ingredient("Corn")
                stock(cream, 300.0)
                stock(corn, 1000.0)
                val rice = ingredient("Rice")
                val main = recipe("Creamy chicken", servings = 2) {
                    line(chicken, 400.0, "g")
                    line(rice, 300.0, "g")
                    line(cream, 100.0, "ml")
                }
                recipe("Creamed corn", type = RecipeType.SIDE, servings = 2) {
                    line(corn, 300.0, "g")
                    line(cream, 200.0, "ml")
                }
                planned(main, on = today.plusDays(1), portions = 2)
            }
            val planned = suggest(k, date = today.plusDays(1)).single().scored.match.lines[1]
            planned.status shouldBe LineStatus.InStock(200.0, 200.0, BaseUnit.MILLILITRE)
            // In another slot the main would be cooked again, on top of the planned one.
            val elsewhere = suggest(k, date = today.plusDays(2)).single().scored.match.lines[1]
            elsewhere.status shouldBe LineStatus.Short(100.0, 200.0, BaseUnit.MILLILITRE)
        }
    }
}
