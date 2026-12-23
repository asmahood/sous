package com.asmahood.sous.engine.pairing

import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.snapshot.DEFAULT_KITCHEN_SETTINGS
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.FIXTURE_ZONE
import com.asmahood.sous.engine.snapshot.KitchenBuilder
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class MarinadeTimingTest {

    private val today = FIXTURE_TODAY
    private val tomorrow = today.plusDays(1)

    private fun KitchenBuilder.marinade(name: String = "Yogurt marinade") = recipe(name, type = RecipeType.MARINADE)

    private fun KitchenBuilder.marinated(name: String = "Kebabs", minHours: Double? = 4.0, maxHours: Double? = null) =
        recipe(name, seasoning = Seasoning.MARINATED, marinateMinHours = minHours, marinateMaxHours = maxHours)

    private val marinade: Recipe = kitchen { marinade() }.recipes.single()

    /** A lone marinated main (or a recipe of [type]) with the given hours. */
    private fun dish(type: RecipeType = RecipeType.MAIN, minHours: Double? = 4.0, maxHours: Double? = null): Recipe {
        lateinit var recipe: Recipe
        kitchen {
            recipe = recipe("Kebabs", type = type, seasoning = Seasoning.MARINATED, marinateMinHours = minHours, marinateMaxHours = maxHours)
        }
        return recipe
    }

    private fun of(dish: Recipe, marinade: Recipe = this.marinade, date: LocalDate = tomorrow, zone: ZoneId = FIXTURE_ZONE) =
        MarinadeTiming.of(DEFAULT_KITCHEN_SETTINGS, zone, date, MealType.DINNER, marinade, dish)

    private fun timing(
        dish: Recipe = dish(),
        date: LocalDate = tomorrow,
        mealType: MealType = MealType.DINNER,
        zone: ZoneId = FIXTURE_ZONE,
    ): MarinadeTiming = MarinadeTiming.of(DEFAULT_KITCHEN_SETTINGS, zone, date, mealType, marinade, dish).shouldNotBeNull()

    // ---- Start time (AC3) ----

    @Test
    fun `a dinner marinade starts its minimum hours before dinner time`() {
        val t = timing()
        t.mealAt.toLocalDateTime() shouldBe tomorrow.atTime(18, 0)
        t.startAt.toLocalDateTime() shouldBe tomorrow.atTime(14, 0)
        t.marinateMinHours shouldBe 4.0
        t.marinadeId shouldBe 1L
        t.dishId shouldBe 1L
    }

    @Test
    fun `a lunch marinade counts back from noon`() {
        timing(dish(minHours = 8.0), mealType = MealType.LUNCH).startAt.toLocalDateTime() shouldBe tomorrow.atTime(4, 0)
    }

    @Test
    fun `the meal time is the user's dinner time or noon`() {
        val late = DEFAULT_KITCHEN_SETTINGS.copy(dinnerTime = LocalTime.of(20, 30))
        MarinadeTiming.mealTime(late, MealType.DINNER) shouldBe LocalTime.of(20, 30)
        MarinadeTiming.mealTime(late, MealType.LUNCH) shouldBe LocalTime.NOON
    }

    @Test
    fun `a long marinade starts days before`() {
        timing(dish(minHours = 36.0)).startAt.toLocalDateTime() shouldBe today.atTime(6, 0)
    }

    @Test
    fun `fractional hours count to the minute`() {
        timing(dish(minHours = 0.75)).startAt.toLocalDateTime() shouldBe tomorrow.atTime(17, 15)
    }

    @Test
    fun `the maximum gives the earliest start`() {
        val t = timing(dish(minHours = 4.0, maxHours = 24.0))
        t.marinateMaxHours shouldBe 24.0
        t.earliestStartAt.shouldNotBeNull().toLocalDateTime() shouldBe today.atTime(18, 0)
        timing().earliestStartAt.shouldBeNull()
    }

    @Test
    fun `hours are elapsed time across a clock change`() {
        // New York falls back on Sunday 2026-11-01: that day has 25 hours.
        val t = timing(dish(minHours = 24.0), date = LocalDate.of(2026, 11, 1), zone = ZoneId.of("America/New_York"))
        t.startAt.toLocalDateTime() shouldBe LocalDateTime.of(2026, 10, 31, 19, 0)
    }

    @Test
    fun `only a marinade on a dish with a minimum time has a timing`() {
        of(dish(minHours = null)).shouldBeNull()
        of(dish(), marinade = dish(type = RecipeType.SPICE_RUB)).shouldBeNull()
        of(dish(), marinade = dish()).shouldBeNull()
    }

    @Test
    fun `the hours are the dish's, not the marinade's`() {
        val oldHours = kitchen { recipe("Yogurt marinade", type = RecipeType.MARINADE, marinateMinHours = 12.0) }.recipes.single()
        of(dish(minHours = 1.0), marinade = oldHours).shouldNotBeNull().marinateMinHours shouldBe 1.0
        of(dish(minHours = null), marinade = oldHours).shouldBeNull()
    }

    @Test
    fun `one marinade can take 1 hour on chicken and 4 on beef`() {
        val k = kitchen {
            val yogurt = marinade()
            planned(marinated("Chicken thighs", minHours = 1.0), on = tomorrow, seasonings = listOf(yogurt))
            planned(marinated("Beef skewers", minHours = 4.0), on = tomorrow.plusDays(1), seasonings = listOf(yogurt))
        }
        MarinadeTiming.forMeal(k, 1L).shouldNotBeNull().startAt.toLocalDateTime() shouldBe tomorrow.atTime(17, 0)
        MarinadeTiming.forMeal(k, 2L).shouldNotBeNull().startAt.toLocalDateTime() shouldBe tomorrow.plusDays(1).atTime(14, 0)
    }

    @Test
    fun `a marinated dish without a time is not set`() {
        MarinadeTiming.hoursNotSet(dish(minHours = null)) shouldBe true
        MarinadeTiming.hoursNotSet(dish(minHours = Double.NaN)) shouldBe true
        MarinadeTiming.hoursNotSet(dish(minHours = 2.0)) shouldBe false
        val rubbed = kitchen { recipe("Steak", seasoning = Seasoning.RUBBED) }.recipes.single()
        MarinadeTiming.hoursNotSet(rubbed) shouldBe false
    }

    @Test
    fun `unusable stored hours give no timing rather than failing`() {
        of(dish(minHours = -1.0)).shouldBeNull()
        of(dish(minHours = Double.NaN)).shouldBeNull()
        timing(dish(minHours = 4.0, maxHours = 2.0)).run {
            marinateMaxHours.shouldBeNull()
            earliestStartAt.shouldBeNull()
        }
    }

    @Test
    fun `negative hours are rejected`() {
        shouldThrow<IllegalArgumentException> { timing().copy(marinateMinHours = -1.0) }
    }

    // ---- Too late (AC5) ----

    @Test
    fun `it's too late only once the start has passed`() {
        val t = timing()
        val start = t.startAt.toInstant()
        t.tooLate(start.minusSeconds(60)) shouldBe false
        t.tooLate(start) shouldBe false
        t.tooLate(start.plusSeconds(60)) shouldBe true
    }

    // ---- For a planned meal ----

    @Test
    fun `a planned meal's timing comes from its marinade dish, its main and slot`() {
        val k = kitchen {
            val rub = recipe("Smoky rub", type = RecipeType.SPICE_RUB, marinateMinHours = 2.0)
            planned(marinated(minHours = 6.0), on = tomorrow, mealType = MealType.LUNCH, seasonings = listOf(rub, marinade()))
        }
        val t = MarinadeTiming.forMeal(k, 1L).shouldNotBeNull()
        t.marinadeId shouldBe 3L
        t.dishId shouldBe 2L
        t.startAt.toLocalDateTime() shouldBe tomorrow.atTime(6, 0)
    }

    @Test
    fun `no timing without a planned meal on the plan, a marinade and the dish's time`() {
        val k = kitchen {
            val kebabs = marinated()
            val yogurt = marinade()
            planned(kebabs, on = tomorrow)
            cooked(kebabs, on = today.minusDays(1))
            planned(kebabs, on = tomorrow.plusDays(1), seasonings = listOf(yogurt))
            planned(marinated("Tofu", minHours = null), on = tomorrow.plusDays(2), seasonings = listOf(yogurt))
        }
        MarinadeTiming.forMeal(k, 1L).shouldBeNull() // no marinade
        MarinadeTiming.forMeal(k, 2L).shouldBeNull() // cooked
        MarinadeTiming.forMeal(k, 5L).shouldBeNull() // unknown
        MarinadeTiming.forMeal(k, 4L).shouldBeNull() // time not set
        MarinadeTiming.forMeal(k, 3L).shouldNotBeNull()
        MarinadeTiming.forMeal(k.copy(planSlots = k.planSlots.filter { it.mealId != 3L }), 3L).shouldBeNull()
        MarinadeTiming.forMeal(k.copy(recipes = k.recipes.filter { it.id != 2L }), 3L).shouldBeNull()
    }
}
