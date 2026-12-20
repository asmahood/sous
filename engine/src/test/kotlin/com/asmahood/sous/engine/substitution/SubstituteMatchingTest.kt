package com.asmahood.sous.engine.substitution

import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.match.TonightCaveat
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.Substitution
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenBuilder
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test

class SubstituteMatchingTest {

    private val today = FIXTURE_TODAY

    private fun match(k: KitchenSnapshot, chosen: Map<Long, Long?> = emptyMap(), forMealId: Long? = null): RecipeMatch =
        Matcher.match(k, PlanSimulator.simulate(k), recipeId = 1, portions = 4, forMealId = forMealId, chosen = chosen)!!

    private fun RecipeMatch.substitute(index: Int = 0): LineStatus.Substitute =
        lines[index].status.shouldBeInstanceOf<LineStatus.Substitute>()

    /** Shallots (30 g each) and onions (150 g each): 1 shallot = half an onion. */
    private class Alliums(b: KitchenBuilder) {
        val shallot = b.ingredient("Shallot").also { b.unit(it, "each", 30.0) }
        val onion = b.ingredient("Onion").also { b.unit(it, "each", 150.0) }
        val leek = b.ingredient("Leek").also { b.unit(it, "each", 150.0) }
    }

    private fun KitchenBuilder.alliums() = Alliums(this)

    // ---- Coverage (AC1) ----

