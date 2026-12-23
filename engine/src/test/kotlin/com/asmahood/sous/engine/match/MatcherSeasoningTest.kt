package com.asmahood.sous.engine.match

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenBuilder
import com.asmahood.sous.engine.snapshot.KitchenBuilder.Part
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test

/** [Matcher] matching a base with its rub or marinade (#14 AC5, AC6). */
class MatcherSeasoningTest {

    private val today = FIXTURE_TODAY

    /** The kitchen's base [base] at [portions] with [seasoning] (fixture recipes serve 4). */
    private fun match(k: KitchenSnapshot, base: Recipe, seasoning: Recipe?, portions: Int = 4, forMealId: Long? = null) =
        Matcher.match(k, PlanSimulator.simulate(k), base.id, portions, forMealId, seasoningId = seasoning?.id)!!

    private fun KitchenBuilder.rub(name: String = "Smoky rub", lines: KitchenBuilder.RecipeBuilder.() -> Unit) =
        recipe(name, type = RecipeType.SPICE_RUB, lines = lines)

    // ---- Combined lines (AC5) ----

    @Test
    fun `the rub's lines are scaled to the base's portions and tagged after the base's`() {
        lateinit var chicken: Recipe
        lateinit var rub: Recipe
        val k = kitchen {
            val thighs = ingredient("Chicken thighs")
            val paprika = ingredient("Paprika")
            stock(thighs, 800.0)
            stock(paprika, 15.0)
            chicken = recipe("Roast chicken") { line(thighs, 800.0, "g") }
            rub = rub { line(paprika, 20.0, "g") }
        }
        val m = match(k, chicken, rub, portions = 2)
        m.lines.map { it.dish } shouldBe listOf(MatchedDish.BASE, MatchedDish.SEASONING)
        m.lines.map { it.status } shouldBe listOf(
            LineStatus.InStock(have = 800.0, needed = 400.0, BaseUnit.GRAM),
            LineStatus.InStock(have = 15.0, needed = 10.0, BaseUnit.GRAM),
        )
        m.recipe.recipe shouldBe chicken
        m.seasoning.shouldNotBeNull().recipe shouldBe rub
        m.seasoning.portions shouldBe 2
        m.madeAhead.shouldBeNull()
        m.bucket shouldBe Bucket.READY
    }

    @Test
    fun `an ingredient in both dishes shares its stock, base first`() {
        lateinit var chicken: Recipe
        lateinit var rub: Recipe
        val k = kitchen {
            val garlic = ingredient("Garlic")
            stock(garlic, 40.0)
            chicken = recipe("Garlic chicken") { line(garlic, 30.0, "g") }
            rub = rub { line(garlic, 30.0, "g") }
        }
        val m = match(k, chicken, rub)
        m.lines.map { it.status } shouldBe listOf(
            LineStatus.InStock(have = 40.0, needed = 30.0, BaseUnit.GRAM),
            LineStatus.Short(have = 10.0, needed = 30.0, BaseUnit.GRAM),
        )
        m.missing.map { it.name } shouldBe listOf("Garlic")
        m.bucket shouldBe Bucket.ALMOST
    }

    @Test
    fun `a required rub line takes stock before an optional base line`() {
        lateinit var chicken: Recipe
        lateinit var rub: Recipe
        val k = kitchen {
            val garlic = ingredient("Garlic")
            stock(garlic, 30.0)
            chicken = recipe("Garlic chicken") { line(garlic, 30.0, "g", optional = true) }
            rub = rub { line(garlic, 30.0, "g") }
        }
        val m = match(k, chicken, rub)
        m.lines.map { it.status } shouldBe listOf(
            LineStatus.Missing,
            LineStatus.InStock(have = 30.0, needed = 30.0, BaseUnit.GRAM),
        )
        m.bucket shouldBe Bucket.READY
    }

    @Test
    fun `the missing list and bucket count both dishes`() {
        lateinit var chicken: Recipe
        lateinit var rub: Recipe
        val k = kitchen {
            val thighs = ingredient("Chicken thighs")
            val cumin = ingredient("Cumin")
            val chili = staple("Chili flakes")
            val lemon = ingredient("Lemon")
            stock(chili, level = Level.OUT)
            chicken = recipe("Roast chicken") {
                line(thighs, 800.0, "g")
                line(lemon, 100.0, "g")
            }
            rub = rub {
                line(cumin, 10.0, "g")
                line(chili)
                line(thighs, 100.0, "g")
            }
        }
        val m = match(k, chicken, rub)
        m.missing.map { it.name } shouldBe listOf("Chicken thighs", "Lemon", "Cumin", "Chili flakes")
        m.bucket shouldBe Bucket.NEEDS_SHOPPING
    }

