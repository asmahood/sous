package com.asmahood.sous.engine.grocery

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealType
import java.time.Instant
import java.time.LocalDate

/*
 * Inputs and result of [GroceryAutoItemBuilder.build]. Amounts are in the
 * ingredient's base unit.
 */

/**
 * Planned meal [mealId]'s missing [ingredientId] is covered by the in-stock
 * substitutes [substituteIds] (#25 AC4, #30), using substitution
 * [substitutionId]. [shortfall] is what the meal was missing of the
 * ingredient before the substitute, null when not known. Reported by
 * [com.asmahood.sous.engine.plan.PlanSimulator].
 */
data class SubstituteCover(
    val mealId: Long,
    val ingredientId: Long,
    val substituteIds: List<Long>,
    val substitutionId: Long? = null,
    val shortfall: Double? = null,
)

/** "Buy the original instead": buy [ingredientId] for planned meal [mealId] even though a substitute covers it. */
data class BuyOriginal(
    val mealId: Long,
    val ingredientId: Long,
)

/** The grocery list's calculated items, before the user's overlays. */
data class GroceryAutoItems(
    /** By ingredient name (ignoring case), then id. */
    val items: List<GroceryAutoItem>,
    /** Needs covered by a substitute, in cooking order. */
    val substitutions: List<GrocerySubstitution>,
) {
    companion object {
        val EMPTY = GroceryAutoItems(items = emptyList(), substitutions = emptyList())
    }
}

/** One ingredient to buy, and why (#25 AC1-AC3). */
data class GroceryAutoItem(
    val ingredient: Ingredient,
    /**
     * How much to buy: what the planned meals are short plus the top-up to the
     * keep-stocked minimum. Null when nothing measurable is needed (a staple,
     * or only "to taste" and unconverted lines).
     */
    val amount: Double?,
    val baseUnit: BaseUnit,
    /** [amount] for reading ("1.5 kg", "2 eggs"); null when [amount] is. */
    val displayAmount: String?,
    /** The part of [amount] the planned meals are short. */
    val shortfall: Double,
    /** The planned meals it's for, in cooking order (AC2). */
    val sources: List<GroceryMealSource>,
    /** [Level.LOW] or [Level.OUT] for a level-tracked staple; null otherwise. */
    val stapleLevel: Level?,
    /** Set when a keep-stocked ingredient is below its minimum ("2 left, keep 6"). */
    val keepStocked: KeepStockedShortfall?,
)

/**
 * Planned meal [mealId], cooked on [date] for [mealType] and named after its
 * main dish, needs the item: [amount] short, or null when the amount isn't
 * known ("to taste", unconverted, a staple). [mealCreatedAt] is when the meal
 * was planned, so a dismissed item can tell a new meal needs it.
 */
data class GroceryMealSource(
    val mealId: Long,
    val date: LocalDate,
    val mealType: MealType,
    val name: String,
    val amount: Double?,
    val mealCreatedAt: Instant,
)

/** A keep-stocked ingredient with [have] unreserved, below its [min]. */
data class KeepStockedShortfall(
    val have: Double,
    val min: Double,
)

/**
 * Planned meal [mealId]'s need for [ingredient] ([shortfall], null when the
 * amount isn't known) is covered by [substitutes] (AC4). When
 * [boughtOriginal], the user chose to buy the original instead and the need
 * is on the list.
 */
data class GrocerySubstitution(
    val mealId: Long,
    val date: LocalDate,
    val mealType: MealType,
    val name: String,
    val ingredient: Ingredient,
    val substitutes: List<Ingredient>,
    val shortfall: Double?,
    val boughtOriginal: Boolean,
)
