package com.asmahood.sous.notifications.digest

import android.content.res.Resources
import com.asmahood.sous.R
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.engine.digest.Digest
import com.asmahood.sous.engine.digest.DigestBuilder
import com.asmahood.sous.engine.digest.DigestMarinade
import com.asmahood.sous.engine.digest.DigestMeal
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.SlotKind
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle

/**
 * A line of the digest as the notification and the Today card say it, in the digest's order:
 * tonight first (#52 AC5), then use soon (AC2), then thaw (AC4), then marinades (AC3, #15 AC4).
 */
sealed interface DigestLine {
    /** Tonight's dinner: its [dishes], main first; [leftovers] when it's a leftovers night. */
    data class Tonight(val dishes: List<String>, val leftovers: Boolean) : DigestLine

    /** The first few distinct [names] to use soon, and how many [more] there are. */
    data class UseSoon(val names: List<String>, val more: Int) : DigestLine

    /** What to move from the freezer to the fridge for tomorrow, distinct [names] in meal order. */
    data class Thaw(val names: List<String>) : DigestLine

    /**
     * Start marinade [name] (recipe [recipeId]) [start] for the meal on [mealDay]: its main dish
     * [dish], or its [mealType] when it has no named dish.
     */
    data class Marinade(
        val recipeId: Long,
        val name: String,
        val start: MarinadeStart,
        val mealDay: MealDay,
        val mealType: MealType,
        val dish: String?,
    ) : DigestLine
}

/** When to start a marinade, as the digest says it, and the latest start time [at]. */
data class MarinadeStart(val day: Day, val at: LocalTime) {
    enum class Day {
        /** The start time has passed: start now. */
        NOW,

        /** Today, from [TONIGHT_FROM] on. */
        TONIGHT,

        /** Earlier today, when the digest comes out before then. */
        TODAY,

        TOMORROW,
    }

    companion object {
        /** A start today from this time on is "tonight". */
        val TONIGHT_FROM: LocalTime = LocalTime.of(17, 0)

        /** When to start a marinade due at [startAt], [late] or not, as the digest on [today] says it. */
        fun of(startAt: LocalDateTime, late: Boolean, today: LocalDate): MarinadeStart {
            val day = when {
                late -> Day.NOW
                startAt.toLocalDate().isAfter(today) -> Day.TOMORROW
                startAt.toLocalTime() >= TONIGHT_FROM -> Day.TONIGHT
                else -> Day.TODAY
            }
            return MarinadeStart(day, startAt.toLocalTime())
        }
    }
}

/** The day of a meal a marinade is for, as the digest on another day names it. */
sealed interface MealDay {
    data object Today : MealDay
    data object Tomorrow : MealDay

    /** Further ahead (a long marinade): named by its weekday. */
    data class Later(val date: LocalDate) : MealDay

    companion object {
        fun of(date: LocalDate, today: LocalDate): MealDay = when {
            !date.isAfter(today) -> Today
            date == today.plusDays(1) -> Tomorrow
            else -> Later(date)
        }
    }
}

/** The dishes that name a meal: seasonings left out. */
internal fun namingDishes(dishes: List<MealDish>): List<MealDish> = dishes.filter { it.role != DishRole.SEASONING }

/** The dish a meal is known by: its main, else its first named dish; null when it has none. */
internal fun mainDish(meal: DigestMeal): MealDish? =
    namingDishes(meal.dishes).let { named -> named.firstOrNull { it.role == DishRole.MAIN } ?: named.firstOrNull() }

/** The line for [marinade] in the digest on [today]. */
internal fun DigestMarinade.line(today: LocalDate): DigestLine.Marinade = DigestLine.Marinade(
    recipeId = recipeId,
    name = name,
    start = MarinadeStart.of(startAt, late, today),
    mealDay = MealDay.of(forMeal.date, today),
    mealType = forMeal.mealType,
    dish = mainDish(forMeal)?.recipeName,
)

/** How many use-soon names a line shows, like the Use soon card. */
internal const val DIGEST_NAMES_SHOWN = 3

