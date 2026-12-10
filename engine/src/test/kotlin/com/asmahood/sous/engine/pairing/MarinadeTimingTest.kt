package com.asmahood.sous.engine.pairing

import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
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

    private fun KitchenBuilder.marinade(name: String = "Yogurt marinade", minHours: Double? = 4.0, maxHours: Double? = null) =
        recipe(name, type = RecipeType.MARINADE, marinateMinHours = minHours, marinateMaxHours = maxHours)

    /** A lone recipe of [type] with the given hours. */
    private fun recipe(type: RecipeType = RecipeType.MARINADE, minHours: Double? = 4.0, maxHours: Double? = null): Recipe {
        lateinit var recipe: Recipe
        kitchen { recipe = recipe("Marinade", type = type, marinateMinHours = minHours, marinateMaxHours = maxHours) }
        return recipe
    }

    private fun timing(
        marinade: Recipe = recipe(),
        date: LocalDate = tomorrow,
        mealType: MealType = MealType.DINNER,
        zone: ZoneId = FIXTURE_ZONE,
    ): MarinadeTiming = MarinadeTiming.of(DEFAULT_KITCHEN_SETTINGS, zone, date, mealType, marinade).shouldNotBeNull()

    // ---- Start time (AC3) ----

    @Test
    fun `a dinner marinade starts its minimum hours before dinner time`() {
        val t = timing()
        t.mealAt.toLocalDateTime() shouldBe tomorrow.atTime(18, 0)
        t.startAt.toLocalDateTime() shouldBe tomorrow.atTime(14, 0)
        t.marinateMinHours shouldBe 4.0
        t.marinadeId shouldBe 1L
    }

    @Test
    fun `a lunch marinade counts back from noon`() {
        timing(recipe(minHours = 8.0), mealType = MealType.LUNCH).startAt.toLocalDateTime() shouldBe tomorrow.atTime(4, 0)
    }

    @Test
    fun `the meal time is the user's dinner time or noon`() {
        val late = DEFAULT_KITCHEN_SETTINGS.copy(dinnerTime = LocalTime.of(20, 30))
        MarinadeTiming.mealTime(late, MealType.DINNER) shouldBe LocalTime.of(20, 30)
        MarinadeTiming.mealTime(late, MealType.LUNCH) shouldBe LocalTime.NOON
    }

    @Test
    fun `a long marinade starts days before`() {
        timing(recipe(minHours = 36.0)).startAt.toLocalDateTime() shouldBe today.atTime(6, 0)
    }

    @Test
    fun `fractional hours count to the minute`() {
        timing(recipe(minHours = 0.75)).startAt.toLocalDateTime() shouldBe tomorrow.atTime(17, 15)
    }

    @Test
    fun `the maximum gives the earliest start`() {
        val t = timing(recipe(minHours = 4.0, maxHours = 24.0))
        t.marinateMaxHours shouldBe 24.0
        t.earliestStartAt.shouldNotBeNull().toLocalDateTime() shouldBe today.atTime(18, 0)
        timing().earliestStartAt.shouldBeNull()
    }

    @Test
    fun `hours are elapsed time across a clock change`() {
        // New York falls back on Sunday 2026-11-01: that day has 25 hours.
        val t = timing(recipe(minHours = 24.0), date = LocalDate.of(2026, 11, 1), zone = ZoneId.of("America/New_York"))
        t.startAt.toLocalDateTime() shouldBe LocalDateTime.of(2026, 10, 31, 19, 0)
    }

    @Test
    fun `only a marinade with a minimum time has a timing`() {
        MarinadeTiming.of(DEFAULT_KITCHEN_SETTINGS, FIXTURE_ZONE, tomorrow, MealType.DINNER, recipe(minHours = null)).shouldBeNull()
        MarinadeTiming.of(DEFAULT_KITCHEN_SETTINGS, FIXTURE_ZONE, tomorrow, MealType.DINNER, recipe(type = RecipeType.SPICE_RUB))
            .shouldBeNull()
        MarinadeTiming.of(DEFAULT_KITCHEN_SETTINGS, FIXTURE_ZONE, tomorrow, MealType.DINNER, recipe(type = RecipeType.MAIN))
            .shouldBeNull()
    }

    @Test
    fun `unusable stored hours give no timing rather than failing`() {
        MarinadeTiming.of(DEFAULT_KITCHEN_SETTINGS, FIXTURE_ZONE, tomorrow, MealType.DINNER, recipe(minHours = -1.0)).shouldBeNull()
        MarinadeTiming.of(DEFAULT_KITCHEN_SETTINGS, FIXTURE_ZONE, tomorrow, MealType.DINNER, recipe(minHours = Double.NaN))
            .shouldBeNull()
        timing(recipe(minHours = 4.0, maxHours = 2.0)).run {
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
    fun `a planned meal's timing comes from its marinade dish and slot`() {
        val k = kitchen {
            val rub = recipe("Smoky rub", type = RecipeType.SPICE_RUB, marinateMinHours = 2.0)
            planned(recipe("Kebabs"), on = tomorrow, mealType = MealType.LUNCH, seasonings = listOf(rub, marinade(minHours = 6.0)))
        }
        val t = MarinadeTiming.forMeal(k, 1L).shouldNotBeNull()
        t.marinadeId shouldBe 3L
        t.startAt.toLocalDateTime() shouldBe tomorrow.atTime(6, 0)
    }

    @Test
    fun `no timing without a planned meal on the plan and a marinade`() {
        val k = kitchen {
            val kebabs = recipe("Kebabs")
            val yogurt = marinade()
            planned(kebabs, on = tomorrow)
            cooked(kebabs, on = today.minusDays(1))
            planned(kebabs, on = tomorrow.plusDays(1), seasonings = listOf(yogurt))
        }
        MarinadeTiming.forMeal(k, 1L).shouldBeNull() // no marinade
        MarinadeTiming.forMeal(k, 2L).shouldBeNull() // cooked
        MarinadeTiming.forMeal(k, 4L).shouldBeNull() // unknown
        MarinadeTiming.forMeal(k, 3L).shouldNotBeNull()
        MarinadeTiming.forMeal(k.copy(planSlots = k.planSlots.filter { it.mealId != 3L }), 3L).shouldBeNull()
        MarinadeTiming.forMeal(k.copy(recipes = k.recipes.filter { it.id != 2L }), 3L).shouldBeNull()
    }
}
