package com.asmahood.sous.engine.cook

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenBuilder
import com.asmahood.sous.engine.snapshot.KitchenBuilder.Part
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Cooking a line covered by a substitute deducts the substitute (#30 AC1, #229). */
class CookSubstituteDeductionTest {

    private val today = FIXTURE_TODAY

    private fun planOf(k: KitchenSnapshot, portions: Int = 4, edits: CookEdits = CookEdits.NONE) =
        CookDeductionPlanner.plan(k, listOf(CookDish(1, portions)), edits = edits)

    private fun DeductionLine.draws(): List<Pair<Long, Double>> = allocations.map { it.batchId to it.amount }

    /** Shallots (30 g each), onions and leeks (150 g each): 1 shallot = half an onion. */
    private class Alliums(b: KitchenBuilder) {
        val shallot = b.ingredient("Shallot").also { b.unit(it, "each", 30.0) }
        val onion = b.ingredient("Onion").also { b.unit(it, "each", 150.0) }
        val leek = b.ingredient("Leek").also { b.unit(it, "each", 150.0) }
    }

    private fun KitchenBuilder.alliums() = Alliums(this)

    // ---- Substitute deduction ----

    @Test
    fun `a substituted line deducts the substitute's part at its converted amount, not the original`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0) // 1
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            recipe("Vinaigrette") { line(a.shallot, 2.0, "each") }
        }
        val plan = planOf(k)
        val line = plan.lines.single()
        line.ingredient.name shouldBe "Onion"
        line.baseUnit shouldBe BaseUnit.GRAM
        line.recipeLineId shouldBe 1L
        line.scaled.source.ingredient.name shouldBe "Shallot"
        line.substitute.shouldNotBeNull().substitution.id shouldBe 1L
        line.recipeAmount shouldBe (150.0 plusOrMinus 1e-9)
        line.needed shouldBe line.recipeAmount
        line.edited shouldBe false
        line.short shouldBe 0.0
        line.draws() shouldContainExactly listOf(1L to 150.0)
        plan.batches.single().amountAfter shouldBe (50.0 plusOrMinus 1e-9)
        plan.substitutions shouldBe mapOf(1L to 1L)
        plan.hasShortfall shouldBe false
    }

    @Test
    fun `a line whose own ingredient is in stock isn't substituted`() {
        val k = kitchen {
            val a = alliums()
            stock(a.shallot, 60.0)
            stock(a.onion, 200.0)
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            recipe("Vinaigrette") { line(a.shallot, 2.0, "each") }
        }
        val plan = planOf(k)
        plan.lines.single().ingredient.name shouldBe "Shallot"
        plan.lines.single().substitute.shouldBeNull()
        plan.substitutions.shouldBeEmpty()
    }

    @Test
    fun `a multi-part substitute deducts every part, one line each in part order`() {
        val k = kitchen {
            val buttermilk = ingredient("Buttermilk", baseUnit = BaseUnit.MILLILITRE)
            val milk = ingredient("Milk", baseUnit = BaseUnit.MILLILITRE)
            val lemon = ingredient("Lemon juice", baseUnit = BaseUnit.MILLILITRE)
            stock(milk, 1000.0) // 1
            stock(lemon, 100.0) // 2
            substitution(buttermilk, 240.0, "ml", Part(milk, 225.0, "ml"), Part(lemon, 15.0, "ml"))
            recipe("Pancakes") { line(buttermilk, 480.0, "ml") }
        }
        val plan = planOf(k)
        plan.lines.map { it.ingredient.name } shouldContainExactly listOf("Milk", "Lemon juice")
        plan.lines.map { it.recipeLineId } shouldContainExactly listOf(1L, 1L)
        plan.lines[0].needed shouldBe (450.0 plusOrMinus 1e-9)
        plan.lines[1].needed shouldBe (30.0 plusOrMinus 1e-9)
        plan.batches.map { it.batch.id to it.amountAfter } shouldBe listOf(1L to 550.0, 2L to 70.0)
        plan.substitutions shouldBe mapOf(1L to 1L)
    }

    @Test
    fun `parts deduct the line's exact scaled amount, not the rounded count shown`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 300.0)
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            recipe("Vinaigrette", servings = 4) { line(a.shallot, 3.0, "each") }
        }
        // 2 portions: 1.5 shallots, shown as 2.
        val line = planOf(k, portions = 2).lines.single()
        line.recipeAmount shouldBe (112.5 plusOrMinus 1e-9) // 1.5 shallots = 0.75 onion
    }

    @Test
    fun `a substitute part draws from its pool in the usual order and marks a partly used batch opened`() {
        val k = kitchen {
            val shallot = ingredient("Shallot")
            val cream = ingredient("Cream", baseUnit = BaseUnit.MILLILITRE, openedDays = 5)
            stock(cream, 100.0, useBy = today.plusDays(9)) // 1
            stock(cream, 100.0, useBy = today.plusDays(2)) // 2
            substitution(shallot, 100.0, "g", Part(cream, 100.0, "ml"))
            recipe("Sauce") { line(shallot, 150.0, "g") }
        }
        val plan = planOf(k)
        val line = plan.lines.single()
        line.draws() shouldContainExactly listOf(2L to 100.0, 1L to 50.0)
        line.allocations.last().marksOpened shouldBe true
        plan.batches.last().opened.shouldNotBeNull()
    }

    @Test
    fun `substitute parts draw after the recipe's own lines`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0)
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            // The shallot line comes first, but the onion line takes its onion first.
            recipe("Soup") {
                line(a.shallot, 2.0, "each")
                line(a.onion, 1.0, "each")
            }
        }
        val plan = planOf(k)
        // The onion line takes 150 g of the 200 g: the 50 g left can't cover the shallots.
        plan.lines.map { it.ingredient.name } shouldContainExactly listOf("Shallot", "Onion")
        plan.lines[0].substitute.shouldBeNull()
        plan.lines[0].short shouldBe (60.0 plusOrMinus 1e-9)
        plan.lines[1].draws() shouldContainExactly listOf(1L to 150.0)
        plan.substitutions.shouldBeEmpty()
    }

    @Test
    fun `substitute parts draw after own lines even when stock comes up short later`() {
        lateinit var line1: RecipeIngredient
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 300.0) // 1
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            recipe("Soup") {
                line1 = line(a.shallot, 2.0, "each")
                line(a.onion, 1.0, "each")
            }
        }
        // The user says they used more onion for the onion line than the recipe asks.
        val plan = planOf(k, edits = CookEdits(amounts = mapOf(2L to 250.0)))
        plan.lines.map { it.ingredient.name } shouldContainExactly listOf("Onion", "Onion")
        val (sub, own) = plan.lines
        sub.recipeLineId shouldBe line1.id
        own.draws() shouldContainExactly listOf(1L to 250.0)
        sub.draws() shouldContainExactly listOf(1L to 50.0)
        sub.short shouldBe (100.0 plusOrMinus 1e-9)
        plan.hasShortfall shouldBe true
    }

    // ---- Choices and edits ----

    @Test
    fun `an edit picks another in-stock substitute`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0, useBy = today.plusDays(1))
            stock(a.leek, 200.0, useBy = today.plusDays(5))
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            substitution(a.shallot, 1.0, "each", Part(a.leek, 0.5, "each"))
            recipe("Vinaigrette") { line(a.shallot, 2.0, "each") }
        }
        planOf(k).lines.single().ingredient.name shouldBe "Onion"
        val plan = planOf(k, edits = CookEdits(substitutions = mapOf(1L to 2L)))
        plan.lines.single().ingredient.name shouldBe "Leek"
        plan.substitutions shouldBe mapOf(1L to 2L)
    }

    @Test
    fun `an edit to null keeps the original, which comes up short`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0)
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            recipe("Vinaigrette") { line(a.shallot, 2.0, "each") }
        }
        val plan = planOf(k, edits = CookEdits(substitutions = mapOf(1L to null)))
        val line = plan.lines.single()
        line.ingredient.name shouldBe "Shallot"
        line.substitute.shouldBeNull()
        line.short shouldBe (60.0 plusOrMinus 1e-9)
        plan.substitutions.shouldBeEmpty()
    }

    @Test
    fun `a planned meal uses its saved substitution`() {
        lateinit var meal: Meal
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0, useBy = today.plusDays(1))
            stock(a.leek, 200.0, useBy = today.plusDays(5))
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            val leek = substitution(a.shallot, 1.0, "each", Part(a.leek, 0.5, "each"))
            lateinit var line: RecipeIngredient
            val recipe = recipe("Vinaigrette", servings = 2) { line = line(a.shallot, 2.0, "each") }
            meal = planned(recipe, on = today, portions = 2)
            mealSubstitution(meal, line, leek)
        }
        val plan = CookDeductionPlanner.planMeal(k, meal.id)
        plan.lines.single().ingredient.name shouldBe "Leek"
        plan.substitutions shouldBe mapOf(1L to 2L)
    }

    @Test
    fun `an amount edit on a substituted line sets the first part and scales the others`() {
        val k = kitchen {
            val buttermilk = ingredient("Buttermilk", baseUnit = BaseUnit.MILLILITRE)
            val milk = ingredient("Milk", baseUnit = BaseUnit.MILLILITRE)
            val lemon = ingredient("Lemon juice", baseUnit = BaseUnit.MILLILITRE)
            stock(milk, 1000.0)
            stock(lemon, 100.0)
            substitution(buttermilk, 240.0, "ml", Part(milk, 225.0, "ml"), Part(lemon, 15.0, "ml"))
            recipe("Pancakes") { line(buttermilk, 240.0, "ml") }
        }
        val plan = planOf(k, edits = CookEdits(amounts = mapOf(1L to 450.0)))
        plan.lines.map { it.needed } shouldContainExactly listOf(450.0, 30.0)
        plan.lines.map { it.recipeAmount } shouldContainExactly listOf(225.0, 15.0)
        plan.lines.all { it.edited } shouldBe true
    }

    @Test
    fun `an amount edit on a substitute whose first part is nothing sets that part alone`() {
        val k = kitchen {
            val buttermilk = ingredient("Buttermilk", baseUnit = BaseUnit.MILLILITRE)
            val salt = ingredient("Salt", baseUnit = BaseUnit.GRAM)
            val milk = ingredient("Milk", baseUnit = BaseUnit.MILLILITRE)
            stock(salt, 100.0)
            stock(milk, 1000.0)
            substitution(buttermilk, 240.0, "ml", Part(salt, 0.0, "g"), Part(milk, 240.0, "ml"))
            recipe("Pancakes") { line(buttermilk, 240.0, "ml") }
        }
        val plan = planOf(k, edits = CookEdits(amounts = mapOf(1L to 2.0)))
        plan.lines.map { it.needed } shouldContainExactly listOf(2.0, 240.0)
        plan.lines.all { it.edited } shouldBe true
    }

    // ---- Optional lines ----

    @Test
    fun `an unused optional substituted line has would-be draws and isn't recorded`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0)
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            recipe("Vinaigrette") { line(a.shallot, 2.0, "each", optional = true) }
        }
        val unused = planOf(k)
        unused.lines.shouldBeEmpty()
        val wouldBe = unused.optionalLines.single()
        wouldBe.used shouldBe false
        wouldBe.ingredient.name shouldBe "Onion"
        wouldBe.substitute.shouldNotBeNull()
        wouldBe.allocated shouldBe (150.0 plusOrMinus 1e-9)
        unused.batches.shouldBeEmpty()
        unused.substitutions.shouldBeEmpty()

        val used = planOf(k, edits = CookEdits(usedOptional = setOf(1L)))
        used.lines.single().ingredient.name shouldBe "Onion"
        used.lines.single().optional shouldBe true
        used.optionalLines.shouldBeEmpty()
        used.substitutions shouldBe mapOf(1L to 1L)
    }

    @Test
    fun `used optional substitute parts draw after required ones, and unused ones after both`() {
        val k = kitchen {
            val a = alliums()
            val chive = ingredient("Chive").also { unit(it, "each", 30.0) }
            stock(a.onion, 200.0) // 1
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            substitution(chive, 1.0, "each", Part(a.onion, 0.5, "each"))
            recipe("Salad") {
                line(chive, 1.0, "each", optional = true) // 75 g of onion
                line(a.shallot, 2.0, "each") // 150 g of onion
            }
        }
        val plan = planOf(k, edits = CookEdits(usedOptional = setOf(1L)))
        val required = plan.lines.first { !it.optional }
        required.draws() shouldContainExactly listOf(1L to 150.0)
        // The matcher covers the chive only if 75 g are left after the shallot: they aren't.
        plan.lines.filter { it.optional }.map { it.ingredient.name } shouldContainExactly listOf("Chive")
    }

    // ---- Staples and lines without an amount ----

    @Test
    fun `a level-tracked part is listed with the staples, not deducted`() {
        val k = kitchen {
            val a = alliums()
            val powder = staple("Onion powder")
            stock(powder, level = Level.LOW)
            substitution(a.shallot, 1.0, "each", Part(powder, 1.0, "tsp"))
            recipe("Rub") { line(a.shallot, 2.0, "each") }
        }
        val plan = planOf(k)
        plan.lines.shouldBeEmpty()
        val staple = plan.staples.single()
        staple.ingredient.name shouldBe "Onion powder"
        staple.recipeLineIds shouldContainExactly listOf(1L)
        staple.optional shouldBe false
        staple.level shouldBe Level.LOW
        plan.substitutions shouldBe mapOf(1L to 1L)
    }

    @Test
    fun `an out staple line covered by an exact substitute deducts it and leaves the staples`() {
        lateinit var vinegar: Ingredient
        val k = kitchen {
            vinegar = ingredient(
                "Vinegar",
                trackingMode = TrackingMode.LEVEL,
                baseUnit = BaseUnit.MILLILITRE,
                usualLocation = Location.PANTRY,
                neverExpires = true,
            )
            val lemon = ingredient("Lemon juice", baseUnit = BaseUnit.MILLILITRE)
            stock(vinegar, level = Level.OUT)
            stock(lemon, 100.0)
            substitution(vinegar, 15.0, "ml", Part(lemon, 15.0, "ml"))
            recipe("Dressing") { line(vinegar, 30.0, "ml") }
        }
        val plan = planOf(k)
        plan.staples.shouldBeEmpty()
        plan.lines.single().ingredient.name shouldBe "Lemon juice"
        plan.lines.single().needed shouldBe (30.0 plusOrMinus 1e-9)
    }

    @Test
    fun `a to-taste substituted line deducts nothing and is listed with its substitute`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0)
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            recipe("Vinaigrette") { line(a.shallot) }
        }
        val plan = planOf(k)
        plan.lines.shouldBeEmpty()
        plan.batches.shouldBeEmpty()
        val skipped = plan.notDeducted.single()
        skipped.reason shouldBe SkipReason.ToTaste
        skipped.substitute.shouldNotBeNull().substitution.id shouldBe 1L
        plan.substitutions shouldBe mapOf(1L to 1L)
    }

    @Test
    fun `an unconverted substituted line is listed as unconverted`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0)
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            recipe("Vinaigrette") { line(a.shallot, 2.0, "bunch") }
        }
        val skipped = planOf(k).notDeducted.single()
        skipped.reason shouldBe SkipReason.Unconverted("bunch")
        skipped.substitute.shouldNotBeNull()
    }
}
