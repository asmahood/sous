package com.asmahood.sous.engine.model

import java.time.Instant
import java.time.LocalDate

/**
 * A meal, planned or cooked. Cooked meals are the cook history; ratings live
 * on its [MealDish]es.
 */
data class Meal(
    val id: Long = 0,
    val status: MealStatus,
    val portions: Int,
    /** Portions left over after eating; set once cooked. */
    val leftoverPortions: Int? = null,
    val cookedAt: Instant? = null,
    /** True once the user has dismissed the prompt to rate this meal. */
    val ratingDismissed: Boolean = false,
    val createdAt: Instant,
) {
    init {
        require(portions > 0) { "portions must be positive, was $portions" }
    }
}

/**
 * A dish in a meal. [recipeName] is a snapshot so history survives the
 * recipe's deletion, after which [recipeId] is null.
 */
data class MealDish(
    val id: Long = 0,
    val mealId: Long,
    val recipeId: Long?,
    val recipeName: String,
    val role: DishRole,
    val rating: Rating? = null,
    val ratedAt: Instant? = null,
)

/** One lunch or dinner on the plan. An empty slot has no PlanSlot. */
data class PlanSlot(
    val date: LocalDate,
    val mealType: MealType,
    val kind: SlotKind,
    /** The meal cooked, or whose leftovers are eaten; null for [SlotKind.SKIP]. */
    val mealId: Long? = null,
    val portions: Int? = null,
    /** When the slot's food was eaten. */
    val consumedAt: Instant? = null,
)

/** A substitution applied to one recipe ingredient for one meal (1.1). */
data class MealSubstitution(
    val mealId: Long,
    val recipeIngredientId: Long,
    /** Null if the substitution has since been deleted. */
    val substitutionId: Long?,
)

/**
 * The portions an empty slot eats, overriding the default for its meal type (#39). A filled
 * slot's portions are its [PlanSlot.portions].
 */
data class SlotPortions(
    val date: LocalDate,
    val mealType: MealType,
    val portions: Int,
)
