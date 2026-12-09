package com.asmahood.sous.ui.cook

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/*
 * Planned meals that hold stock (#40), as the cook review, the Kitchen tab and recipe detail name them.
 */

/** Planned meal [mealId], cooked on [date] at [mealType], named by its dishes in [snapshot]. */
internal fun reservedMealView(snapshot: KitchenSnapshot, mealId: Long, date: LocalDate, mealType: MealType) = ReservedMealView(
    mealId = mealId,
    date = date,
    daysAway = ChronoUnit.DAYS.between(snapshot.today, date),
    mealType = mealType,
    name = snapshot.dishesOf(mealId).takeIf { it.isNotEmpty() }?.joinToString(" & ") { it.recipeName },
)

@Composable
internal fun mealTypeLower(type: MealType): String = stringResource(
    when (type) {
        MealType.LUNCH -> R.string.meal_type_lunch_lower
        MealType.DINNER -> R.string.meal_type_dinner_lower
    },
)

/**
 * A planned meal in a sentence: "Thursday’s Stew" or "tomorrow’s dinner" within the week ahead,
 * "Stew on Thu 17 Dec" further out. A meal without dishes goes by its type.
 */
@Composable
internal fun reservedMealText(meal: ReservedMealView): String {
    val locale = LocalConfiguration.current.locales[0]
    val name = meal.name ?: mealTypeLower(meal.mealType)
    val day = when (meal.daysAway) {
        0L -> stringResource(R.string.cook_reserved_day_today)
        1L -> stringResource(R.string.cook_reserved_day_tomorrow)
        in 2L..6L -> meal.date.format(DateTimeFormatter.ofPattern("EEEE", locale))
        else -> return stringResource(R.string.cook_reserved_meal_far, name, meal.date.format(DateTimeFormatter.ofPattern("EEE d MMM", locale)))
    }
    return stringResource(R.string.cook_reserved_meal_near, day, name)
}

/** "today", "tomorrow", a weekday within the week ("Thu"), else a date ("Thu 18 Dec"): "300 g reserved for Thu". */
@Composable
internal fun shortDayText(date: LocalDate, today: LocalDate): String {
    val locale = LocalConfiguration.current.locales[0]
    return when {
        date == today -> stringResource(R.string.recipe_day_today)
        date == today.plusDays(1) -> stringResource(R.string.recipe_day_tomorrow)
        date.isAfter(today) && date.isBefore(today.plusDays(7)) -> date.format(DateTimeFormatter.ofPattern("EEE", locale))
        else -> date.format(DateTimeFormatter.ofPattern("EEE d MMM", locale))
    }
}