/** This digest's lines, in order; a section with nothing to say has no line. */
fun Digest.lines(): List<DigestLine> = buildList {
    tonight?.let { meal ->
        val dishes = namingDishes(meal.dishes).map { it.recipeName }
        if (dishes.isNotEmpty()) add(DigestLine.Tonight(dishes, leftovers = meal.kind == SlotKind.LEFTOVERS))
    }
    val useSoonNames = useSoon.map { it.name }.distinctBy { it.lowercase() }
    if (useSoonNames.isNotEmpty()) {
        add(DigestLine.UseSoon(useSoonNames.take(DIGEST_NAMES_SHOWN), (useSoonNames.size - DIGEST_NAMES_SHOWN).coerceAtLeast(0)))
    }
    val thawNames = thaw.map { it.name }.distinctBy { it.lowercase() }
    if (thawNames.isNotEmpty()) add(DigestLine.Thaw(thawNames))
    marinades.forEach { add(it.line(date)) }
}

/**
 * The line in words: "Tonight: Chili with rice", "Use soon: spinach, chicken, +2", "Thaw for
 * tomorrow: salmon", "Start Teriyaki marinade tonight for tomorrow's Salmon".
 */
fun DigestLine.text(resources: Resources): String = when (this) {
    is DigestLine.Tonight -> {
        val meal = dishesText(resources, dishes)
        resources.getString(if (leftovers) R.string.digest_line_tonight_leftovers else R.string.digest_line_tonight, meal)
    }
    is DigestLine.UseSoon -> {
        val list = names.joinToString(", ")
        val named = if (more > 0) resources.getString(R.string.digest_names_more, list, more) else list
        resources.getString(R.string.digest_line_use_soon, named)
    }
    is DigestLine.Thaw -> resources.getString(R.string.digest_line_thaw, names.joinToString(", "))
    is DigestLine.Marinade -> {
        val time = timeText(resources, start.at)
        val whenText = when (start.day) {
            MarinadeStart.Day.NOW -> resources.getString(R.string.digest_marinade_now)
            MarinadeStart.Day.TONIGHT -> resources.getString(R.string.digest_marinade_tonight)
            MarinadeStart.Day.TODAY -> resources.getString(R.string.digest_marinade_at, time)
            MarinadeStart.Day.TOMORROW -> resources.getString(R.string.digest_marinade_tomorrow_at, time)
        }
        val what = dish ?: resources.getString(if (mealType == MealType.LUNCH) R.string.digest_meal_lunch else R.string.digest_meal_dinner)
        val forText = when (mealDay) {
            MealDay.Today -> resources.getString(
                if (mealType == MealType.LUNCH) R.string.digest_marinade_for_today else R.string.digest_marinade_for_tonight,
                what,
            )
            MealDay.Tomorrow -> resources.getString(R.string.digest_marinade_for_tomorrow, what)
            is MealDay.Later -> resources.getString(R.string.digest_marinade_for_day, weekdayText(resources, mealDay.date), what)
        }
        resources.getString(R.string.digest_line_marinade, name, whenText, forText)
    }
}

/** [time] in the locale's short form: "2:00 PM", "14:00". */
internal fun timeText(resources: Resources, time: LocalTime): String =
    time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(resources.configuration.locales[0]))

/** [date]'s weekday, in full: "Saturday". */
internal fun weekdayText(resources: Resources, date: LocalDate): String =
    date.dayOfWeek.getDisplayName(TextStyle.FULL, resources.configuration.locales[0])

/** Marinating hours to at most one decimal, as the recipe shows them: "4", "2.5". */
internal fun marinateHoursText(hours: Double): String =
    BigDecimal.valueOf(hours).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

/** "Chili", "Chili with rice", "Chili with rice and slaw", as the Tonight card names a meal. */
internal fun dishesText(resources: Resources, dishes: List<String>): String = when (dishes.size) {
    1 -> dishes.single()
    else -> {
        val sides = dishes.drop(1)
        val sidesText = if (sides.size == 1) {
            sides.single()
        } else {
            resources.getString(R.string.plan_dishes_and, sides.dropLast(1).joinToString(", "), sides.last())
        }
        resources.getString(R.string.plan_dishes_with, dishes.first(), sidesText)
    }
}

/** The digest for this kitchen state, as lines; empty when there's nothing to report. */
fun KitchenState.digestLines(): List<DigestLine> =
    DigestBuilder.build(snapshot, simulation)?.lines().orEmpty()
