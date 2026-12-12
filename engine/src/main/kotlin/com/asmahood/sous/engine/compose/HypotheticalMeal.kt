package com.asmahood.sous.engine.compose

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.LocalDate

/** The snapshot with a hypothetical meal added, and the id that meal got there. */
internal data class HypotheticalMeal(val kitchen: KitchenSnapshot, val mealId: Long)

/**
 * [this] snapshot with one more PLANNED meal of [dishes] (each a recipe in its
 * role), cooked at [mealType] on [date] for [portions]. Run
 * [com.asmahood.sous.engine.plan.PlanSimulator] on the result and the meal
 * claims its stock in cooking order like any planned meal.
 *
 * The meal and its dishes get ids above any in the snapshot, the dishes' rising
 * in their order (snapshots order a meal's dishes by id). The slot may already
 * hold a meal: this one is cooked there as well.
 */
internal fun KitchenSnapshot.withHypotheticalMeal(
    dishes: List<Pair<Recipe, DishRole>>,
    date: LocalDate,
    mealType: MealType,
    portions: Int,
): HypotheticalMeal {
    val mealId = (meals.maxOfOrNull { it.id } ?: 0) + 1
    val firstDishId = (mealDishes.maxOfOrNull { it.id } ?: 0) + 1
    val kitchen = copy(
        meals = meals + Meal(id = mealId, status = MealStatus.PLANNED, portions = portions, createdAt = now),
        mealDishes = mealDishes + dishes.mapIndexed { index, (recipe, role) ->
            MealDish(id = firstDishId + index, mealId = mealId, recipeId = recipe.id, recipeName = recipe.name, role = role)
        },
        planSlots = planSlots +
            PlanSlot(date = date, mealType = mealType, kind = SlotKind.COOK, mealId = mealId, portions = portions),
    )
    return HypotheticalMeal(kitchen, mealId)
}