    @Test
    fun `a substitute covers a rub line`() {
        lateinit var chicken: Recipe
        lateinit var rub: Recipe
        val k = kitchen {
            val shallot = ingredient("Shallot").also { unit(it, "each", 30.0) }
            val onion = ingredient("Onion").also { unit(it, "each", 150.0) }
            stock(onion, 200.0)
            substitution(shallot, 1.0, "each", Part(onion, 0.5, "each"))
            chicken = recipe("Roast chicken")
            rub = rub { line(shallot, 2.0, "each") }
        }
        val line = match(k, chicken, rub).lines.single()
        line.dish shouldBe MatchedDish.SEASONING
        line.status.shouldBeInstanceOf<LineStatus.Substitute>().parts.single().ingredient.name shouldBe "Onion"
    }

    @Test
    fun `an unknown seasoning matches the base alone`() {
        val k = kitchen {
            val thighs = ingredient("Chicken thighs")
            recipe("Roast chicken") { line(thighs, 800.0, "g") }
        }
        val m = Matcher.match(k, PlanSimulator.simulate(k), 1, 4, seasoningId = 99)!!
        m.lines.map { it.dish } shouldBe listOf(MatchedDish.BASE)
        m.seasoning.shouldBeNull()
    }

    @Test
    fun `a planned meal finds its rub's reserved spices again`() {
        lateinit var chicken: Recipe
        lateinit var rub: Recipe
        val k = kitchen {
            val paprika = ingredient("Paprika")
            stock(paprika, 20.0)
            chicken = recipe("Roast chicken")
            rub = rub { line(paprika, 20.0, "g") }
            planned(chicken, on = today.plusDays(1), portions = 4, seasonings = listOf(rub))
        }
        match(k, chicken, rub).lines.single().status shouldBe LineStatus.Missing
        match(k, chicken, rub, forMealId = 1).lines.single().status shouldBe
            LineStatus.InStock(have = 20.0, needed = 20.0, BaseUnit.GRAM)
    }

    // ---- Made-ahead batch (AC6) ----

    @Test
    fun `a made-ahead batch covers every rub line instead of the spices`() {
        lateinit var chicken: Recipe
        lateinit var rub: Recipe
        lateinit var jar: InventoryItem
        val k = kitchen {
            val garlic = ingredient("Garlic")
            val cumin = ingredient("Cumin")
            val chili = staple("Chili flakes")
            stock(garlic, 30.0)
            chicken = recipe("Garlic chicken") { line(garlic, 30.0, "g") }
            rub = rub {
                line(garlic, 30.0, "g")
                line(cumin, 10.0, "g")
                line(chili)
            }
            jar = prepared(rub, level = Level.LOW)
        }
        val m = match(k, chicken, rub)
        m.lines.map { it.status } shouldBe listOf(
            LineStatus.InStock(have = 30.0, needed = 30.0, BaseUnit.GRAM),
            LineStatus.MadeAhead(jar, Level.LOW),
            LineStatus.MadeAhead(jar, Level.LOW),
            LineStatus.MadeAhead(jar, Level.LOW),
        )
        m.lines.drop(1).forEach {
            it.dish shouldBe MatchedDish.SEASONING
            it.needsThaw shouldBe false
            it.reserved.shouldBeEmpty()
        }
        m.madeAhead shouldBe jar
        m.missing.shouldBeEmpty()
        m.bucket shouldBe Bucket.READY
    }

    @Test
    fun `made-ahead rub lines take no stock from the base's substitutes or optional lines`() {
        lateinit var chicken: Recipe
        lateinit var rub: Recipe
        lateinit var jar: InventoryItem
        val k = kitchen {
            val shallot = ingredient("Shallot")
            val garlic = ingredient("Garlic")
            val cumin = ingredient("Cumin")
            stock(garlic, 30.0)
            substitution(shallot, 30.0, "g", Part(garlic, 15.0, "g"))
            chicken = recipe("Garlic chicken") {
                line(shallot, 30.0, "g")
                line(garlic, 15.0, "g", optional = true)
            }
            rub = rub {
                line(garlic, 30.0, "g")
                line(cumin, 10.0, "g", optional = true)
            }
            jar = prepared(rub)
        }
        val m = match(k, chicken, rub)
        m.lines[0].status.shouldBeInstanceOf<LineStatus.Substitute>().parts.single().ingredient.name shouldBe "Garlic"
        m.lines.drop(1).map { it.status } shouldBe listOf(
            LineStatus.InStock(have = 15.0, needed = 15.0, BaseUnit.GRAM),
            LineStatus.MadeAhead(jar, Level.FULL),
            LineStatus.MadeAhead(jar, Level.FULL),
        )
        m.lines.map { it.optional } shouldBe listOf(false, true, false, true)
        m.bucket shouldBe Bucket.READY
    }

