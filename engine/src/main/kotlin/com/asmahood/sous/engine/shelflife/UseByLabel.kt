package com.asmahood.sous.engine.shelflife

import java.time.LocalDate

/**
 * An item's use-by relative to today, for the app to word ("Use by Thu · 2 days",
 * "Use by today", "Expired yesterday").
 *
 * [days] is never negative: days left for the upcoming kinds, days ago for the
 * expired ones. [date] is always the use-by date, so the app can show its
 * weekday or a short date.
 */
data class UseByLabel(val kind: Kind, val days: Int, val date: LocalDate) {

    enum class Kind {
        /** Use by today: "Use by today". */
        TODAY,

        /** Use by tomorrow: "Use by tomorrow". */
        TOMORROW,

        /** 2 to 6 days left, where the weekday is unambiguous: "Use by Thu · 2 days". */
        WEEKDAY,

        /** 7 or more days left, where a weekday would repeat today's: "Use by 14 Dec · 9 days". */
        DATE,

        /** Expired yesterday: "Expired yesterday". */
        EXPIRED_YESTERDAY,

        /** Expired 2 or more days ago: "Expired 3 days ago". */
        EXPIRED_DAYS_AGO,
    }

    companion object {

        /** Last day count shown as a weekday; from the next day on the label shows the date. */
        const val LAST_WEEKDAY_DAYS = 6

        /** Label for use-by [useBy] on [today], or null when there is no use-by (never expires). */
        fun of(useBy: LocalDate?, today: LocalDate): UseByLabel? {
            if (useBy == null) return null
            val daysLeft = daysBetween(today, useBy)
            val kind = when {
                daysLeft < -1 -> Kind.EXPIRED_DAYS_AGO
                daysLeft == -1L -> Kind.EXPIRED_YESTERDAY
                daysLeft == 0L -> Kind.TODAY
                daysLeft == 1L -> Kind.TOMORROW
                daysLeft <= LAST_WEEKDAY_DAYS -> Kind.WEEKDAY
                else -> Kind.DATE
            }
            return UseByLabel(kind, Math.toIntExact(Math.abs(daysLeft)), useBy)
        }
    }
}
