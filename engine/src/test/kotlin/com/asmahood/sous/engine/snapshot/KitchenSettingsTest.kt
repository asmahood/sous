package com.asmahood.sous.engine.snapshot

import com.asmahood.sous.engine.model.MealType
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.DayOfWeek

class KitchenSettingsTest {

    private val settings = DEFAULT_KITCHEN_SETTINGS.copy(maxCookMinutesWeeknight = 45, maxCookMinutesWeekend = 120)

    // FIXTURE_TODAY is a Monday.
    private val monday = FIXTURE_TODAY
    private val friday = monday.plusDays(4)
    private val saturday = monday.plusDays(5)
    private val sunday = monday.plusDays(6)

    @Test
    fun `weekend days come from the settings`() {
        settings.isWeekend(monday) shouldBe false
        settings.isWeekend(saturday) shouldBe true
        settings.isWeekend(sunday) shouldBe true

        val friSat = settings.copy(weekendDays = setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY))
        friSat.isWeekend(friday) shouldBe true
        friSat.isWeekend(sunday) shouldBe false
    }

    @Test
    fun `cook-time limit is the weeknight or weekend one`() {
        settings.maxCookMinutes(monday) shouldBe 45
        settings.maxCookMinutes(saturday) shouldBe 120
        DEFAULT_KITCHEN_SETTINGS.maxCookMinutes(sunday) shouldBe null
        settings.copy(maxCookMinutesWeeknight = null).maxCookMinutes(friday) shouldBe null
    }

    @Test
    fun `default portions by meal type`() {
        val settings = settings.copy(dinnerPortions = 4, lunchPortions = 2)
        settings.defaultPortions(MealType.DINNER) shouldBe 4
        settings.defaultPortions(MealType.LUNCH) shouldBe 2
    }

    @Test
    fun `invalid settings are rejected`() {
        shouldThrow<IllegalArgumentException> { settings.copy(dinnerPortions = 0) }
        shouldThrow<IllegalArgumentException> { settings.copy(lunchPortions = 0) }
        shouldThrow<IllegalArgumentException> { settings.copy(useSoonWindowDays = -1) }
        shouldThrow<IllegalArgumentException> { settings.copy(maxLeftoverDays = -1) }
        shouldThrow<IllegalArgumentException> { settings.copy(maxCookMinutesWeeknight = 0) }
        shouldThrow<IllegalArgumentException> { settings.copy(maxCookMinutesWeekend = 0) }
        settings.copy(useSoonWindowDays = 0, maxLeftoverDays = 0).useSoonWindowDays shouldBe 0
    }

    @Test
    fun `a protein threshold under 1 g is rejected`() {
        shouldThrow<IllegalArgumentException> { settings.nutrition.copy(proteinThresholdGrams = 0) }
        settings.nutrition.copy(proteinThresholdGrams = 1).proteinThresholdGrams shouldBe 1
    }
}