    @Test
    fun `a made-ahead marinade still has to fit before dinner`() {
        lateinit var kebabs: Recipe
        lateinit var marinade: Recipe
        // 16:00 now, dinner at 18:00.
        val k = kitchen {
            kebabs = recipe("Kebabs", seasoning = Seasoning.MARINATED, marinateMinHours = 4.0)
            marinade = recipe("Yogurt marinade", type = RecipeType.MARINADE)
            prepared(marinade, location = Location.FRIDGE)
        }
        val m = match(k, kebabs, marinade)
        m.madeAhead.shouldNotBeNull()
        m.caveats shouldBe listOf(TonightCaveat.MarinadeWontFit(marinateMinHours = 4.0, hoursUntilDinner = 2.0))
    }

    @Test
    fun `an expired, empty or other recipe's batch doesn't stand in`() {
        lateinit var chicken: Recipe
        lateinit var rub: Recipe
        val k = kitchen {
            val cumin = ingredient("Cumin")
            chicken = recipe("Roast chicken")
            rub = rub { line(cumin, 10.0, "g") }
            val other = rub("Other rub") { line(cumin, 10.0, "g") }
            prepared(rub, useBy = today.minusDays(1))
            prepared(rub, level = Level.OUT)
            prepared(other)
        }
        val m = match(k, chicken, rub)
        m.lines.single().status shouldBe LineStatus.Missing
        m.madeAhead.shouldBeNull()
        m.bucket shouldBe Bucket.ALMOST
    }

    @Test
    fun `a batch due today still stands in`() {
        lateinit var chicken: Recipe
        lateinit var rub: Recipe
        val k = kitchen {
            val cumin = ingredient("Cumin")
            chicken = recipe("Roast chicken")
            rub = rub { line(cumin, 10.0, "g") }
            prepared(rub, useBy = today)
        }
        match(k, chicken, rub).lines.single().status.shouldBeInstanceOf<LineStatus.MadeAhead>()
    }

    @Test
    fun `of several batches, unfrozen first, then the best level, then the earliest use-by`() {
        fun pick(block: KitchenBuilder.(Recipe) -> Unit): Long {
            lateinit var chicken: Recipe
            lateinit var rub: Recipe
            val k = kitchen {
                chicken = recipe("Roast chicken")
                rub = rub {}
                block(rub)
            }
            return match(k, chicken, rub).madeAhead.shouldNotBeNull().id
        }
        pick {
            prepared(it, location = Location.FREEZER)
            prepared(it, level = Level.LOW)
        } shouldBe 2
        pick { prepared(it, location = Location.FREEZER) } shouldBe 1
        pick {
            prepared(it, level = Level.LOW)
            prepared(it)
        } shouldBe 2
        pick {
            prepared(it, useBy = today.plusDays(9))
            prepared(it, useBy = today.plusDays(3))
        } shouldBe 2
        pick {
            prepared(it, useBy = null)
            prepared(it, useBy = today.plusDays(3))
        } shouldBe 2
        pick {
            prepared(it)
            prepared(it)
        } shouldBe 1
    }

    // ---- Thaw (#253) ----

    @Test
    fun `a frozen made-ahead batch, the only one, has to be thawed first`() {
        lateinit var chicken: Recipe
        lateinit var rub: Recipe
        val k = kitchen {
            val cumin = ingredient("Cumin")
            chicken = recipe("Roast chicken")
            rub = rub("Cajun rub") { line(cumin, 10.0, "g") }
            prepared(rub, location = Location.FREEZER)
        }
        val m = match(k, chicken, rub)
        m.caveats shouldBe listOf(TonightCaveat.Thaw(ingredients = emptyList(), madeAhead = m.madeAhead))
        m.madeAhead.shouldNotBeNull().name shouldBe "Cajun rub"
    }

    @Test
    fun `an unfrozen made-ahead batch needs no thawing`() {
        lateinit var chicken: Recipe
        lateinit var rub: Recipe
        val k = kitchen {
            chicken = recipe("Roast chicken")
            rub = rub {}
            prepared(rub, location = Location.FREEZER)
            prepared(rub, location = Location.FRIDGE)
        }
        match(k, chicken, rub).caveats.shouldBeEmpty()
    }

    @Test
    fun `a frozen ingredient and a frozen batch share one thaw caveat`() {
        lateinit var chicken: Recipe
        lateinit var rub: Recipe
        val k = kitchen {
            val thighs = ingredient("Chicken thighs")
            stock(thighs, 800.0, location = Location.FREEZER)
            chicken = recipe("Roast chicken") { line(thighs, 800.0, "g") }
            rub = rub {}
            prepared(rub, location = Location.FREEZER)
        }
        val m = match(k, chicken, rub)
        m.caveats shouldBe listOf(TonightCaveat.Thaw(listOf(k.ingredient(1)!!), madeAhead = m.madeAhead.shouldNotBeNull()))
    }
}
