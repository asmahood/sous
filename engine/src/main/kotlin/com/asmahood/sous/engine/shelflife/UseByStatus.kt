package com.asmahood.sous.engine.shelflife

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * How close an item is to its use-by. The use-by date is the last good day:
 * an item is expired from the day after it.
 */
enum class UseByStatus {
    FINE,
    USE_SOON,
    EXPIRED,
    ;

    companion object {

        /**
         * Status of an item with use-by [useBy] on [today]. Use soon covers today
         * through [useSoonWindowDays] days ahead. An item with no use-by (never
         * expires) is always [FINE], never [USE_SOON].
         */
        fun of(useBy: LocalDate?, today: LocalDate, useSoonWindowDays: Int): UseByStatus {
            require(useSoonWindowDays >= 0) { "useSoonWindowDays must be >= 0, was $useSoonWindowDays" }
            if (useBy == null) return FINE
            val daysLeft = daysBetween(today, useBy)
            return when {
                daysLeft < 0 -> EXPIRED
                daysLeft <= useSoonWindowDays -> USE_SOON
                else -> FINE
            }
        }
    }
}

/** Calendar days from [from] to [to]: positive when [to] is later. */
internal fun daysBetween(from: LocalDate, to: LocalDate): Long = ChronoUnit.DAYS.between(from, to)
