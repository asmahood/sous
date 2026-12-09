package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.LocalDate

/** One dish of a [ProposedMeal]: recipe [recipeId] in [role]. */
data class ProposedDish(val recipeId: Long, val role: DishRole)

/**
 * A meal that isn't on the plan yet, to simulate as if it were: cooked at
 * [mealType] on [date] for [portions], with [leftovers] eaten in later slots.
 */
data class ProposedMeal(
    val date: LocalDate,
    val mealType: MealType,
    val portions: Int,
    val dishes: List<ProposedDish>,
    val leftovers: List<LeftoverSlot> = emptyList(),
) {
    init {
        require(portions > 0) { "portions must be positive, was $portions" }
    }
}

/** The snapshot with [proposed] added, and the id its meal got there. */
data class WithProposedMeal(val kitchen: KitchenSnapshot, val mealId: Long)

/**
 * [this] snapshot with [proposed] added as a PLANNED meal: its dishes, its COOK
 * slot and a LEFTOVERS slot per leftover slot. Run [PlanSimulator] on the
 * result and the meal reserves stock like any planned meal.
 *
 * The new rows get negative ids below any existing one, so they never clash
 * with stored rows; the dishes' ids rise in their order. Its slots must be
 * empty, and its recipes in the snapshot.
 */
fun KitchenSnapshot.withProposedMeal(proposed: ProposedMeal): WithProposedMeal {
    val taken = planSlots.mapTo(HashSet()) { it.date to it.mealType }
    val slots = listOf(proposed.date to proposed.mealType) + proposed.leftovers.map { it.date to it.mealType }
    require(slots.none { it in taken }) { "slot already on the plan: ${slots.filter { it in taken }}" }
    require(slots.toSet().size == slots.size) { "a slot is used twice: $slots" }
    val mealId = minOf(0L, meals.minOfOrNull { it.id } ?: 0L) - 1
    // Dishes keep their order: snapshots order a meal's dishes by id.
    val firstDishId = minOf(0L, mealDishes.minOfOrNull { it.id } ?: 0L) - proposed.dishes.size
    val meal = Meal(id = mealId, status = MealStatus.PLANNED, portions = proposed.portions, createdAt = now)
    val dishes = proposed.dishes.mapIndexed { index, dish ->
        val recipe = requireNotNull(recipe(dish.recipeId)) { "no recipe ${dish.recipeId}" }
        MealDish(id = firstDishId + index, mealId = mealId, recipeId = recipe.id, recipeName = recipe.name, role = dish.role)
    }
    val cook = PlanSlot(date = proposed.date, mealType = proposed.mealType, kind = SlotKind.COOK, mealId = mealId)
    val leftovers = proposed.leftovers.map {
        PlanSlot(date = it.date, mealType = it.mealType, kind = SlotKind.LEFTOVERS, mealId = mealId, portions = it.portions)
    }
    val kitchen = copy(meals = meals + meal, mealDishes = mealDishes + dishes, planSlots = planSlots + cook + leftovers)
    return WithProposedMeal(kitchen, mealId)
}
