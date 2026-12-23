package com.asmahood.sous.engine.match

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.scaling.RecipeScaler
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.emptyKitchen
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import java.time.LocalTime

class MatcherTest {

    private val today = FIXTURE_TODAY

    /** The first recipe in [k] at [portions] (fixture recipes serve 4). */
    private fun match(k: KitchenSnapshot, portions: Int = 4, recipeId: Long = 1): RecipeMatch =
        Matcher.match(k, PlanSimulator.simulate(k), recipeId, portions)!!

    private fun statuses(m: RecipeMatch): List<LineStatus> = m.lines.map { it.status }

    // ---- Exact lines ----

    @Test
    fun `enough stock is in stock`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 900.0)
            recipe("Chili") { line(beef, 800.0, "g") }
        }
        val m = match(k)
        statuses(m) shouldBe listOf(LineStatus.InStock(have = 900.0, needed = 800.0, BaseUnit.GRAM))
        m.bucket shouldBe Bucket.READY
        m.missing.shouldBeEmpty()
        m.missingCount shouldBe 0
        m.caveats.shouldBeEmpty()
    }

    @Test
    fun `exactly the amount needed is in stock`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 800.0)
            recipe("Chili") { line(beef, 800.0, "g") }
        }
        match(k).lines.single().status.shouldBeInstanceOf<LineStatus.InStock>()
    }

    @Test
    fun `within 20 percent is slightly short and doesn't count as missing`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 640.0)
            recipe("Chili") { line(beef, 800.0, "g") }
        }
        val m = match(k)
        statuses(m) shouldBe listOf(LineStatus.SlightlyShort(have = 640.0, needed = 800.0, BaseUnit.GRAM))
        m.lines.single().countsAsMissing shouldBe false
        m.bucket shouldBe Bucket.READY
    }

    @Test
    fun `under 80 percent is short with have and needed, and counts as missing`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 300.0)
            recipe("Chili") { line(beef, 800.0, "g") }
        }
        val m = match(k)
        statuses(m) shouldBe listOf(LineStatus.Short(have = 300.0, needed = 800.0, BaseUnit.GRAM))
        m.lines.single().countsAsMissing shouldBe true
        m.missing.map { it.name } shouldBe listOf("Ground beef")
        m.bucket shouldBe Bucket.ALMOST
    }

    @Test
    fun `just under 80 percent is short`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 639.0)
            recipe("Chili") { line(beef, 800.0, "g") }
        }
        match(k).lines.single().status.shouldBeInstanceOf<LineStatus.Short>()
    }

    @Test
    fun `no stock is missing`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            recipe("Chili") { line(beef, 800.0, "g") }
        }
        val m = match(k)
        statuses(m) shouldBe listOf(LineStatus.Missing)
        m.bucket shouldBe Bucket.ALMOST
    }

    @Test
    fun `expired stock doesn't count`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 900.0, useBy = today.minusDays(1))
            stock(beef, 100.0, useBy = today)
            recipe("Chili") { line(beef, 800.0, "g") }
        }
        statuses(match(k)) shouldBe listOf(LineStatus.Short(have = 100.0, needed = 800.0, BaseUnit.GRAM))
    }

    @Test
    fun `lines in other units are compared in base units`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 460.0)
            recipe("Chili") { line(beef, 1.0, "lb") }
        }
        val status = match(k).lines.single().status as LineStatus.InStock
        status.needed shouldBe 453.59237
    }

    // ---- Scaling ----

    @Test
    fun `the needed amount is scaled to the portions`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 500.0)
            recipe("Chili", servings = 4) { line(beef, 800.0, "g") }
        }
        statuses(match(k, portions = 2)) shouldBe listOf(LineStatus.InStock(500.0, 400.0, BaseUnit.GRAM))
        statuses(match(k, portions = 8)) shouldBe listOf(LineStatus.Short(500.0, 1600.0, BaseUnit.GRAM))
    }

    @Test
    fun `scaled counts are rounded up to a kitchen fraction before checking stock`() {
        val k = kitchen {
            val egg = ingredient("Egg", baseUnit = BaseUnit.EACH, eachUnitName = "egg")
            stock(egg, 2.0)
            recipe("Frittata", servings = 5) { line(egg, 6.0) } // 2.4 eggs for 2, shown as 2½
        }
        statuses(match(k, portions = 2)) shouldBe listOf(LineStatus.SlightlyShort(2.0, 2.5, BaseUnit.EACH))
    }

    @Test
    fun `an already scaled recipe can be matched directly`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 500.0)
            recipe("Chili") { line(beef, 800.0, "g") }
        }
        val scaled = RecipeScaler.scale(k, 1, 2)!!
        val m = Matcher.match(k, PlanSimulator.simulate(k), scaled)
        m.recipe shouldBe scaled
        m.bucket shouldBe Bucket.READY
    }

    @Test
    fun `an unknown recipe has no match`() {
        val k = emptyKitchen()
        Matcher.match(k, PlanSimulator.simulate(k), recipeId = 99, portions = 2).shouldBeNull()
    }

    // ---- Presence-only lines ----

    @Test
    fun `a to taste line is present with any stock and missing with none`() {
        val k = kitchen {
            val parsley = ingredient("Parsley")
            stock(parsley, 5.0)
            val cilantro = ingredient("Cilantro")
            recipe("Salad") {
                line(parsley)
                line(cilantro)
            }
        }
        val m = match(k)
        statuses(m) shouldBe listOf(LineStatus.Present(PresenceCheck.TO_TASTE), LineStatus.Missing)
        m.missing.map { it.name } shouldBe listOf("Cilantro")
    }

    @Test
    fun `an unconverted line is checked for presence only`() {
        val k = kitchen {
            val garlic = ingredient("Garlic")
            stock(garlic, 1.0)
            val ginger = ingredient("Ginger")
            recipe("Stir fry") {
                line(garlic, 20.0, "clove")
                line(ginger, 1.0, "knob")
            }
        }
        statuses(match(k)) shouldBe listOf(LineStatus.Present(PresenceCheck.UNCONVERTED), LineStatus.Missing)
    }

    @Test
    fun `a presence line only in the freezer needs thawing`() {
        val k = kitchen {
            val shrimp = ingredient("Shrimp")
            stock(shrimp, 200.0, location = Location.FREEZER)
            recipe("Paella") { line(shrimp) }
        }
        val m = match(k)
        m.lines.single().needsThaw shouldBe true
        m.caveats shouldBe listOf(TonightCaveat.Thaw(listOf(k.ingredient(1)!!)))
    }

    // ---- Staples ----

    @Test
    fun `staples show their level and count as missing only when out`() {
        val k = kitchen {
            val oil = staple("Olive oil").also { stock(it, level = Level.FULL) }
            val cumin = staple("Cumin").also { stock(it, level = Level.LOW) }
            val paprika = staple("Paprika").also { stock(it, level = Level.OUT) }
            val salt = staple("Salt")
            recipe("Chili") {
                line(oil, 2.0, "tbsp")
                line(cumin, 1.0, "tsp")
                line(paprika, 1.0, "tsp")
                line(salt)
            }
        }
        val m = match(k)
        statuses(m) shouldBe listOf(
            LineStatus.Staple(Level.FULL),
            LineStatus.Staple(Level.LOW),
            LineStatus.Staple(Level.OUT),
            LineStatus.Staple(Level.OUT),
        )
        m.missing.map { it.name } shouldBe listOf("Paprika", "Salt")
        m.lines.forEach { it.reserved.shouldBeEmpty() }
        m.lines.forEach { it.needsThaw shouldBe false }
    }

    @Test
    fun `a staple takes its best unexpired level`() {
        val k = kitchen {
            val oil = staple("Olive oil")
            stock(oil, level = Level.LOW)
            stock(oil, level = Level.OUT)
            stock(oil, level = Level.FULL, useBy = today.minusDays(1))
            recipe("Salad") { line(oil, 1.0, "tbsp") }
        }
        statuses(match(k)) shouldBe listOf(LineStatus.Staple(Level.LOW))
    }

    // ---- Optional lines ----

    @Test
    fun `optional lines get a status but never count`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 800.0)
            val cheese = ingredient("Cheddar")
            val sour = ingredient("Sour cream")
            stock(sour, 10.0)
            val chives = staple("Chives")
            recipe("Chili") {
                line(beef, 800.0, "g")
                line(cheese, 100.0, "g", optional = true)
                line(sour, 100.0, "g", optional = true)
                line(chives, optional = true)
            }
        }
        val m = match(k)
        statuses(m) shouldBe listOf(
            LineStatus.InStock(800.0, 800.0, BaseUnit.GRAM),
            LineStatus.Missing,
            LineStatus.Short(10.0, 100.0, BaseUnit.GRAM),
            LineStatus.Staple(Level.OUT),
        )
        m.lines.map { it.optional } shouldBe listOf(false, true, true, true)
        m.lines.map { it.countsAsMissing } shouldBe listOf(false, false, false, false)
        m.bucket shouldBe Bucket.READY
    }

    @Test
    fun `required lines take stock before optional ones, whatever the order`() {
        val k = kitchen {
            val butter = ingredient("Butter")
            stock(butter, 100.0)
            recipe("Toast") {
                line(butter, 50.0, "g", optional = true)
                line(butter, 100.0, "g")
            }
        }
        val m = match(k)
        statuses(m) shouldBe listOf(
            LineStatus.Missing,
            LineStatus.InStock(100.0, 100.0, BaseUnit.GRAM),
        )
        m.bucket shouldBe Bucket.READY
    }

    // ---- Shared stock and counting ----

    @Test
    fun `lines of the same ingredient share its stock in order`() {
        val k = kitchen {
            val butter = ingredient("Butter")
            stock(butter, 150.0)
            recipe("Cake") {
                line(butter, 100.0, "g")
                line(butter, 100.0, "g")
                line(butter, 100.0, "g")
                line(butter)
            }
        }
        val m = match(k)
        statuses(m) shouldBe listOf(
            LineStatus.InStock(150.0, 100.0, BaseUnit.GRAM),
            LineStatus.Short(50.0, 100.0, BaseUnit.GRAM),
            LineStatus.Missing,
            LineStatus.Missing,
        )
        m.missing.map { it.name } shouldBe listOf("Butter")
        m.missingCount shouldBe 1
    }

    @Test
    fun `buckets go by distinct missing ingredients`() {
        fun bucketWithMissing(n: Int): Bucket = match(
            kitchen {
                val names = (1..n).map { ingredient("Thing $it") }
                val salt = staple("Salt").also { stock(it) }
                recipe("Dish") {
                    line(salt)
                    names.forEach { line(it, 100.0, "g") }
                }
            },
        ).bucket
        bucketWithMissing(0) shouldBe Bucket.READY
        bucketWithMissing(1) shouldBe Bucket.ALMOST
        bucketWithMissing(3) shouldBe Bucket.ALMOST
        bucketWithMissing(4) shouldBe Bucket.NEEDS_SHOPPING
        bucketWithMissing(7) shouldBe Bucket.NEEDS_SHOPPING
    }

    @Test
    fun `bucketOf maps counts to buckets and rejects negatives`() {
        Matcher.bucketOf(0) shouldBe Bucket.READY
        Matcher.bucketOf(Matcher.ALMOST_MAX_MISSING) shouldBe Bucket.ALMOST
        Matcher.bucketOf(Matcher.ALMOST_MAX_MISSING + 1) shouldBe Bucket.NEEDS_SHOPPING
        shouldThrow<IllegalArgumentException> { Matcher.bucketOf(-1) }
    }

    // ---- Reservations ----

    @Test
    fun `stock reserved for planned meals isn't available, and the line lists the reservations`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 500.0)
            stock(beef, 500.0, useBy = today.plusDays(10))
            val chili = recipe("Chili", servings = 2) { line(beef, 300.0, "g") }
            recipe("Burgers", servings = 4) { line(beef, 800.0, "g") }
            planned(chili, on = today.plusDays(3), portions = 2) // 300 g, Thu
            planned(chili, on = today.plusDays(1), mealType = MealType.LUNCH, portions = 4) // 600 g, Tue: both batches
        }
        val m = match(k, recipeId = 2)
        statuses(m) shouldBe listOf(LineStatus.Short(100.0, 800.0, BaseUnit.GRAM))
        m.lines.single().reserved shouldBe listOf(
            LineReservation(mealId = 2, date = today.plusDays(1), mealType = MealType.LUNCH, amount = 600.0),
            LineReservation(mealId = 1, date = today.plusDays(3), mealType = MealType.DINNER, amount = 300.0),
        )
    }

    @Test
    fun `a line with nothing reserved lists no reservations`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 500.0)
            val rice = ingredient("Rice")
            val chili = recipe("Chili") { line(rice, 100.0, "g") }
            recipe("Burgers") { line(beef, 400.0, "g") }
            planned(chili, on = today.plusDays(1))
        }
        match(k, recipeId = 2).lines.single().reserved.shouldBeEmpty()
    }

    // ---- Matching for a planned meal ----

    @Test
    fun `a planned meal's own reservations count as available, other meals' don't`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 500.0)
            val chili = recipe("Chili", servings = 2) { line(beef, 300.0, "g") }
            planned(chili, on = today.plusDays(1), portions = 2) // meal 1: 300 g
            planned(chili, on = today.plusDays(2), portions = 2) // meal 2: 200 g, 100 g short
        }
        val sim = PlanSimulator.simulate(k)
        val plain = Matcher.match(k, sim, recipeId = 1, portions = 2)!!
        plain.lines.single().status shouldBe LineStatus.Missing

        val forFirst = Matcher.match(k, sim, recipeId = 1, portions = 2, forMealId = 1)!!
        forFirst.lines.single().status shouldBe LineStatus.InStock(300.0, 300.0, BaseUnit.GRAM)
        forFirst.lines.single().reserved shouldBe listOf(
            LineReservation(mealId = 2, date = today.plusDays(2), mealType = MealType.DINNER, amount = 200.0),
        )
        forFirst.bucket shouldBe Bucket.READY

        val forSecond = Matcher.match(k, sim, recipeId = 1, portions = 2, forMealId = 2)!!
        forSecond.lines.single().status shouldBe LineStatus.Short(200.0, 300.0, BaseUnit.GRAM)
        forSecond.lines.single().reserved.map { it.mealId } shouldBe listOf(1L)
    }

    @Test
    fun `a planned meal's own frozen reservation needs thawing`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 600.0, location = Location.FREEZER)
            val curry = recipe("Curry") { line(chicken, 600.0, "g") }
            planned(curry, on = today.plusDays(1), portions = 4)
        }
        val m = Matcher.match(k, PlanSimulator.simulate(k), recipeId = 1, portions = 4, forMealId = 1)!!
        m.lines.single().status shouldBe LineStatus.InStock(600.0, 600.0, BaseUnit.GRAM)
        m.lines.single().needsThaw shouldBe true
        m.caveats shouldBe listOf(TonightCaveat.Thaw(listOf(k.ingredient(1)!!)))
    }

    @Test
    fun `a meal with nothing reserved matches as without one`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 500.0)
            val chili = recipe("Chili", servings = 2) { line(beef, 300.0, "g") }
            planned(chili, on = today.plusDays(1), portions = 2)
        }
        val sim = PlanSimulator.simulate(k)
        Matcher.match(k, sim, 1, 2, forMealId = 99) shouldBe Matcher.match(k, sim, 1, 2)
    }

    // ---- Thawing ----

    @Test
    fun `stock only in the freezer needs thawing`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 1000.0, location = Location.FREEZER)
            recipe("Curry") { line(chicken, 600.0, "g") }
        }
        val m = match(k)
        m.lines.single().status.shouldBeInstanceOf<LineStatus.InStock>()
        m.lines.single().needsThaw shouldBe true
        m.caveats shouldBe listOf(TonightCaveat.Thaw(listOf(k.ingredient(1)!!)))
    }

    @Test
    fun `enough unfrozen stock needs no thawing, even with more in the freezer`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 600.0)
            stock(chicken, 1000.0, location = Location.FREEZER)
            recipe("Curry") { line(chicken, 600.0, "g") }
        }
        val m = match(k)
        m.lines.single().needsThaw shouldBe false
        m.caveats.shouldBeEmpty()
    }

    @Test
    fun `topping up from the freezer needs thawing, also when short`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 200.0)
            stock(chicken, 100.0, location = Location.FREEZER)
            val peas = ingredient("Peas")
            stock(peas, 100.0, location = Location.FREEZER)
            recipe("Curry") {
                line(chicken, 250.0, "g")
                line(chicken, 300.0, "g")
                line(peas, 100.0, "g")
            }
        }
        val m = match(k)
        statuses(m) shouldBe listOf(
            LineStatus.InStock(300.0, 250.0, BaseUnit.GRAM),
            LineStatus.Short(50.0, 300.0, BaseUnit.GRAM),
            LineStatus.InStock(100.0, 100.0, BaseUnit.GRAM),
        )
        m.lines.map { it.needsThaw } shouldBe listOf(true, true, true)
        m.caveats shouldBe listOf(TonightCaveat.Thaw(listOf(k.ingredient(1)!!, k.ingredient(2)!!)))
    }

    @Test
    fun `a missing line needs no thawing`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            recipe("Curry") { line(chicken, 250.0, "g") }
        }
        match(k).lines.single().needsThaw shouldBe false
    }

    // ---- Marinade ----

    /** A base (recipe 1) marinated [minHours] (#387: the dish's time) paired with a marinade (recipe 2), at [time]. */
    private fun marinated(time: LocalTime, minHours: Double?, type: RecipeType = RecipeType.MARINADE) =
        kitchen(time = time) {
            recipe("Kebabs", seasoning = Seasoning.MARINATED, marinateMinHours = minHours, marinateMaxHours = 24.0)
            recipe("Yogurt marinade", type = type)
        }

    private fun matchPaired(k: KitchenSnapshot): RecipeMatch =
        Matcher.match(k, PlanSimulator.simulate(k), recipeId = 1, portions = 4, seasoningId = 2)!!

    @Test
    fun `a marinade that fits before dinner has no caveat`() {
        // 16:00 now, dinner at 18:00: 2 hours left.
        matchPaired(marinated(LocalTime.of(16, 0), minHours = 2.0)).caveats.shouldBeEmpty()
    }

    @Test
    fun `a marinade longer than the time to dinner won't fit`() {
        matchPaired(marinated(LocalTime.of(16, 30), minHours = 2.0)).caveats shouldBe
            listOf(TonightCaveat.MarinadeWontFit(marinateMinHours = 2.0, hoursUntilDinner = 1.5))
    }

    @Test
    fun `after dinner time no marinade fits`() {
        matchPaired(marinated(LocalTime.of(19, 0), minHours = 0.5)).caveats shouldBe
            listOf(TonightCaveat.MarinadeWontFit(marinateMinHours = 0.5, hoursUntilDinner = 0.0))
    }

    @Test
    fun `no caveat for a rub, a dish without minimum hours, or no pairing`() {
        matchPaired(marinated(LocalTime.of(17, 0), minHours = 4.0, type = RecipeType.SPICE_RUB)).caveats.shouldBeEmpty()
        matchPaired(marinated(LocalTime.of(17, 0), minHours = null)).caveats.shouldBeEmpty()
        match(marinated(LocalTime.of(17, 0), minHours = 4.0)).caveats.shouldBeEmpty()
    }

    @Test
    fun `the marinade's own hours are not read`() {
        val k = kitchen(time = LocalTime.of(17, 0)) {
            recipe("Kebabs", seasoning = Seasoning.MARINATED, marinateMinHours = 0.5)
            recipe("Quick marinade", type = RecipeType.MARINADE, marinateMinHours = 4.0)
        }
        match(k).caveats.shouldBeEmpty()
        matchPaired(k).caveats.shouldBeEmpty()
    }

    @Test
    fun `thaw comes before the marinade caveat`() {
        val k = kitchen(time = LocalTime.of(17, 0)) {
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 500.0, location = Location.FREEZER)
            recipe("Kebabs", seasoning = Seasoning.MARINATED, marinateMinHours = 4.0) { line(chicken, 400.0, "g") }
            recipe("Yogurt marinade", type = RecipeType.MARINADE)
        }
        matchPaired(k).caveats shouldBe listOf(
            TonightCaveat.Thaw(listOf(k.ingredient(1)!!)),
            TonightCaveat.MarinadeWontFit(marinateMinHours = 4.0, hoursUntilDinner = 1.0),
        )
    }

    // ---- Whole recipes ----

    @Test
    fun `a mixed recipe gets each line's status and counts only what's missing`() {
        val k = kitchen {
            val beef = ingredient("Ground beef").also { stock(it, 800.0) }
            val beans = ingredient("Kidney beans").also { stock(it, 300.0) }
            val tomatoes = ingredient("Crushed tomatoes").also { stock(it, 700.0) }
            val onion = ingredient("Onion", baseUnit = BaseUnit.EACH, eachUnitName = "onion")
            val cumin = staple("Cumin").also { stock(it, level = Level.LOW) }
            val chili = staple("Chili powder").also { stock(it, level = Level.OUT) }
            val cilantro = ingredient("Cilantro")
            recipe("Chili") {
                line(beef, 800.0, "g")
                line(beans, 800.0, "g")
                line(tomatoes, 796.0, "g")
                line(onion, 1.0)
                line(cumin, 1.0, "tbsp")
                line(chili, 2.0, "tbsp")
                line(cilantro, optional = true)
            }
        }
        val m = match(k)
        statuses(m) shouldBe listOf(
            LineStatus.InStock(800.0, 800.0, BaseUnit.GRAM),
            LineStatus.Short(300.0, 800.0, BaseUnit.GRAM),
            LineStatus.SlightlyShort(700.0, 796.0, BaseUnit.GRAM),
            LineStatus.Missing,
            LineStatus.Staple(Level.LOW),
            LineStatus.Staple(Level.OUT),
            LineStatus.Missing,
        )
        m.missing.map { it.name } shouldBe listOf("Kidney beans", "Onion", "Chili powder")
        m.bucket shouldBe Bucket.ALMOST
    }

    @Test
    fun `matching is deterministic`() {
        val build = {
            kitchen {
                val beef = ingredient("Ground beef")
                stock(beef, 300.0)
                stock(beef, 300.0, location = Location.FREEZER)
                val chili = recipe("Chili") {
                    line(beef, 400.0, "g")
                    line(staple("Salt"))
                }
                planned(chili, on = today.plusDays(2), portions = 1)
            }
        }
        match(build()) shouldBe match(build())
    }

    @Test
    fun `a recipe with no lines is ready`() {
        val k = kitchen { recipe("Toast") }
        val m = match(k)
        m.lines.shouldBeEmpty()
        m.bucket shouldBe Bucket.READY
    }

    @Test
    fun `hours until dinner come from the snapshot's time and settings`() {
        Matcher.hoursUntilDinner(kitchen(time = LocalTime.of(15, 15))) shouldBe 2.75
        val late = kitchen(time = LocalTime.of(20, 0)) { settings { copy(dinnerTime = LocalTime.of(21, 0)) } }
        Matcher.hoursUntilDinner(late) shouldBe 1.0
    }
}
