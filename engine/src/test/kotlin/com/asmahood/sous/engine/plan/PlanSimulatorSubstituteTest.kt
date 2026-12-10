package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.grocery.BuyOriginal
import com.asmahood.sous.engine.grocery.SubstituteCover
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenBuilder
import com.asmahood.sous.engine.snapshot.KitchenBuilder.Part
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** [PlanSimulator] covering planned meals' lines with in-stock substitutes (#30 AC1, AC3, AC4). */
class PlanSimulatorSubstituteTest {

    private val today = FIXTURE_TODAY

    /** Shallots (30 g each) and onions (150 g each): 1 shallot = half an onion. Ids 1, 2. */
    private class Alliums(b: KitchenBuilder) {
        val shallot = b.ingredient("Shallot").also { b.unit(it, "each", 30.0) }
        val onion = b.ingredient("Onion").also { b.unit(it, "each", 150.0) }
    }

    private fun KitchenBuilder.alliums() = Alliums(this)

    private fun PlanSimulation.reserved(): List<Triple<Long, Long, Double>> =
        reservations.map { Triple(it.mealId, it.batchId, it.amount) }

    // ---- Coverage (AC1) ----

    @Test
    fun `a missing line is covered by a substitute and reserves its batches`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 100.0, useBy = today.plusDays(2)) // 1
            stock(a.onion, 200.0, useBy = today.plusDays(1)) // 2
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            val vinaigrette = recipe("Vinaigrette", servings = 2) { line(a.shallot, 2.0, "each") }
            planned(vinaigrette, on = today.plusDays(1))
        }
        val sim = PlanSimulator.simulate(k)
        sim.shortfalls.shouldBeEmpty()
        // 60 g shallot = 2 shallots = 1 onion = 150 g, earliest use-by first.
        sim.reserved() shouldBe listOf(Triple(1L, 2L, 150.0))
        sim.reservations.single().ingredientId shouldBe 2
        sim.covers shouldBe listOf(
            SubstituteCover(mealId = 1, ingredientId = 1, substituteIds = listOf(2), substitutionId = 1, shortfall = 60.0),
        )
        sim.coversOf(1) shouldBe sim.covers
        sim.coversOf(2).shouldBeEmpty()
        sim.availableNow(2).amount shouldBe (150.0 plusOrMinus 1e-9)
        sim.frozenDraws.shouldBeEmpty()
    }

    @Test
    fun `not enough of the substitute leaves the shortfall and reserves nothing of it`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 100.0)
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            planned(recipe("Vinaigrette", servings = 2) { line(a.shallot, 2.0, "each") }, on = today)
        }
        val sim = PlanSimulator.simulate(k)
        sim.shortfalls shouldBe listOf(Shortfall(mealId = 1, ingredientId = 1, needed = 60.0, missing = 60.0))
        sim.reservations.shouldBeEmpty()
        sim.covers.shouldBeEmpty()
    }

    @Test
    fun `a short line is covered whole and gives its own stock back`() {
        val k = kitchen {
            val a = alliums()
            stock(a.shallot, 20.0) // 1
            stock(a.onion, 200.0) // 2
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            val salad = recipe("Salad", servings = 2) { line(a.shallot, 60.0, "g") }
            planned(salad, on = today)
            planned(recipe("Dressing", servings = 2) { line(a.shallot, 20.0, "g") }, on = today.plusDays(1))
        }
        val sim = PlanSimulator.simulate(k)
        // The salad uses onion; the shallot it gave back goes to the dressing.
        sim.reserved() shouldBe listOf(Triple(1L, 2L, 150.0), Triple(2L, 1L, 20.0))
        sim.shortfalls.shouldBeEmpty()
        sim.covers.single().shortfall shouldBe (40.0 plusOrMinus 1e-9)
    }

    @Test
    fun `a slightly short line keeps its own ingredient and its small shortfall`() {
        val k = kitchen {
            val a = alliums()
            stock(a.shallot, 50.0)
            stock(a.onion, 1000.0)
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            planned(recipe("Salad", servings = 2) { line(a.shallot, 60.0, "g") }, on = today)
        }
        val sim = PlanSimulator.simulate(k)
        sim.reserved() shouldBe listOf(Triple(1L, 1L, 50.0))
        sim.shortfalls.single().missing shouldBe (10.0 plusOrMinus 1e-9)
        sim.covers.shouldBeEmpty()
    }

    @Test
    fun `the meal's own lines take stock before substitutes do`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0)
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            planned(
                recipe("Soup", servings = 2) {
                    line(a.shallot, 60.0, "g")
                    line(a.onion, 100.0, "g")
                },
                on = today,
            )
        }
        val sim = PlanSimulator.simulate(k)
        sim.reserved() shouldBe listOf(Triple(1L, 1L, 100.0))
        sim.shortfalls.single().ingredientId shouldBe 1
        sim.covers.shouldBeEmpty()
    }

    // ---- Multi-part (AC4) and level parts ----

    @Test
    fun `a multi-part substitution covers only when every part is in stock`() {
        fun buttermilk(lemon: Double) = kitchen {
            val buttermilk = ingredient("Buttermilk")
            val milk = ingredient("Milk")
            val juice = ingredient("Lemon juice")
            stock(milk, 500.0) // 1
            stock(juice, lemon) // 2
            substitution(buttermilk, 250.0, "g", Part(milk, 240.0, "g"), Part(juice, 15.0, "g"))
            planned(recipe("Pancakes", servings = 2) { line(buttermilk, 250.0, "g") }, on = today)
        }
        val covered = PlanSimulator.simulate(buttermilk(lemon = 30.0))
        covered.shortfalls.shouldBeEmpty()
        covered.reserved() shouldBe listOf(Triple(1L, 1L, 240.0), Triple(1L, 2L, 15.0))
        covered.covers.single().substituteIds shouldBe listOf(2L, 3L)

        val notCovered = PlanSimulator.simulate(buttermilk(lemon = 10.0))
        notCovered.shortfalls.single().ingredientId shouldBe 1
        notCovered.reservations.shouldBeEmpty()
    }

    @Test
    fun `a level-tracked part covers when it isn't out and reserves nothing`() {
        fun withOil(level: Level) = kitchen {
            val butter = ingredient("Butter")
            val oil = staple("Olive oil")
            stock(oil, level = level)
            substitution(butter, 10.0, "g", Part(oil, 10.0, "ml"))
            planned(recipe("Eggs", servings = 2) { line(butter, 20.0, "g") }, on = today)
        }
        val low = PlanSimulator.simulate(withOil(Level.LOW))
        low.shortfalls.shouldBeEmpty()
        low.reservations.shouldBeEmpty()
        low.covers.single().substituteIds shouldBe listOf(2L)
        PlanSimulator.simulate(withOil(Level.OUT)).shortfalls.single().ingredientId shouldBe 1
    }

    // ---- Choice (AC3) ----

    private fun twoSubstitutes(choose: Int? = null) = kitchen {
        val a = alliums()
        val leek = ingredient("Leek").also { unit(it, "each", 150.0) }
        stock(a.onion, 200.0, useBy = today.plusDays(5)) // 1
        stock(leek, 200.0, useBy = today.plusDays(2)) // 2
        val byOnion = substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
        val byLeek = substitution(a.shallot, 1.0, "each", Part(leek, 0.5, "each"))
        lateinit var line: com.asmahood.sous.engine.model.RecipeIngredient
        val recipe = recipe("Vinaigrette", servings = 2) { line = line(a.shallot, 2.0, "each") }
        val meal = planned(recipe, on = today)
        when (choose) {
            1 -> mealSubstitution(meal, line, byOnion)
            2 -> mealSubstitution(meal, line, byLeek)
            0 -> mealSubstitution(meal, line, substitution = null)
        }
    }

    @Test
    fun `the substitute with the earliest use-by is used`() {
        val sim = PlanSimulator.simulate(twoSubstitutes())
        sim.covers.single().substitutionId shouldBe 2
        sim.reserved() shouldBe listOf(Triple(1L, 2L, 150.0))
    }

    @Test
    fun `the meal's saved choice wins`() {
        val chosen = PlanSimulator.simulate(twoSubstitutes(choose = 1))
        chosen.covers.single().substitutionId shouldBe 1
        chosen.reserved() shouldBe listOf(Triple(1L, 1L, 150.0))
    }

    @Test
    fun `a meal that saved the original has no substitute and a shortfall`() {
        val sim = PlanSimulator.simulate(twoSubstitutes(choose = 0))
        sim.covers.shouldBeEmpty()
        sim.reservations.shouldBeEmpty()
        sim.shortfalls.single().ingredientId shouldBe 1
    }

    @Test
    fun `a pick of a hidden substitution falls back to the earliest use-by`() {
        val k = twoSubstitutes(choose = 2)
        val hidden = k.copy(substitutions = k.substitutions.map { if (it.id == 2L) it.copy(hidden = true) else it })
        PlanSimulator.simulate(hidden).covers.single().substitutionId shouldBe 1
    }

    @Test
    fun `a hidden substitution doesn't cover`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0)
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"), hidden = true)
            planned(recipe("Vinaigrette", servings = 2) { line(a.shallot, 2.0, "each") }, on = today)
        }
        PlanSimulator.simulate(k).covers.shouldBeEmpty()
    }

    // ---- Cooking order and batches ----

    @Test
    fun `an earlier meal takes the substitute first`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0)
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            val vinaigrette = recipe("Vinaigrette", servings = 2) { line(a.shallot, 2.0, "each") }
            planned(vinaigrette, on = today.plusDays(2)) // 1
            planned(vinaigrette, on = today.plusDays(1)) // 2
        }
        val sim = PlanSimulator.simulate(k)
        sim.covers.map { it.mealId } shouldBe listOf(2L)
        sim.shortfalls.map { it.mealId } shouldBe listOf(1L)
    }

    @Test
    fun `a frozen part is a frozen draw and a part expired by the meal's date isn't used`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 500.0, useBy = today.plusDays(1)) // 1: gone by the meal
            stock(a.onion, 100.0, useBy = today.plusDays(9)) // 2
            stock(a.onion, 100.0, location = Location.FREEZER, useBy = today.plusDays(90)) // 3
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            planned(recipe("Vinaigrette", servings = 2) { line(a.shallot, 2.0, "each") }, on = today.plusDays(3))
        }
        val sim = PlanSimulator.simulate(k)
        sim.reserved() shouldBe listOf(Triple(1L, 2L, 100.0), Triple(1L, 3L, 50.0))
        sim.frozenDraws shouldBe listOf(FrozenDraw(mealId = 1, ingredientId = 2, amount = 50.0))
    }

    @Test
    fun `a substituted line's frozen draw is given back`() {
        val k = kitchen {
            val a = alliums()
            stock(a.shallot, 10.0, location = Location.FREEZER, useBy = today.plusDays(90)) // 1
            stock(a.onion, 200.0) // 2
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            planned(recipe("Vinaigrette", servings = 2) { line(a.shallot, 2.0, "each") }, on = today)
        }
        val sim = PlanSimulator.simulate(k)
        sim.reserved() shouldBe listOf(Triple(1L, 2L, 150.0))
        sim.frozenDraws.shouldBeEmpty()
        sim.availableNow(1).frozenAmount shouldBe 10.0
    }

    @Test
    fun `two lines of the same ingredient in a meal share one cover`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 400.0)
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            val main = recipe("Steak", servings = 2) { line(a.shallot, 1.0, "each") }
            val side = recipe("Salad", servings = 2) { line(a.shallot, 2.0, "each") }
            planned(main, on = today, sides = listOf(side))
        }
        val sim = PlanSimulator.simulate(k)
        sim.shortfalls.shouldBeEmpty()
        sim.reserved() shouldBe listOf(Triple(1L, 1L, 225.0))
        sim.covers shouldBe listOf(
            SubstituteCover(mealId = 1, ingredientId = 1, substituteIds = listOf(2), substitutionId = 1, shortfall = 90.0),
        )
    }

    // ---- Buy the original ----

    @Test
    fun `a buy-original need stays short but its would-be cover is reported`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0)
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            val vinaigrette = recipe("Vinaigrette", servings = 2) { line(a.shallot, 2.0, "each") }
            planned(vinaigrette, on = today) // 1
            planned(vinaigrette, on = today.plusDays(1)) // 2
        }
        val sim = PlanSimulator.simulate(k, buyOriginal = setOf(BuyOriginal(mealId = 1, ingredientId = 1)))
        sim.shortfalls shouldBe listOf(Shortfall(mealId = 1, ingredientId = 1, needed = 60.0, missing = 60.0))
        // Meal 1 reserves no onion, so meal 2 gets it.
        sim.reserved() shouldBe listOf(Triple(2L, 1L, 150.0))
        sim.covers.map { it.mealId } shouldBe listOf(1L, 2L)
        sim.availableNow(2).amount shouldBe (50.0 plusOrMinus 1e-9)
    }

    // ---- "To taste" lines and OUT staples (#251) ----

    /** Lemon (id 1) to taste, which lime (id 2) stands in for; lime stock [lime] g if set. */
    private fun lemonToTaste(lime: Double? = 20.0, lemon: Double? = null, optional: Boolean = false) = kitchen {
        val lemonIngredient = ingredient("Lemon")
        val limeIngredient = ingredient("Lime")
        lime?.let { stock(limeIngredient, it) }
        lemon?.let { stock(lemonIngredient, it) }
        substitution(lemonIngredient, 1.0, "g", Part(limeIngredient, 1.0, "g"))
        planned(recipe("Fish", servings = 2) { line(lemonIngredient, optional = optional) }, on = today.plusDays(1))
    }

    @Test
    fun `a to taste line with no stock is covered by a present substitute and reserves nothing`() {
        val sim = PlanSimulator.simulate(lemonToTaste())
        sim.covers shouldBe listOf(
            SubstituteCover(mealId = 1, ingredientId = 1, substituteIds = listOf(2), substitutionId = 1, shortfall = null),
        )
        sim.reservations.shouldBeEmpty()
        sim.shortfalls.shouldBeEmpty()
    }

    @Test
    fun `a to taste line is covered by any stock of the substitute`() {
        PlanSimulator.simulate(lemonToTaste(lime = 0.5)).covers.single().substituteIds shouldBe listOf(2L)
        PlanSimulator.simulate(lemonToTaste(lime = null)).covers.shouldBeEmpty()
    }

    @Test
    fun `a to taste line with stock of its own, or an optional one, isn't covered`() {
        PlanSimulator.simulate(lemonToTaste(lemon = 5.0)).covers.shouldBeEmpty()
        PlanSimulator.simulate(lemonToTaste(optional = true)).covers.shouldBeEmpty()
    }

    @Test
    fun `stock expired by the meal's date doesn't count as present`() {
        val k = kitchen {
            val lemon = ingredient("Lemon")
            val lime = ingredient("Lime")
            stock(lemon, 50.0, useBy = today)
            stock(lime, 20.0)
            substitution(lemon, 1.0, "g", Part(lime, 1.0, "g"))
            planned(recipe("Fish", servings = 2) { line(lemon) }, on = today.plusDays(1))
        }
        PlanSimulator.simulate(k).covers.single().ingredientId shouldBe 1
    }

    @Test
    fun `a to taste line counts what its meal reserved as present`() {
        val k = kitchen {
            val lemon = ingredient("Lemon")
            val lime = ingredient("Lime")
            stock(lemon, 50.0)
            stock(lime, 20.0)
            substitution(lemon, 1.0, "g", Part(lime, 1.0, "g"))
            val fish = recipe("Fish", servings = 2) {
                line(lemon)
                line(lemon, 50.0, "g")
            }
            planned(fish, on = today, portions = 2)
            planned(recipe("Tart", servings = 2) { line(lemon) }, on = today.plusDays(1))
        }
        val sim = PlanSimulator.simulate(k)
        // The fish took all the lemon, so only the tart has none.
        sim.covers.map { it.mealId } shouldBe listOf(2L)
        sim.reserved() shouldBe listOf(Triple(1L, 1L, 50.0))
    }

    @Test
    fun `a to taste line after a measured one that took all its stock is covered`() {
        val k = kitchen {
            val lemon = ingredient("Lemon")
            val lime = ingredient("Lime")
            stock(lemon, 50.0)
            stock(lime, 20.0)
            substitution(lemon, 1.0, "g", Part(lime, 1.0, "g"))
            val fish = recipe("Fish", servings = 2) {
                line(lemon, 50.0, "g")
                line(lemon)
            }
            planned(fish, on = today, portions = 2)
        }
        val sim = PlanSimulator.simulate(k)
        sim.covers.single().shortfall shouldBe null
        sim.reserved() shouldBe listOf(Triple(1L, 1L, 50.0))
    }

    @Test
    fun `a presence cover is dropped when a later meal takes all of the substitute`() {
        fun limeFor(laterMeal: Double) = kitchen {
            val lemon = ingredient("Lemon")
            val lime = ingredient("Lime")
            stock(lime, 20.0)
            substitution(lemon, 1.0, "g", Part(lime, 1.0, "g"))
            planned(recipe("Fish", servings = 2) { line(lemon) }, on = today.plusDays(1))
            planned(recipe("Ceviche", servings = 2) { line(lime, laterMeal, "g") }, on = today.plusDays(2), portions = 2)
        }
        PlanSimulator.simulate(limeFor(20.0)).covers.shouldBeEmpty()
        PlanSimulator.simulate(limeFor(15.0)).covers.single().mealId shouldBe 1
    }

    @Test
    fun `an unconverted line is covered like a to taste one`() {
        val k = kitchen {
            val lemon = ingredient("Lemon")
            val lime = ingredient("Lime")
            stock(lime, 20.0)
            substitution(lemon, 1.0, "g", Part(lime, 1.0, "g"))
            planned(recipe("Fish", servings = 2) { line(lemon, 1.0, "squeeze") }, on = today)
        }
        val sim = PlanSimulator.simulate(k)
        sim.covers.single().shortfall shouldBe null
        sim.reservations.shouldBeEmpty()
    }

    @Test
    fun `a level-tracked part covers a to taste line unless it's out`() {
        fun withOil(level: Level) = kitchen {
            val butter = ingredient("Butter")
            val oil = staple("Olive oil")
            stock(oil, level = level)
            substitution(butter, 10.0, "g", Part(oil, 10.0, "ml"))
            planned(recipe("Eggs", servings = 2) { line(butter) }, on = today)
        }
        PlanSimulator.simulate(withOil(Level.LOW)).covers.single().substituteIds shouldBe listOf(2L)
        PlanSimulator.simulate(withOil(Level.OUT)).covers.shouldBeEmpty()
    }

    /** Paprika (a staple, id 1) at [level] (none: never stocked) in a rub line of [amount] g, chili (id 2) in stock. */
    private fun paprika(level: Level? = null, amount: Double? = null, optional: Boolean = false) = kitchen {
        val paprika = staple("Paprika")
        val chili = ingredient("Chili powder")
        level?.let { stock(paprika, level = it) }
        stock(chili, 50.0)
        substitution(paprika, 1.0, "g", Part(chili, 0.5, "g"))
        val rub = recipe("Rub", servings = 2) { line(paprika, amount, amount?.let { "g" }, optional = optional) }
        planned(rub, on = today, portions = 4)
    }

    @Test
    fun `an out staple is covered, and a measured line reserves its exact part scaled`() {
        val toTaste = PlanSimulator.simulate(paprika())
        toTaste.covers shouldBe listOf(
            SubstituteCover(mealId = 1, ingredientId = 1, substituteIds = listOf(2), substitutionId = 1, shortfall = null),
        )
        toTaste.reservations.shouldBeEmpty()

        val measured = PlanSimulator.simulate(paprika(level = Level.OUT, amount = 10.0))
        measured.covers.single().shortfall shouldBe null
        // 10 g for 2 servings at 4 portions = 20 g of paprika = 10 g of chili.
        measured.reservations.map { it.ingredientId to it.amount } shouldBe listOf(2L to 10.0)
        measured.shortfalls.shouldBeEmpty()
    }

    @Test
    fun `a low staple, or an optional out one, isn't covered`() {
        PlanSimulator.simulate(paprika(level = Level.LOW, amount = 10.0)).covers.shouldBeEmpty()
        PlanSimulator.simulate(paprika(optional = true)).covers.shouldBeEmpty()
    }

    @Test
    fun `a buy-original to taste need reports its cover`() {
        val sim = PlanSimulator.simulate(lemonToTaste(), buyOriginal = setOf(BuyOriginal(mealId = 1, ingredientId = 1)))
        sim.covers.single().shortfall shouldBe null
        sim.reservations.shouldBeEmpty()
        sim.shortfalls.shouldBeEmpty()
    }

    @Test
    fun `a to taste line and a measured line of the same ingredient share one cover`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 400.0)
            substitution(a.shallot, 1.0, "each", Part(a.onion, 0.5, "each"))
            val salad = recipe("Salad", servings = 2) {
                line(a.shallot)
                line(a.shallot, 2.0, "each")
            }
            planned(salad, on = today)
        }
        val sim = PlanSimulator.simulate(k)
        sim.covers shouldBe listOf(
            SubstituteCover(mealId = 1, ingredientId = 1, substituteIds = listOf(2), substitutionId = 1, shortfall = 60.0),
        )
        sim.reserved() shouldBe listOf(Triple(1L, 1L, 150.0))
        sim.shortfalls.shouldBeEmpty()
    }
}