    @Test
    fun `a missing line is covered by a substitute in stock at the substitution's ratio`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0)
            substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 0.5, "each"), note = "Milder")
            recipe("Vinaigrette") { line(a.shallot, 2.0, "each") }
        }
        val m = match(k)
        val sub = m.substitute()
        sub.option.substitution.id shouldBe 1
        sub.option.reversed shouldBe false
        sub.note shouldBe "Milder"
        sub.original shouldBe LineStatus.Missing
        sub.alternatives.shouldBeEmpty()
        val part = sub.parts.single()
        part.ingredient.name shouldBe "Onion"
        part.amount!! shouldBe (150.0 plusOrMinus 1e-9)
        part.baseUnit shouldBe BaseUnit.GRAM
        part.writtenAmount!! shouldBe (1.0 plusOrMinus 1e-9)
        part.unit shouldBe "each"
        part.level.shouldBeNull()
        part.needsThaw shouldBe false
        m.lines.single().countsAsMissing shouldBe false
        m.lines.single().needsThaw shouldBe false
        m.missing.shouldBeEmpty()
        m.bucket shouldBe Bucket.READY
        m.caveats.shouldBeEmpty()
    }

    @Test
    fun `not enough of the substitute leaves the line missing`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 100.0)
            substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 0.5, "each"))
            recipe("Vinaigrette") { line(a.shallot, 2.0, "each") }
        }
        val m = match(k)
        m.lines.single().status shouldBe LineStatus.Missing
        m.bucket shouldBe Bucket.ALMOST
    }

    @Test
    fun `a short line is covered whole and gives back its own stock`() {
        val k = kitchen {
            val a = alliums()
            val chives = ingredient("Chives")
            stock(a.shallot, 20.0)
            stock(a.onion, 200.0)
            substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 0.5, "each"))
            substitution(chives, 10.0, "g", KitchenBuilder.Part(a.shallot, 20.0, "g"))
            recipe("Salad") {
                line(a.shallot, 60.0, "g")
                line(chives, 10.0, "g")
            }
        }
        val m = match(k)
        m.substitute(0).original shouldBe LineStatus.Short(have = 20.0, needed = 60.0, BaseUnit.GRAM)
        m.substitute(0).parts.single().amount!! shouldBe (150.0 plusOrMinus 1e-9)
        // The 20 g of shallot the short line gave back covers the chives.
        m.substitute(1).parts.single().ingredient.name shouldBe "Shallot"
        m.bucket shouldBe Bucket.READY
    }

    @Test
    fun `in-stock and slightly short lines keep their own ingredient`() {
        val k = kitchen {
            val a = alliums()
            stock(a.shallot, 50.0)
            stock(a.onion, 1000.0)
            substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 0.5, "each"))
            recipe("Vinaigrette") { line(a.shallot, 60.0, "g") }
            recipe("Dressing") { line(a.shallot, 40.0, "g") }
        }
        match(k).lines.single().status.shouldBeInstanceOf<LineStatus.SlightlyShort>()
        Matcher.match(k, PlanSimulator.simulate(k), recipeId = 2, portions = 4)!!
            .lines.single().status.shouldBeInstanceOf<LineStatus.InStock>()
    }

    @Test
    fun `an optional missing line is substituted too`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0)
            substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 0.5, "each"))
            recipe("Vinaigrette") { line(a.shallot, 2.0, "each", optional = true) }
        }
        match(k).substitute().original shouldBe LineStatus.Missing
    }

    // ---- Multi-part (AC4) ----

    @Test
    fun `a multi-part substitution counts only if every part is in stock`() {
        fun buttermilk(lemonInStock: Double?) = kitchen {
            val buttermilk = ingredient("Buttermilk", baseUnit = BaseUnit.MILLILITRE)
            val milk = ingredient("Milk", baseUnit = BaseUnit.MILLILITRE)
            val lemon = ingredient("Lemon juice", baseUnit = BaseUnit.MILLILITRE)
            stock(milk, 1000.0)
            lemonInStock?.let { stock(lemon, it) }
            substitution(
                buttermilk,
                1.0,
                "cup",
                KitchenBuilder.Part(milk, 1.0, "cup"),
                KitchenBuilder.Part(lemon, 1.0, "tbsp"),
            )
            recipe("Pancakes") { line(buttermilk, 500.0, "ml") }
        }

        val sub = match(buttermilk(lemonInStock = 40.0)).substitute()
        sub.parts.map { it.ingredient.name } shouldBe listOf("Milk", "Lemon juice")
        sub.parts[0].amount!! shouldBe (500.0 plusOrMinus 1e-9)
        sub.parts[1].amount!! shouldBe (30.0 plusOrMinus 1e-9)
        sub.parts[1].writtenAmount!! shouldBe (2.0 plusOrMinus 1e-9)

        match(buttermilk(lemonInStock = 20.0)).lines.single().status shouldBe LineStatus.Missing
        match(buttermilk(lemonInStock = null)).lines.single().status shouldBe LineStatus.Missing
    }

    @Test
    fun `an ingredient named twice in one substitution needs both amounts`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0)
            substitution(
                a.shallot,
                1.0,
                "each",
                KitchenBuilder.Part(a.onion, 0.5, "each"),
                KitchenBuilder.Part(a.onion, 0.5, "each"),
            )
            recipe("Vinaigrette") { line(a.shallot, 2.0, "each") }
        }
        match(k).lines.single().status shouldBe LineStatus.Missing
    }

    @Test
    fun `a level-tracked part counts while it isn't out`() {
        fun withPowder(level: Level) = kitchen {
            val a = alliums()
            val powder = staple("Onion powder")
            stock(powder, level = level)
            substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(powder, 0.25, "tsp"))
            recipe("Vinaigrette") { line(a.shallot, 2.0, "each") }
        }
        val part = match(withPowder(Level.LOW)).substitute().parts.single()
        part.level shouldBe Level.LOW
        part.amount.shouldBeNull()
        part.writtenAmount!! shouldBe (0.5 plusOrMinus 1e-9)
        match(withPowder(Level.OUT)).lines.single().status shouldBe LineStatus.Missing
    }

    // ---- Choosing (AC3) ----

    @Test
    fun `of several substitutes the earliest use-by wins and the others are alternatives`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0, useBy = today.plusDays(5))
            stock(a.leek, 200.0, useBy = today.plusDays(2))
            stock(a.leek, 200.0, useBy = today.minusDays(1)) // expired: neither stock nor use-by
            substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 0.5, "each"))
            substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.leek, 0.5, "each"))
            recipe("Vinaigrette") { line(a.shallot, 2.0, "each") }
        }
        val sub = match(k).substitute()
        sub.option.substitution.id shouldBe 2
        sub.alternatives.map { it.substitution.id } shouldBe listOf(1L)
    }

    @Test
    fun `use-by ties go to fewer parts, then the oldest substitution, and no use-by sorts last`() {
        val k = kitchen {
            val a = alliums()
            val garlic = ingredient("Garlic")
            val chives = ingredient("Chives", neverExpires = true)
            stock(a.onion, 500.0, useBy = today.plusDays(3))
            stock(a.leek, 500.0, useBy = today.plusDays(3))
            stock(garlic, 500.0, useBy = today.plusDays(3))
            stock(chives, 500.0)
            substitution(a.shallot, 30.0, "g", KitchenBuilder.Part(chives, 30.0, "g"))
            substitution(a.shallot, 30.0, "g", KitchenBuilder.Part(a.onion, 30.0, "g"), KitchenBuilder.Part(garlic, 1.0, "g"))
            substitution(a.shallot, 30.0, "g", KitchenBuilder.Part(a.leek, 30.0, "g"))
            substitution(a.shallot, 30.0, "g", KitchenBuilder.Part(a.onion, 30.0, "g"))
            recipe("Vinaigrette") { line(a.shallot, 30.0, "g") }
        }
        val sub = match(k).substitute()
        sub.option.substitution.id shouldBe 3
        sub.alternatives.map { it.substitution.id } shouldBe listOf(4L, 2L, 1L)
    }

    private fun twoSubstitutes(planned: Boolean = false): KitchenSnapshot = kitchen {
        val a = alliums()
        stock(a.onion, 200.0, useBy = today.plusDays(5))
        stock(a.leek, 200.0, useBy = today.plusDays(2))
        val onion = substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 0.5, "each"))
        substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.leek, 0.5, "each"))
        lateinit var shallotLine: RecipeIngredient
        val recipe = recipe("Vinaigrette") { shallotLine = line(a.shallot, 2.0, "each") }
        if (planned) {
            val meal = planned(recipe, on = today.plusDays(1))
            mealSubstitution(meal, shallotLine, onion)
        }
    }

    @Test
    fun `a chosen substitute is used instead of the best one`() {
        val sub = match(twoSubstitutes(), chosen = mapOf(1L to 1L)).substitute()
        sub.option.substitution.id shouldBe 1
        sub.alternatives.map { it.substitution.id } shouldBe listOf(2L)
    }

    @Test
    fun `choosing the original keeps the line missing`() {
        val m = match(twoSubstitutes(), chosen = mapOf(1L to null))
        m.lines.single().status shouldBe LineStatus.Missing
        m.bucket shouldBe Bucket.ALMOST
    }

    // ---- One-offs: AI suggestions used this time (#50 AC3) ----

    /** Shallot missing; onion in a one-off (id 1, two-way, which it ignores) and leek in the table (id 2). */
    private fun withOneOff(planned: Boolean = false) = kitchen {
        val a = alliums()
        stock(a.onion, 1000.0)
        stock(a.leek, 1000.0)
        substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 0.5, "each"), twoWay = true, oneOff = true)
        substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.leek, 0.5, "each"))
        lateinit var shallotLine: RecipeIngredient
        val recipe = recipe("Vinaigrette") { shallotLine = line(a.shallot, 2.0, "each") }
        recipe("Onion soup") { line(a.onion, 300.0, "g") }
        if (planned) {
            val meal = planned(recipe, on = today.plusDays(1))
            mealSubstitutionId(meal, shallotLine, 1)
        }
    }

    @Test
    fun `a one-off never covers a line by itself, nor shows as another choice`() {
        val k = withOneOff()
        k.substitutesFor(1).map { it.substitution.id } shouldBe listOf(2L)
        val sub = match(k).substitute()
        sub.option.substitution.id shouldBe 2
        sub.alternatives.shouldBeEmpty()
        // Its two-way flag doesn't make it cover onions either.
        k.substitutesFor(2).shouldBeEmpty()
    }

    @Test
    fun `a one-off covers the line it was picked for, at its amounts`() {
        val sub = match(withOneOff(), chosen = mapOf(1L to 1L)).substitute()
        sub.option.substitution.id shouldBe 1
        sub.parts.single().ingredient.name shouldBe "Onion"
        sub.parts.single().amount!! shouldBe (150.0 plusOrMinus 1e-9)
        sub.alternatives.map { it.substitution.id } shouldBe listOf(2L)
    }

    @Test
    fun `a planned meal's pick of a one-off is kept and used`() {
        val k = withOneOff(planned = true)
        k.substitutionsOf(1) shouldBe mapOf(1L to 1L)
        match(k, forMealId = 1).substitute().option.substitution.id shouldBe 1
    }

    @Test
    fun `a chosen substitute that isn't in stock falls back to the best one`() {
        match(twoSubstitutes(), chosen = mapOf(1L to 99L)).substitute().option.substitution.id shouldBe 2
    }

    @Test
    fun `a planned meal's saved choice is the default and an explicit choice overrides it`() {
        val k = twoSubstitutes(planned = true)
        match(k, forMealId = 1).substitute().option.substitution.id shouldBe 1
        match(k, forMealId = 1, chosen = mapOf(1L to 2L)).substitute().option.substitution.id shouldBe 2
        match(k, forMealId = 1, chosen = mapOf(1L to null)).lines.single().status shouldBe LineStatus.Missing
        // Without the meal, the best one.
        match(k).substitute().option.substitution.id shouldBe 2
    }

    private fun savedChoice(save: KitchenBuilder.(Meal, RecipeIngredient, Substitution) -> Unit): KitchenSnapshot = kitchen {
        val a = alliums()
        stock(a.onion, 200.0)
        val byOnion = substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 0.5, "each"))
        lateinit var shallotLine: RecipeIngredient
        val recipe = recipe("Vinaigrette") { shallotLine = line(a.shallot, 2.0, "each") }
        save(planned(recipe, on = today.plusDays(1)), shallotLine, byOnion)
    }

    @Test
    fun `a meal's saved original keeps the line missing`() {
        val k = savedChoice { meal, line, _ -> mealSubstitution(meal, line, substitution = null) }
        match(k, forMealId = 1).lines.single().status shouldBe LineStatus.Missing
        match(k, forMealId = 1, chosen = mapOf(1L to 1L)).substitute().option.substitution.id shouldBe 1
    }

    @Test
    fun `a meal's pick of a deleted or hidden substitution falls back to the best one`() {
        val deleted = savedChoice { meal, line, _ -> mealSubstitutionId(meal, line, 99) }
        match(deleted, forMealId = 1).substitute().option.substitution.id shouldBe 1
        val leek = kitchen {
            val a = alliums()
            stock(a.onion, 200.0)
            stock(a.leek, 200.0)
            substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 0.5, "each"))
            val byLeek = substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.leek, 0.5, "each"), hidden = true)
            lateinit var shallotLine: RecipeIngredient
            val recipe = recipe("Vinaigrette") { shallotLine = line(a.shallot, 2.0, "each") }
            mealSubstitution(planned(recipe, on = today.plusDays(1)), shallotLine, byLeek)
        }
        match(leek, forMealId = 1).substitute().option.substitution.id shouldBe 1
    }

    @Test
    fun `a planned meal finds the substitute stock the plan reserved for it`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 150.0)
            substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 0.5, "each"))
            val recipe = recipe("Vinaigrette", servings = 2) { line(a.shallot, 2.0, "each") }
            planned(recipe, on = today.plusDays(1))
        }
        val simulation = PlanSimulator.simulate(k)
        simulation.reservationsFor(1).single().ingredientId shouldBe 2
        val forMeal = Matcher.match(k, simulation, recipeId = 1, portions = 2, forMealId = 1)!!
        forMeal.substitute().parts.single().amount!! shouldBe (150.0 plusOrMinus 1e-9)
        forMeal.bucket shouldBe Bucket.READY
        // Cooking it now instead: the onion is the planned meal's.
        Matcher.match(k, simulation, recipeId = 1, portions = 2)!!.lines.single().status shouldBe LineStatus.Missing
    }

    // ---- Two-way and hidden ----

    @Test
    fun `a two-way substitution also covers its part with the original`() {
        val k = kitchen {
            val butter = ingredient("Butter")
            val oil = ingredient("Olive oil", baseUnit = BaseUnit.MILLILITRE)
            stock(butter, 250.0)
            substitution(butter, 100.0, "g", KitchenBuilder.Part(oil, 80.0, "ml"), twoWay = true)
            recipe("Roast vegetables") { line(oil, 40.0, "ml") }
        }
        val sub = match(k).substitute()
        sub.option.reversed shouldBe true
        sub.parts.single().ingredient.name shouldBe "Butter"
        sub.parts.single().amount!! shouldBe (50.0 plusOrMinus 1e-9)
    }

    @Test
    fun `one-way and hidden substitutions don't cover`() {
        val k = kitchen {
            val a = alliums()
            stock(a.shallot, 500.0)
            stock(a.leek, 500.0)
            substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 0.5, "each"))
            substitution(a.onion, 1.0, "each", KitchenBuilder.Part(a.leek, 1.0, "each"), hidden = true)
            recipe("Soup") { line(a.onion, 1.0, "each") }
        }
        match(k).lines.single().status shouldBe LineStatus.Missing
    }

    // ---- Shared stock ----

    @Test
    fun `a substitute never takes stock a recipe line uses`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0)
            substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 0.5, "each"))
            recipe("Stew") {
                line(a.shallot, 2.0, "each")
                line(a.onion, 150.0, "g")
            }
        }
        val m = match(k)
        m.lines[0].status shouldBe LineStatus.Missing
        m.lines[1].status.shouldBeInstanceOf<LineStatus.InStock>()
    }

    @Test
    fun `two lines don't both count the same substitute stock`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 200.0)
            substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 0.5, "each"))
            substitution(a.leek, 1.0, "each", KitchenBuilder.Part(a.onion, 1.0, "each"))
            recipe("Stew") {
                line(a.shallot, 2.0, "each")
                line(a.leek, 1.0, "each")
            }
        }
        val m = match(k)
        m.lines[0].status.shouldBeInstanceOf<LineStatus.Substitute>()
        m.lines[1].status shouldBe LineStatus.Missing
        m.missingCount shouldBe 1
    }

    @Test
    fun `a required line's substitute comes before an optional line of the same ingredient, as in the plan`() {
        // Salsa is covered by canned tomatoes (earliest use-by) or soy sauce; an optional line wants the tomatoes too.
        fun chickenDinner(planned: Boolean) = kitchen {
            val salsa = ingredient("Salsa")
            val tomatoes = ingredient("Canned tomatoes")
            val soy = ingredient("Soy sauce", baseUnit = BaseUnit.MILLILITRE)
            stock(tomatoes, 200.0, useBy = today.plusDays(3))
            stock(soy, 500.0, useBy = today.plusDays(30))
            substitution(salsa, 100.0, "g", KitchenBuilder.Part(tomatoes, 100.0, "g"))
            substitution(salsa, 100.0, "g", KitchenBuilder.Part(soy, 30.0, "ml"))
            val recipe = recipe("Chicken dinner") {
                line(salsa, 200.0, "g")
                line(tomatoes, 200.0, "g", optional = true)
            }
            if (planned) planned(recipe, on = today, portions = 4)
        }
        val k = chickenDinner(planned = true)
        val simulation = PlanSimulator.simulate(k)
        simulation.coversOf(1).single().substituteIds shouldBe listOf(2L)
        val forMeal = Matcher.match(k, simulation, recipeId = 1, portions = 4, forMealId = 1)!!
        forMeal.substitute(0).parts.single().ingredient.name shouldBe "Canned tomatoes"
        forMeal.lines[1].status shouldBe LineStatus.Missing
        val unplanned = match(chickenDinner(planned = false))
        unplanned.substitute(0).parts.single().ingredient.name shouldBe "Canned tomatoes"
        unplanned.lines[1].status shouldBe LineStatus.Missing
    }

    @Test
    fun `a substituted short line gives its stock back before optional lines take theirs`() {
        val k = kitchen {
            val a = alliums()
            stock(a.shallot, 20.0)
            stock(a.onion, 200.0)
            substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 0.5, "each"))
            recipe("Salad") {
                line(a.shallot, 60.0, "g")
                line(a.shallot, 20.0, "g", optional = true)
            }
        }
        val m = match(k)
        m.substitute(0).parts.single().ingredient.name shouldBe "Onion"
        m.lines[1].status shouldBe LineStatus.InStock(have = 20.0, needed = 20.0, BaseUnit.GRAM)
    }

    // ---- Lines without an amount, staples, thawing, units ----

    @Test
    fun `a missing line without an amount is covered by any stock of the substitute`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 10.0)
            substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 0.5, "each"))
            recipe("Vinaigrette") {
                line(a.shallot)
                line(a.shallot, 1.0, "bunch")
            }
        }
        val m = match(k)
        m.lines.forEach { line ->
            val part = line.status.shouldBeInstanceOf<LineStatus.Substitute>().parts.single()
            part.amount.shouldBeNull()
            part.writtenAmount.shouldBeNull()
        }
    }

    @Test
    fun `an out staple line can be substituted`() {
        val k = kitchen {
            val vinegar = staple("Vinegar")
            val lemon = ingredient("Lemon juice", baseUnit = BaseUnit.MILLILITRE)
            stock(vinegar, level = Level.OUT)
            stock(lemon, 100.0)
            substitution(vinegar, 1.0, "tbsp", KitchenBuilder.Part(lemon, 1.0, "tbsp"))
            recipe("Slaw") { line(vinegar) }
        }
        val sub = match(k).substitute()
        sub.original shouldBe LineStatus.Staple(Level.OUT)
        sub.parts.single().ingredient.name shouldBe "Lemon juice"
    }

    @Test
    fun `a substitute from the freezer needs thawing`() {
        fun frozenOnion(withAmount: Boolean) = kitchen {
            val a = alliums()
            stock(a.onion, 200.0, location = Location.FREEZER, frozenOn = today.minusDays(3))
            substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 0.5, "each"))
            recipe("Vinaigrette") { if (withAmount) line(a.shallot, 2.0, "each") else line(a.shallot) }
        }
        for (withAmount in listOf(true, false)) {
            val m = match(frozenOnion(withAmount))
            m.substitute().parts.single().needsThaw shouldBe true
            m.lines.single().needsThaw shouldBe true
            m.caveats shouldBe listOf(TonightCaveat.Thaw(listOf(m.substitute().parts.single().ingredient)))
        }
    }

    @Test
    fun `amounts that can't be converted make a substitution unusable`() {
        val k = kitchen {
            val a = alliums()
            stock(a.onion, 1000.0)
            substitution(a.shallot, 1.0, "bunch", KitchenBuilder.Part(a.onion, 1.0, "each"))
            substitution(a.shallot, 1.0, "each", KitchenBuilder.Part(a.onion, 1.0, "bunch"))
            substitution(a.shallot, 0.0, "g", KitchenBuilder.Part(a.onion, 1.0, "g"))
            recipe("Vinaigrette") { line(a.shallot, 2.0, "each") }
        }
        match(k).lines.single().status shouldBe LineStatus.Missing
    }
}
