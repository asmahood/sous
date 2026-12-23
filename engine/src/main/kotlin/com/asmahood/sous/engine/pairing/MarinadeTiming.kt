package com.asmahood.sous.engine.pairing

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.baseOf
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
 * When marinade [marinadeId] has to start for dish [dishId] (#15 AC3, AC5; #387): the meal is
 * eaten at [mealAt], so the dish goes into the marinade [marinateMinHours] before it, and no
 * earlier than [marinateMaxHours] before it when the dish sets a maximum. The hours are the
 * dish's, not the marinade's: one marinade can take 1 hour on chicken and 4 on beef.
 *
 * Times are in the kitchen's zone; hours are counted as elapsed time, so a clock change in the
 * window doesn't shift them. Fractional hours are rounded to whole minutes.
 */
data class MarinadeTiming(
    /** The marinade recipe. */
    val marinadeId: Long,
    /** The marinated main whose hours these are. */
    val dishId: Long,
    /** The planned day at the meal's time ([mealTime]). */
    val mealAt: ZonedDateTime,
    val marinateMinHours: Double,
    /** Null when the dish has no maximum. */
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
         * The timing of [marinade] on [dish] for the [mealType] on [date] in [zone]; null unless
         * [marinade] is a [RecipeType.MARINADE] and [dish] has a usable minimum marinating time
         * (finite, not negative). With no time set on the dish there is no lead time: Sous never
         * guesses ([hoursNotSet]). A maximum below the minimum is ignored.
         */
        fun of(
            settings: KitchenSettings,
            zone: ZoneId,
            date: LocalDate,
            mealType: MealType,
            marinade: Recipe,
            dish: Recipe,
        ): MarinadeTiming? {
            if (marinade.type != RecipeType.MARINADE) return null
            val minHours = minHoursOf(dish) ?: return null
            return MarinadeTiming(
                marinadeId = marinade.id,
                dishId = dish.id,
                mealAt = date.atTime(mealTime(settings, mealType)).atZone(zone),
                marinateMinHours = minHours,
                marinateMaxHours = dish.marinateMaxHours?.takeIf { it.isFinite() && it >= minHours },
            )
        }

        /**
         * Whether [dish] is a [Seasoning.MARINATED] main with no usable marinate time: "Marinate
         * time not set" (#387 AC3). Such a dish has no lead time and no too-late warning.
         */
        fun hoursNotSet(dish: Recipe): Boolean = dish.seasoning == Seasoning.MARINATED && minHoursOf(dish) == null

        /**
         * The marinade timing of planned meal [mealId]: its first marinade dish (by dish id) whose
         * base dish ([baseOf]) has a minimum time, on the day and meal of its cook slot. Null for
         * a meal that isn't planned, isn't on the plan, or has no such marinade.
         */
        fun forMeal(kitchen: KitchenSnapshot, mealId: Long): MarinadeTiming? {
            val meal = kitchen.meals.firstOrNull { it.id == mealId } ?: return null
            if (meal.status != MealStatus.PLANNED) return null
            val slot = kitchen.cookSlotOf(mealId) ?: return null
            val dishes = kitchen.dishesOf(mealId)
            return dishes.asSequence()
                .filter { it.role == DishRole.SEASONING }
                .sortedBy { it.id }
                .firstNotNullOfOrNull { dish ->
                    val marinade = dish.recipeId?.let { kitchen.recipe(it) } ?: return@firstNotNullOfOrNull null
                    val base = baseOf(dish, dishes)?.recipeId?.let { kitchen.recipe(it) } ?: return@firstNotNullOfOrNull null
                    of(kitchen.settings, kitchen.zone, slot.date, slot.mealType, marinade, base)
                }
        }

        private fun minHoursOf(dish: Recipe): Double? = dish.marinateMinHours?.takeIf { it.isFinite() && it >= 0 }

        private fun hours(hours: Double): Duration = Duration.ofMinutes((hours * MINUTES_PER_HOUR).roundToLong())
    }
}
