package com.asmahood.sous.data.plan

import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/** A lunch or dinner on a date. */
data class SlotRef(val date: LocalDate, val mealType: MealType)

/**
 * A slot on the plan with its meal: the meal cooked (COOK) or whose leftovers are eaten
 * (LEFTOVERS); null for a SKIP. [dishes] are the meal's, mains first, then sides, then the rest,
 * each in the order they were added.
 */
data class PlanEntry(val slot: PlanSlot, val meal: Meal?, val dishes: List<MealDish>)

sealed interface AddMealResult {
    /** Saved: PLANNED meal [mealId] cooking [portions] portions. */
    data class Added(val mealId: Long, val portions: Int) : AddMealResult

    /** The slot already holds [occupant] (a COOK, LEFTOVERS or SKIP slot). Nothing was saved. */
    data class SlotTaken(val occupant: PlanSlot) : AddMealResult

    /** The main or a side recipe no longer exists. Nothing was saved. */
    data object RecipeNotFound : AddMealResult
}

sealed interface SkipResult {
    /** The slot is a Skip (it may already have been one). */
    data object Skipped : SkipResult

    /** The slot holds [occupant], a COOK or LEFTOVERS slot. Nothing changed. */
    data class SlotTaken(val occupant: PlanSlot) : SkipResult
}

sealed interface PlanChangeResult {
    data object Changed : PlanChangeResult

    /** The meal no longer exists. Nothing changed. */
    data object NotFound : PlanChangeResult

    /** The meal is cooked, so it is history, not plan. Nothing changed. */
    data object NotPlanned : PlanChangeResult
}

sealed interface RemoveMealResult {
    /**
     * The meal is gone with its dishes and slots. [emptiedSlots] were its LEFTOVERS slots, now
     * empty, by date then lunch before dinner.
     */
    data class Removed(val emptiedSlots: List<SlotRef>) : RemoveMealResult

    /** The meal no longer exists. Nothing changed. */
    data object NotFound : RemoveMealResult

    /**
     * The meal is cooked. Nothing changed; deleting it from the history is
     * [com.asmahood.sous.data.cook.CookRepository.deleteCook].
     */
    data object NotPlanned : RemoveMealResult
}

/**
 * The meal plan (#36): planned meals in lunch and dinner slots, and skipped slots. An empty slot
 * has no row.
 *
 * Plan changes aren't inventory actions: there are no events and no undo. A mistake is corrected
 * with the inverse call (remove the meal, set the portions back, clear the Skip). The kitchen
 * state, and with it reservations and What can I make, follows every change by itself.
 */
interface PlanRepository {

    /**
     * Slots from [from] to [to] inclusive with their meals and dishes, by date then lunch before
     * dinner; emits again on every plan change. Empty slots have no entry.
     */
    fun observeSlots(from: LocalDate, to: LocalDate): Flow<List<PlanEntry>>

    /**
     * Portions a meal with main recipe [mainRecipeId] cooks by default at a [mealType] slot: the
     * recipe's servings, or the slot's default portions (lunch or dinner portions in Settings) if
     * that is larger. Null if the recipe no longer exists.
     */
    suspend fun defaultPortions(mealType: MealType, mainRecipeId: Long): Int?

    /**
     * Plans a meal at [slot] (#36 AC1, AC2), in one transaction: a PLANNED meal cooking
     * [portions] portions ([defaultPortions] when null), its dishes (main, then each side once;
     * recipe names copied) and a COOK slot with no portions override, so the slot eats its
     * default portions and the rest are the meal's leftovers.
     *
     * A slot that isn't empty, a Skip included, is [AddMealResult.SlotTaken].
     *
     * @throws IllegalArgumentException for input the screen never sends: [portions] below 1, or
     *   a spice rub or marinade as the main or a side
     */
    suspend fun addMeal(
        slot: SlotRef,
        mainRecipeId: Long,
        sideRecipeIds: List<Long> = emptyList(),
        portions: Int? = null,
    ): AddMealResult

    /** Marks [slot] Skip (#36 AC5). */
    suspend fun skip(slot: SlotRef): SkipResult

    /** Empties [slot] if it is a Skip; false (and nothing changed) if it holds anything else or nothing. */
    suspend fun clearSkip(slot: SlotRef): Boolean

    /**
     * Sets how many portions planned meal [mealId] cooks (#36 AC2). Its slots stay as they are.
     *
     * @throws IllegalArgumentException if [portions] is below 1
     */
    suspend fun setPortions(mealId: Long, portions: Int): PlanChangeResult

    /**
     * Removes planned meal [mealId] (#36 AC6), in one transaction: the meal, its dishes, its COOK
     * slot and the LEFTOVERS slots that eat it, which [RemoveMealResult.Removed] reports.
     */
    suspend fun removeMeal(mealId: Long): RemoveMealResult
}
