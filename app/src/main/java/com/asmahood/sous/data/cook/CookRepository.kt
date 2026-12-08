package com.asmahood.sous.data.cook

import com.asmahood.sous.engine.cook.DeductionPlan
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.SlotKind
import java.time.LocalDate

/** Leftover portions of a cook: [portions] in all, [toFreezer] of them straight to the freezer. */
data class Leftovers(val portions: Int = 0, val toFreezer: Int = 0) {
    init {
        require(portions >= 0) { "leftover portions must not be negative, was $portions" }
        require(toFreezer in 0..portions) { "toFreezer must be between 0 and $portions, was $toFreezer" }
    }

    companion object {
        val NONE = Leftovers()
    }
}

/** What the user confirmed on the cook review screen. */
data class MarkCooked(
    /**
     * The confirmed plan from [com.asmahood.sous.engine.cook.CookDeductionPlanner], with the
     * user's edits and used optional lines applied. [DeductionPlan.mealId] is the planned meal
     * being cooked, or null for an unplanned cook.
     */
    val plan: DeductionPlan,
    /** Portions cooked: the meal's portions. */
    val portions: Int,
    /**
     * The slot an unplanned cook fills today; null picks lunch before
     * [com.asmahood.sous.data.settings.Settings.dinnerTime] minus 3 hours, else dinner. Ignored
     * for a planned meal and for a made-ahead rub or marinade, which take no slot.
     */
    val mealType: MealType? = null,
    /** New levels the user set for staples, keyed by level item id (from the plan's staple batches). */
    val stapleLevels: Map<Long, Level> = emptyMap(),
    val leftovers: Leftovers = Leftovers.NONE,
) {
    init {
        require(portions > 0) { "portions must be positive, was $portions" }
        require(plan.dishes.isNotEmpty()) { "nothing was cooked" }
    }
}

sealed interface MarkCookedResult {

    /**
     * Saved. [mealId] is the cooked meal (new for an unplanned cook). Every inventory change has
     * an event under [actionId] with the cooked meal's id; there are none when nothing in the
     * inventory changed. [leftoverItemIds] are the leftovers added (fridge, then freezer) and
     * [preparedItemIds] the made-ahead rubs and marinades.
     */
    data class Cooked(
        val mealId: Long,
        val actionId: String,
        val leftoverItemIds: List<Long>,
        val preparedItemIds: List<Long>,
    ) : MarkCookedResult

    /**
     * A batch or staple in the plan changed or is gone since it was planned, or a dish's recipe
     * was deleted: plan again. Nothing was saved.
     */
    data object Stale : MarkCookedResult

    /** The planned meal no longer exists. Nothing was saved. */
    data object MealNotFound : MarkCookedResult

    /** The planned meal is already cooked. Nothing was saved. */
    data object AlreadyCooked : MarkCookedResult

    /**
     * An unplanned cook's slot, [mealType] on [date], already holds a [kind] slot (of meal
     * [mealId], if any). Nothing was saved; the screen can offer the other meal type.
     */
    data class SlotTaken(val date: LocalDate, val mealType: MealType, val kind: SlotKind, val mealId: Long?) : MarkCookedResult
}

/** Marking meals cooked: the cook history and what cooking does to the inventory. */
interface CookRepository {

    /**
     * Marks [request]'s meal cooked, in one transaction with every inventory change under one
     * action id, each event holding the item as it was (none for items it adds) so that
     * [com.asmahood.sous.data.inventory.InventoryRepository.undo] reverts the inventory part.
     *
     * - Meal: a planned meal ([DeductionPlan.mealId]) becomes COOKED with cooked-at now, the
     *   portions and leftover portions; its dishes and slot stay as they are, and its
     *   reservations are released with its planned status. An unplanned cook creates a COOKED
     *   meal with one dish per cooked recipe (role from the recipe type, its name copied) and
     *   today's COOK slot for [MarkCooked.mealType]. A spice rub or marinade cooked on its own
     *   (every dish is one) is a made-ahead batch: a meal for the history but no slot.
     * - Deductions: each [com.asmahood.sous.engine.cook.BatchDeduction] leaves its batch at the
     *   amount after (a COOK event with the delta and whether it was in the use-soon window),
     *   removed when used up. A batch to mark Opened becomes opened now with the estimate's
     *   use-by, moved to where the estimate says (an OPEN event after the COOK one).
     * - Staples: each changed level in [MarkCooked.stapleLevels] is set (a COOK event).
     * - Leftovers: a LEFTOVER item named after the meal's main and side dishes ("Chili & Rice"),
     *   with the meal's id: in the fridge for the lowest "leftovers keep" days of its recipes
     *   ([com.asmahood.sous.data.recipe.RecipeDefaults.LEFTOVERS_KEEP_DAYS] when none is set),
     *   and [Leftovers.toFreezer] portions as a second item in the freezer for
     *   [com.asmahood.sous.data.recipe.RecipeDefaults.LEFTOVERS_FREEZER_DAYS], frozen now
     *   (ADD events).
     * - Made-ahead: each rub becomes a PREPARED item at Full in the pantry and each marinade in
     *   the fridge, kept for [com.asmahood.sous.data.recipe.RecipeDefaults.RUB_KEEP_DAYS] or
     *   [com.asmahood.sous.data.recipe.RecipeDefaults.MARINADE_KEEP_DAYS] (ADD events).
     *
     * @throws IllegalArgumentException for input the screen never sends: leftovers when no dish
     *   is a main or side, or a staple level for an item that isn't one of the plan's staples
     */
    suspend fun markCooked(request: MarkCooked): MarkCookedResult
}
