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
    /**
     * For a [DishRole.SEASONING] dish, the id of the dish of the same meal it goes with (#364);
     * null means the meal's main, or its first side when it has no main (every dish saved before
     * per-dish seasonings). Null for other roles. Resolve it with
     * [com.asmahood.sous.engine.snapshot.KitchenSnapshot.baseOf].
     */
    val forDishId: Long? = null,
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

/**
 * The dish of [dishes] (one meal's) that seasoning dish [seasoning] goes with (#364): the dish its
 * [MealDish.forDishId] names, when that is a main or side of [dishes]; else the main, else the
 * first side, by dish id (how a seasoning saved before per-dish seasonings is read). Null when
 * [dishes] has no main or side.
 */
fun baseOf(seasoning: MealDish, dishes: List<MealDish>): MealDish? {
    val bases = dishes.filter { it.role == DishRole.MAIN || it.role == DishRole.SIDE }
    return seasoning.forDishId?.let { id -> bases.firstOrNull { it.id == id } }
        ?: bases.filter { it.role == DishRole.MAIN }.minByOrNull { it.id }
        ?: bases.filter { it.role == DishRole.SIDE }.minByOrNull { it.id }
}

/** The first seasoning dish of [dishes] (one meal's), by dish id, that goes with dish [base] ([baseOf]); null if none. */
fun seasoningFor(base: MealDish, dishes: List<MealDish>): MealDish? =
    dishes.filter { it.role == DishRole.SEASONING }.sortedBy { it.id }.firstOrNull { baseOf(it, dishes)?.id == base.id }

/** The seasoning dish of [dishes] (one meal's) that goes with its main ([seasoningFor]); null without a main or one. */
fun mainSeasoningOf(dishes: List<MealDish>): MealDish? =
    dishes.filter { it.role == DishRole.MAIN }.minByOrNull { it.id }?.let { seasoningFor(it, dishes) }
