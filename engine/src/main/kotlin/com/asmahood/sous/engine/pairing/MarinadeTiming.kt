package com.asmahood.sous.engine.pairing

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.snapshot.KitchenSettings
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.roundToLong

/**
 * When marinade [marinadeId] has to start (#15 AC3, AC5): the meal is eaten at [mealAt], so the
 * marinade starts [marinateMinHours] before it, and no earlier than [marinateMaxHours] before it
 * when the marinade sets a maximum.
 *
 * Times are in the kitchen's zone; hours are counted as elapsed time, so a clock change in the
 * window doesn't shift them. Fractional hours are rounded to whole minutes.
 */
data class MarinadeTiming(
    /** The marinade recipe. */
    val marinadeId: Long,
    /** The planned day at the meal's time ([mealTime]). */
    val mealAt: ZonedDateTime,
    val marinateMinHours: Double,
    /** Null when the marinade has no maximum. */
    val marinateMaxHours: Double?,
) {
    init {
        require(marinateMinHours >= 0) { "marinateMinHours must not be negative, was $marinateMinHours" }
    }

    /** The latest time to start marinating for the minimum time. */
    val startAt: ZonedDateTime = mealAt.minus(hours(marinateMinHours))

    /** The earliest time to start without marinating longer than the maximum; null without one. */
    val earliestStartAt: ZonedDateTime? = marinateMaxHours?.let { mealAt.minus(hours(it)) }

    /** True when it's past [startAt] at [now]: too late to marinate for the minimum time (AC5). */
    fun tooLate(now: Instant): Boolean = now.isAfter(startAt.toInstant())

    companion object {

        /** Lunch is eaten at noon: lunch marinades count back from it. */
        val LUNCH_TIME: LocalTime = LocalTime.NOON

        private const val MINUTES_PER_HOUR = 60.0

        /** When a [mealType] is eaten: dinner at the user's dinner time, lunch at [LUNCH_TIME]. */
        fun mealTime(settings: KitchenSettings, mealType: MealType): LocalTime = when (mealType) {
            MealType.LUNCH -> LUNCH_TIME
            MealType.DINNER -> settings.dinnerTime
        }

        /**
         * The timing of [marinade] for the [mealType] on [date] in [zone]; null unless it's a
         * [RecipeType.MARINADE] with a usable minimum marinating time (finite, not negative). A
         * maximum below the minimum is ignored.
         */
        fun of(
            settings: KitchenSettings,
            zone: ZoneId,
            date: LocalDate,
            mealType: MealType,
            marinade: Recipe,
        ): MarinadeTiming? {
            if (marinade.type != RecipeType.MARINADE) return null
            val minHours = marinade.marinateMinHours?.takeIf { it.isFinite() && it >= 0 } ?: return null
            return MarinadeTiming(
                marinadeId = marinade.id,
                mealAt = date.atTime(mealTime(settings, mealType)).atZone(zone),
                marinateMinHours = minHours,
                marinateMaxHours = marinade.marinateMaxHours?.takeIf { it.isFinite() && it >= minHours },
            )
        }

        /**
         * The marinade timing of planned meal [mealId]: its marinade (the first seasoning dish
         * that is a marinade with a minimum time) on the day and meal of its cook slot. Null for a
         * meal that isn't planned, isn't on the plan, or has no such marinade.
         */
        fun forMeal(kitchen: KitchenSnapshot, mealId: Long): MarinadeTiming? {
            val meal = kitchen.meals.firstOrNull { it.id == mealId } ?: return null
            if (meal.status != MealStatus.PLANNED) return null
            val slot = kitchen.cookSlotOf(mealId) ?: return null
            return kitchen.dishesOf(mealId).asSequence()
                .filter { it.role == DishRole.SEASONING }
                .mapNotNull { dish -> dish.recipeId?.let { kitchen.recipe(it) } }
                .firstNotNullOfOrNull { of(kitchen.settings, kitchen.zone, slot.date, slot.mealType, it) }
        }

        private fun hours(hours: Double): Duration = Duration.ofMinutes((hours * MINUTES_PER_HOUR).roundToLong())
    }
}
