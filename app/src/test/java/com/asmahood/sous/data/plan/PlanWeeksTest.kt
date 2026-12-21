package com.asmahood.sous.data.plan

import com.asmahood.sous.testing.LocaleRule
import com.asmahood.sous.testing.SousJUnitRunner
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** This week and next week (#372), around Tuesday 8 December 2026. */
@RunWith(SousJUnitRunner::class)
class PlanWeeksTest {

    @get:Rule
    val localeRule = LocaleRule(Locale.UK)

    private val tuesday = LocalDate.of(2026, 12, 8)

    @Test
    fun `weeks start on Monday in the UK`() {
        assertEquals(DayOfWeek.MONDAY, localeFirstDayOfWeek())
        val window = planWindow(tuesday)

        assertEquals(LocalDate.of(2026, 12, 7), window.thisWeek)
        assertEquals(LocalDate.of(2026, 12, 14), window.nextWeek)
        assertEquals(LocalDate.of(2026, 12, 20), window.end)
    }

    @Test
    fun `weeks start on Sunday in the US`() {
        Locale.setDefault(Locale.US)
        val window = planWindow(tuesday)

        assertEquals(DayOfWeek.SUNDAY, localeFirstDayOfWeek())
        assertEquals(LocalDate.of(2026, 12, 6), window.thisWeek)
        assertEquals(LocalDate.of(2026, 12, 13), window.nextWeek)
        assertEquals(LocalDate.of(2026, 12, 19), window.end)
    }

    @Test
    fun `on the first day of the week, it is this week's start and two full weeks are pickable`() {
        val monday = LocalDate.of(2026, 12, 14)
        val window = planWindow(monday, DayOfWeek.MONDAY)

        assertEquals(monday, window.thisWeek)
        assertEquals(14, window.pickableDays().size)
        assertEquals(LocalDate.of(2026, 12, 27), window.end)
    }

    @Test
    fun `on the last day of the week, eight days are pickable`() {
        val sunday = LocalDate.of(2026, 12, 13)
        val window = planWindow(sunday, DayOfWeek.MONDAY)

        assertEquals(LocalDate.of(2026, 12, 7), window.thisWeek)
        assertEquals((0L..7L).map(sunday::plusDays), window.pickableDays())
    }

    @Test
    fun `across a year end`() {
        val newYearsEve = LocalDate.of(2026, 12, 31) // a Thursday
        val window = planWindow(newYearsEve, DayOfWeek.MONDAY)

        assertEquals(LocalDate.of(2026, 12, 28), window.thisWeek)
        assertEquals(LocalDate.of(2027, 1, 4), window.nextWeek)
        assertEquals(LocalDate.of(2027, 1, 10), window.end)
    }

    @Test
    fun `contains today through the end of next week only`() {
        val window = planWindow(tuesday, DayOfWeek.MONDAY)

        assertFalse(tuesday.minusDays(1) in window) // this week, but past
        assertTrue(tuesday in window)
        assertTrue(window.end in window)
        assertFalse(window.end.plusDays(1) in window)
        assertEquals(tuesday, window.pickableDays().first())
        assertEquals(window.end, window.pickableDays().last())
    }
}
