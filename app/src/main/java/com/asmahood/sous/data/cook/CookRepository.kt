package com.asmahood.sous.data.cook

import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.MealSubstitutionEntity
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.engine.cook.DeductionPlan
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.SlotKind
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime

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
    /**
     * New levels for staples and made-ahead batches, keyed by level item id: from the plan's
     * staple batches and [DeductionPlan.madeAhead] batches.
     */
    val stapleLevels: Map<Long, Level> = emptyMap(),
    val leftovers: Leftovers = Leftovers.NONE,
    /**
     * For an unplanned cook, each side cooked with its own seasoning, glaze or dressing (#364), as
     * (side recipe id, seasoning recipe id) pairs: that seasoning's dish is saved for that side's.
     * A seasoning dish not paired here goes with the main. Ignored for a planned meal, whose dishes
     * already say.
     */
    val sideSeasonings: List<Pair<Long, Long>> = emptyList(),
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
     * [preparedItemIds] the made-ahead rubs and marinades. [undo] is what
     * [CookRepository.undoCook] needs to revert it.
     */
    data class Cooked(
        val mealId: Long,
        val actionId: String,
        val leftoverItemIds: List<Long>,
        val preparedItemIds: List<Long>,
        val undo: CookUndo,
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

/**
 * What undoing a cook needs that the database doesn't keep: the meal row as the cook wrote it (to
 * tell whether it changed since), the planned meal's portions and leftover portions from before
 * (null for an unplanned cook, whose meal is new) with its saved substitution choices, and whether
 * the cook wrote any inventory events. Lives only as long as the [MarkCookedResult.Cooked] that
 * holds it.
 */
class CookUndo internal constructor(
    internal val cookedMeal: MealEntity,
    internal val plannedBefore: PlannedMeal?,
    internal val hasEvents: Boolean,
    internal val substitutionsBefore: List<MealSubstitutionEntity> = emptyList(),
) {
    /** A planned meal's [portions] and [leftoverPortions] before it was cooked. */
    internal data class PlannedMeal(val portions: Int, val leftoverPortions: Int?)

    override fun equals(other: Any?): Boolean = other is CookUndo &&
        cookedMeal == other.cookedMeal && plannedBefore == other.plannedBefore && hasEvents == other.hasEvents &&
        substitutionsBefore == other.substitutionsBefore

    override fun hashCode(): Int = cookedMeal.hashCode()
}

sealed interface DeleteCookResult {

    /**
     * The cook is gone from the history. With a restore, [restored] of the items it changed were
     * put back and [leftAsIs] had changed since and were left as they are; both are 0 without a
     * restore or when the cook changed nothing in the inventory.
     */
    data class Deleted(val restored: Int = 0, val leftAsIs: Int = 0) : DeleteCookResult

    /** The meal is gone or isn't cooked. Nothing changed. */
    data object NotFound : DeleteCookResult

    /** A restore was asked for [CookRepository.RESTORE_WINDOW] or more after the cook. Nothing changed. */
    data object RestoreExpired : DeleteCookResult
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
     *   meal with one dish per cooked recipe (role from the recipe type, its name copied; a
     *   side's seasoning saved for that side's dish, per [MarkCooked.sideSeasonings]) and
     *   today's COOK slot for [MarkCooked.mealType]. A spice rub or marinade cooked on its own
     *   (every dish is one) is a made-ahead batch: a meal for the history but no slot. A snack
     *   or dessert (#368) is made on its own: its only dish (role SNACK or DESSERT), never a
     *   planned meal, and a meal for the history with no slot.
     * - Deductions: each [com.asmahood.sous.engine.cook.BatchDeduction] leaves its batch at the
     *   amount after (a COOK event with the delta and whether it was in the use-soon window),
     *   removed when used up. A batch to mark Opened becomes opened now with the estimate's
     *   use-by, moved to where the estimate says (an OPEN event after the COOK one).
     * - Staples and made-ahead batches: each changed level in [MarkCooked.stapleLevels] is set (a
     *   COOK event), so undo puts it back.
     * - Leftovers: a LEFTOVER item named after the meal's main and side dishes ("Chili & Rice"),
     *   with the meal's id: in the fridge for the lowest "leftovers keep" days of its recipes
     *   ([com.asmahood.sous.data.recipe.RecipeDefaults.LEFTOVERS_KEEP_DAYS] when none is set),
     *   and [Leftovers.toFreezer] portions as a second item in the freezer for
     *   [com.asmahood.sous.data.recipe.RecipeDefaults.LEFTOVERS_FREEZER_DAYS], frozen now
     *   (ADD events).
     * - A snack's or dessert's leftovers, the servings not eaten when made, are instead a PREPARED
     *   item counted in servings, with the recipe's id and name: in the fridge for the recipe's
     *   "leftovers keep" days ([com.asmahood.sous.data.recipe.RecipeDefaults.leftoversKeepDays]
     *   of its type when unset), and [Leftovers.toFreezer] servings as a second item in the
     *   freezer, as for leftovers (ADD events).
     * - Made-ahead: each rub becomes a PREPARED item at Full in the pantry and each marinade in
     *   the fridge, kept for [com.asmahood.sous.data.recipe.RecipeDefaults.RUB_KEEP_DAYS] or
     *   [com.asmahood.sous.data.recipe.RecipeDefaults.MARINADE_KEEP_DAYS] (ADD events).
     *
     * @throws IllegalArgumentException for input the screen never sends: leftovers when no dish
     *   is a main, side, snack or dessert, a snack or dessert with other dishes or as a planned
     *   meal, or a level for an item that isn't one of the plan's staples or
     *   made-ahead batches
     */
    suspend fun markCooked(request: MarkCooked): MarkCookedResult

    /**
     * Undoes [cooked], a cook just marked, completely and in one transaction: the inventory as
     * [com.asmahood.sous.data.inventory.InventoryRepository.undo] reverts it (deducted batches,
     * opened marks and staple levels back; leftovers and made-ahead items gone; the action's
     * events deleted), then the meal. Use this, not the inventory undo, for a cook's action id:
     * that one leaves the meal cooked.
     *
     * - Unplanned cook (and a made-ahead rub or marinade): its meal is deleted, with its dishes,
     *   its COOK slot and its substitutions.
     * - Planned meal: back to PLANNED with no cooked-at and the portions and leftover portions it
     *   had before, and the substitution choices saved before the cook; its dishes, slot and
     *   rating-dismissed flag were never changed. Its reservations come back with its planned
     *   status.
     *
     * [UndoResult.NotFound] when the meal is gone or no longer this cook (already undone).
     * [UndoResult.Superseded] when a later action touched an item the cook touched, or the meal
     * has since been edited or any dish rated. Both change nothing.
     */
    suspend fun undoCook(cooked: MarkCookedResult.Cooked): UndoResult

    /**
     * Deletes cooked meal [mealId] from the history (#46 AC4), in one transaction: the meal with
     * its dishes, their ratings, its substitutions and its plan slot. Events and leftovers that stay lose their link
     * to the meal.
     *
     * Without [restoreInventory] the inventory stays as it is, events included. With it, allowed
     * only within [RESTORE_WINDOW] of the cook, each item the cook changed is put back as far as
     * later actions allow:
     * - Untouched since: back exactly as it was (amount, opened mark, location, use-by, level; a
     *   used-up batch comes back under its id; a leftover or made-ahead item it added is removed),
     *   and the cook's events about it are deleted.
     * - A batch it deducted from that was changed since but is still in stock: the amount it
     *   deducted is added back to what it holds now, nothing else, with an ADJUST event. The
     *   cook's events about it stay.
     * - Anything else changed since (a staple level set again, a batch used up or thrown out, a
     *   leftover eaten or moved, a used-up batch whose ingredient is deleted): left as it is.
     *
     * A planned meal that was cooked is deleted too; it doesn't go back to planned.
     */
    suspend fun deleteCook(mealId: Long, restoreInventory: Boolean): DeleteCookResult

    companion object {
        /** How long after a cook deleting it can still restore its inventory. */
        val RESTORE_WINDOW: Duration = Duration.ofHours(24)
    }
}

/** Hours before dinner time from which an unplanned cook counts as dinner. */
private const val DINNER_WINDOW_HOURS = 3L

/**
 * The slot an unplanned cook fills when [MarkCooked.mealType] is null: lunch before [dinnerTime]
 * minus 3 hours, else dinner.
 */
fun defaultCookMealType(now: LocalTime, dinnerTime: LocalTime): MealType {
    val cutoff = dinnerTime.minusHours(DINNER_WINDOW_HOURS)
    return if (cutoff < dinnerTime && now < cutoff) MealType.LUNCH else MealType.DINNER
}
