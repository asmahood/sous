package com.asmahood.sous.data.plan

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * This week and next week around [today] (#372): the only weeks the Plan tab shows and the only
 * days a picker offers. [thisWeek] and [nextWeek] are the first days of the weeks, which start on
 * the device locale's first day of the week, as stats' weeks do.
 */
data class PlanWindow(val today: LocalDate, val thisWeek: LocalDate) {
    val nextWeek: LocalDate get() = thisWeek.plusDays(DAYS_PER_WEEK)

    /** The last day of next week. */
    val end: LocalDate get() = nextWeek.plusDays(DAYS_PER_WEEK - 1)

    /** Whether [date] can be picked: today through the end of next week. */
    operator fun contains(date: LocalDate): Boolean = !date.isBefore(today) && !date.isAfter(end)

    /** The days a picker offers: today through the end of next week, in order. */
    fun pickableDays(): List<LocalDate> = generateSequence(today) { it.plusDays(1) }.takeWhile { !it.isAfter(end) }.toList()

    private companion object {
        const val DAYS_PER_WEEK = 7L
    }
}

/** The plan's weeks around [today], starting on [firstDay]. */
fun planWindow(today: LocalDate, firstDay: DayOfWeek = localeFirstDayOfWeek()): PlanWindow =
    PlanWindow(today, today.with(TemporalAdjusters.previousOrSame(firstDay)))

/** The device locale's first day of the week: where the app's weeks start (plan and stats). */
fun localeFirstDayOfWeek(): DayOfWeek = WeekFields.of(Locale.getDefault()).firstDayOfWeek
