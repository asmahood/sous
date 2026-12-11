package com.asmahood.sous.engine.snapshot

import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Nutrient
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/**
 * The user settings the engine reads. The app maps every value from its own
 * settings, so there are no defaults here.
 */
data class KitchenSettings(
    /** Household portions: the default for dinners and suggestions. */
    val dinnerPortions: Int,
    /** Default portions for lunches. */
    val lunchPortions: Int,
    /** When dinner is eaten: the deadline for thawing and marinating "tonight". */
    val dinnerTime: LocalTime,
    /** Items due within this many days of today are "use soon". */
    val useSoonWindowDays: Int,
    /** Leftovers can be assigned at most this many days after cooking. */
    val maxLeftoverDays: Int,
    /** Weeknight cook-time limit in minutes; null means no limit. */
    val maxCookMinutesWeeknight: Int?,
    /** Weekend cook-time limit in minutes; null means no limit. */
    val maxCookMinutesWeekend: Int?,
    val weekendDays: Set<DayOfWeek>,
    /** Nutrition favour, go-easy and "High in protein" settings. */
    val nutrition: NutritionPreferences,
) {
    init {
        require(dinnerPortions > 0) { "dinnerPortions must be positive, was $dinnerPortions" }
        require(lunchPortions > 0) { "lunchPortions must be positive, was $lunchPortions" }
        require(useSoonWindowDays >= 0) { "useSoonWindowDays must be >= 0, was $useSoonWindowDays" }
        require(maxLeftoverDays >= 0) { "maxLeftoverDays must be >= 0, was $maxLeftoverDays" }
        require(maxCookMinutesWeeknight == null || maxCookMinutesWeeknight > 0) {
            "maxCookMinutesWeeknight must be positive when set, was $maxCookMinutesWeeknight"
        }
        require(maxCookMinutesWeekend == null || maxCookMinutesWeekend > 0) {
            "maxCookMinutesWeekend must be positive when set, was $maxCookMinutesWeekend"
        }
    }

    fun isWeekend(date: LocalDate): Boolean = date.dayOfWeek in weekendDays

    /** The cook-time limit for [date] in minutes, or null if that day has none. */
    fun maxCookMinutes(date: LocalDate): Int? =
        if (isWeekend(date)) maxCookMinutesWeekend else maxCookMinutesWeeknight

    /** Default portions for a [mealType], before any per-slot override. */
    fun defaultPortions(mealType: MealType): Int = when (mealType) {
        MealType.LUNCH -> lunchPortions
        MealType.DINNER -> dinnerPortions
    }
}

/**
 * The user's nutrition preferences: the nutrients to [favour] and to [goEasy] on
 * when ranking suggestions, and the per-serving protein at or above which a
 * recipe is "High in protein".
 */
data class NutritionPreferences(
    val favour: Set<Nutrient>,
    val goEasy: Set<Nutrient>,
    val proteinThresholdGrams: Int,
) {
    init {
        require(proteinThresholdGrams >= 1) { "proteinThresholdGrams must be at least 1, was $proteinThresholdGrams" }
    }
}
