package com.asmahood.sous.engine.snapshot

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeIngredient
import java.time.LocalDate

/*
 * Read-only views a [KitchenSnapshot] derives from its raw rows, so the
 * simulator, matcher and scorer don't each re-join them.
 */

/** How much of its ingredient a recipe line needs, at the recipe's own servings. */
sealed interface LineAmount {

    /** No amount: "to taste". Never counted as missing or short. */
    data object ToTaste : LineAmount

    /** [amount] in the ingredient's [baseUnit]. */
    data class Base(val amount: Double, val baseUnit: BaseUnit) : LineAmount

    /**
     * The amount is written in [unit] (normalised; null for a plain count),
     * which has no known factor to the ingredient's base unit.
     */
    data class Unconverted(val unit: String?) : LineAmount
}

/** A recipe line joined with its catalog ingredient and its amount in base units. */
data class RecipeLine(
    val line: RecipeIngredient,
    val ingredient: Ingredient,
    val amount: LineAmount,
) {
    val optional: Boolean get() = line.optional
}

/** A planned meal with its COOK slot and its dishes. */
data class PlannedMeal(
    val meal: Meal,
    val slot: PlanSlot,
    val dishes: List<MealDish>,
)

/**
 * One dish of a cooked meal, for history. [cuisineIds] and [mainProtein] come
 * from the recipe while it still exists; they are empty and null once it's deleted.
 */
data class CookedDish(
    val mealId: Long,
    val recipeId: Long?,
    val recipeName: String,
    val date: LocalDate,
    val role: DishRole,
    val rating: Rating?,
    val cuisineIds: Set<Long>,
    val mainProtein: Protein?,
)

/** A recipe's cook history. */
data class RecipeHistory(
    val timesCooked: Int,
    val lastCookedOn: LocalDate?,
    /** Rating of the most recent rated cook; null if never rated. */
    val latestRating: Rating?,
) {
    val neverCooked: Boolean get() = timesCooked == 0

    companion object {
        val NEVER_COOKED = RecipeHistory(timesCooked = 0, lastCookedOn = null, latestRating = null)
    }
}
