package com.asmahood.sous.data.plan

import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.pairing.MarinadeTiming
import com.asmahood.sous.engine.plan.LeftoverFill
import com.asmahood.sous.engine.substitution.SubstituteChoice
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
    /**
     * Saved: PLANNED meal [mealId] cooking [portions] portions, with the main's rub or marinade
     * [seasoningId] pre-selected (null if none was), and each side's seasoning, glaze or dressing
     * in [sideSeasoningIds] (side recipe id to seasoning recipe id; sides without one left out).
     * [tooLate] is the main's marinade's timing when it's already too late to marinate for its
     * minimum time (#15 AC5); null otherwise. [sideDishIds] are the meal's side dishes (side recipe
     * id to meal dish id), which [PlanRepository.setSeasoning] takes as `forDishId`.
     */
    data class Added(
        val mealId: Long,
        val portions: Int,
        val seasoningId: Long? = null,
        val tooLate: MarinadeTiming? = null,
        val sideSeasoningIds: Map<Long, Long> = emptyMap(),
        val sideDishIds: Map<Long, Long> = emptyMap(),
    ) : AddMealResult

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
    /**
     * Saved. [clearedSlots] were LEFTOVERS slots of the meal its leftovers no longer cover (fewer
     * portions), now empty, in slot order.
     */
    data class Changed(val clearedSlots: List<SlotRef> = emptyList()) : PlanChangeResult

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

sealed interface MoveMealResult {
    /**
     * The meal now cooks at the new slot. [clearedSlots] were its LEFTOVERS slots that no longer
     * come after the cook or that its leftovers no longer cover (date, max leftover days, use-by
     * or portions), now empty, in slot order.
     */
    data class Moved(val clearedSlots: List<SlotRef>) : MoveMealResult

    /** The new slot holds [occupant] (a COOK, LEFTOVERS or SKIP slot). Nothing changed. */
    data class SlotTaken(val occupant: PlanSlot) : MoveMealResult

    /** The meal no longer exists. Nothing changed. */
    data object NotFound : MoveMealResult

    /** The meal is cooked, so it is history, not plan. Nothing changed. */
    data object NotPlanned : MoveMealResult
}

sealed interface SwapDishResult {
    /**
     * Saved. [clearedSlots] were LEFTOVERS slots of the meal its leftovers no longer cover (the new
     * recipe keeps leftovers fewer days), now empty, in slot order.
     */
    data class Swapped(val clearedSlots: List<SlotRef> = emptyList()) : SwapDishResult

    /** The meal or the dish no longer exists. Nothing changed. */
    data object NotFound : SwapDishResult

    /** The meal is cooked, so it is history, not plan. Nothing changed. */
    data object NotPlanned : SwapDishResult

    /** The new recipe no longer exists. Nothing changed. */
    data object RecipeNotFound : SwapDishResult
}

sealed interface SetSubstitutionResult {
    data object Set : SetSubstitutionResult

    /** The meal no longer exists. Nothing changed. */
    data object MealNotFound : SetSubstitutionResult

    /** The meal is cooked: its substitutions are history. Nothing changed. */
    data object NotPlanned : SetSubstitutionResult

    /** The recipe line is gone or isn't a line of one of the meal's dishes. Nothing changed. */
    data object LineNotInMeal : SetSubstitutionResult

    /**
     * The substitution is gone, hidden, or doesn't replace the line's ingredient (it names
     * another ingredient, and isn't a two-way one whose only part is this one). Nothing changed.
     */
    data object NotApplicable : SetSubstitutionResult
}

sealed interface SetSeasoningResult {
    /**
     * Saved. [clearedSlots] were LEFTOVERS slots of the meal its leftovers no longer cover (the
     * rub or marinade keeps leftovers fewer days), now empty, in slot order. [tooLate] is the
     * chosen marinade's timing when it's already past its start (#15 AC5): the UI warns, and
     * the user can keep it, pick another marinade or move the meal. Null for a rub, a marinade
     * without a minimum time, one still on time, or None.
     */
    data class Set(val clearedSlots: List<SlotRef> = emptyList(), val tooLate: MarinadeTiming? = null) : SetSeasoningResult

    /** The meal no longer exists. Nothing changed. */
    data object MealNotFound : SetSeasoningResult

    /** The meal is cooked: its seasoning is history. Nothing changed. */
    data object NotPlanned : SetSeasoningResult

    /** The seasoning recipe no longer exists. Nothing changed. */
    data object RecipeNotFound : SetSeasoningResult

    /**
     * The dish isn't a main or side of the meal, its recipe has no seasoning (it may have been
     * edited since), or the recipe isn't the type its seasoning pairs with
     * ([com.asmahood.sous.engine.model.SeasoningRules.pairedType]). Nothing changed.
     */
    data object NotApplicable : SetSeasoningResult
}

/**
 * The outcome of [PlanRepository.setSlotPortions]. [uncoveredSlots] in [Set] are the uneaten
 * LEFTOVERS slots of the slot's meal that its leftovers no longer cover, in slot order: the same
 * slots [PlanRepository.uncoveredLeftoverSlots] reports from today. They are reported, not emptied.
 */
sealed interface SetSlotPortionsResult {
    /**
     * Saved. [cook] is set for a COOK slot, [leftovers] for a LEFTOVERS slot; both are null for an
     * empty or Skip slot.
     */
    data class Set(
        val cook: CookPortions? = null,
        val leftovers: LeftoverPortions? = null,
        val uncoveredSlots: List<SlotRef> = emptyList(),
    ) : SetSlotPortionsResult

    /** The slot is before today. Nothing changed. */
    data object InPast : SetSlotPortionsResult

    /** The slot is history: a cooked meal's COOK slot or an eaten LEFTOVERS slot. Nothing changed. */
    data object NotEditable : SetSlotPortionsResult
}

/**
 * Planned meal [mealId] cooks [cooks] portions; [eaten] are eaten at its COOK slot and its
 * LEFTOVERS slots together (#39 AC2).
 */
data class CookPortions(val mealId: Long, val cooks: Int, val eaten: Int) {
    /** The session makes fewer portions than are eaten: offer to scale it to [eaten]. */
    val fewerThanEaten: Boolean get() = cooks < eaten
}

/** Meal [mealId]'s leftovers have [unassigned] whole portions no LEFTOVERS slot eats (#39 AC3). */
data class LeftoverPortions(val mealId: Long, val unassigned: Int)

/** One slot to fill with a meal's leftovers: [portions] of them, the slot's default portions when null. */
data class LeftoverAssignment(val slot: SlotRef, val portions: Int? = null)

/**
 * The outcome of [PlanRepository.assignLeftovers]. All or nothing: on a refusal no slot was saved,
 * and [slot] is the first one refused.
 */
sealed interface AssignLeftoversResult {
    /** Saved: these LEFTOVERS slots, in slot order, each with the meal id and its portions. */
    data class Assigned(val slots: List<PlanSlot>) : AssignLeftoversResult

    /** The meal no longer exists. */
    data object MealNotFound : AssignLeftoversResult

    /** [slot] holds [occupant]. */
    data class SlotTaken(val slot: SlotRef, val occupant: PlanSlot) : AssignLeftoversResult

    /** [slot] is in the past, or not after the slot the meal is (or was) cooked in. */
    data class NotAfterCook(val slot: SlotRef) : AssignLeftoversResult

    /**
     * None of the meal's leftovers are still good on [slot]'s date (use-by, or for unfrozen
     * leftovers max leftover days after cooking). [lastDate] is the latest date any of them are good.
     */
    data class PastUseBy(val slot: SlotRef, val lastDate: LocalDate) : AssignLeftoversResult

    /**
     * The meal's unassigned leftovers good on [slot]'s date are fewer than the slot's portions:
     * [available] whole portions (after the slots refused before it in the same call are counted).
     */
    data class NotEnoughPortions(val slot: SlotRef, val available: Int) : AssignLeftoversResult
}

/** A meal whose leftovers can fill an empty slot (#36 AC4). */
data class LeftoverOption(
    val mealId: Long,
    /** The meal's main and sides, "Garlic chicken & Garlic bread", as its leftover items are named. */
    val name: String,
    /** PLANNED (leftovers still to cook) or COOKED (leftovers in stock). */
    val status: MealStatus,
    /** Unassigned whole portions good on the slot's date. */
    val portions: Int,
    /** The soonest date the portions it would eat stop being good; null if they never expire. */
    val lastDate: LocalDate?,
    /** True if some of those portions are frozen leftovers. */
    val frozen: Boolean,
)

/**
 * The meal plan (#36): planned meals in lunch and dinner slots, and skipped slots. An empty slot
 * has no row.
 *
 * A slot's portions (#39) are its row's when it is filled and its portions override when it is
 * empty. Filling an empty slot (a meal, leftovers or a Skip) moves its override onto the new row;
 * emptying a slot keeps the row's portions as the override (a LEFTOVERS slot's only when they
 * differ from the default), unless the meal moves and takes them with it.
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
     * [portions] portions ([defaultPortions] when null, or the slot's portions override if that
     * is larger), its dishes (main, then each side once; recipe names copied) and a COOK slot
     * that takes the empty slot's portions override, if any, so the slot eats those (else its
     * default portions) and the rest are the meal's leftovers.
     *
     * A seasoned main or side gets its rub, marinade, seasoning, glaze or dressing pre-selected
     * (#38 AC1, #364) as a SEASONING dish going with it:
     * [com.asmahood.sous.engine.pairing.SeasoningPicker.defaultPick] at the meal's portions
     * against the current kitchen state: the one last used with it, else the one it comes with
     * (#387). None is added when it has neither; [setSeasoning] changes it.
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
     * Sets how many portions planned meal [mealId] cooks (#36 AC2). Its COOK slot stays; if it now
     * cooks fewer portions, the LEFTOVERS slots its leftovers no longer cover are emptied and
     * reported (slots are covered in slot order; one that no longer fits is emptied, later ones
     * that still fit stay) in [PlanChangeResult.Changed]. More portions assign nothing.
     *
     * @throws IllegalArgumentException if [portions] is below 1
     */
    suspend fun setPortions(mealId: Long, portions: Int): PlanChangeResult

    /**
     * Removes planned meal [mealId] (#36 AC6), in one transaction: the meal, its dishes, its COOK
     * slot and the LEFTOVERS slots that eat it, which [RemoveMealResult.Removed] reports.
     */
    suspend fun removeMeal(mealId: Long): RemoveMealResult

    /**
     * Replaces planned meal [mealId] with a Skip (#35 AC7), in one transaction: the meal goes as
     * with [removeMeal], with its dishes, its COOK slot and its LEFTOVERS slots (reported in
     * [RemoveMealResult.Removed]), and its cook slot becomes a SKIP slot. A meal with no cook slot
     * is just removed.
     */
    suspend fun skipMeal(mealId: Long): RemoveMealResult

    /**
     * Cooks recipe [recipeId] instead of dish [dishId] of planned meal [mealId] (#35 AC7), in one
     * transaction. The dish keeps its role; the recipe's name is copied and any rating cleared. The
     * meal's portions stay. LEFTOVERS slots its leftovers no longer cover (the new recipe may keep
     * leftovers fewer days) are emptied and reported in [SwapDishResult.Swapped]. Swapping a dish
     * for its own recipe changes nothing.
     *
     * Swapping a main or side drops that dish's seasoning and pre-selects one for the new recipe
     * as [addMeal] does (none if it has no seasoning). Other dishes keep theirs.
     *
     * @throws IllegalArgumentException for input the screen never sends: a recipe already another
     *   dish of the meal, a seasoning dish, or a recipe of the wrong type for the role (a main for a
     *   main, a side for a side)
     */
    suspend fun swapDish(mealId: Long, dishId: Long, recipeId: Long): SwapDishResult

    /**
     * Moves planned meal [mealId]'s COOK slot, with its portions override, to the empty slot [to]
     * (#36 AC6), in one transaction. Its LEFTOVERS slots that are no longer after the cook, or that
     * its leftovers no longer cover from the new slot, are emptied and reported. Moving to its own
     * slot changes nothing.
     */
    suspend fun moveMeal(mealId: Long, to: SlotRef): MoveMealResult

    /**
     * Saves which substitute planned meal [mealId] uses for recipe line [recipeIngredientId]
     * (#30 AC3), as the Matcher and cook review read it for that meal:
     * [SubstituteChoice.Pick] that substitution (if it's in stock, else as Auto),
     * [SubstituteChoice.Original] no substitute (the original is bought), and
     * [SubstituteChoice.Auto] drops the saved choice: the in-stock substitute with the earliest
     * use-by. A pick whose substitution is later hidden or deleted goes back to Auto.
     */
    suspend fun setSubstitution(mealId: Long, recipeIngredientId: Long, choice: SubstituteChoice): SetSubstitutionResult

    /**
     * Sets the seasoning of planned meal [mealId]'s dish [forDishId] (a main or side; null for the
     * main) to recipe [recipeId] (#38 AC2, #364), in one transaction: that dish's SEASONING dishes
     * are replaced by one for the recipe going with it (name copied, no rating), or removed when
     * [recipeId] is null ("None this time"). Other dishes' seasonings stay. Choosing the dish's
     * only seasoning again changes nothing. LEFTOVERS slots its leftovers no longer cover are
     * emptied and reported, as [swapDish].
     */
    suspend fun setSeasoning(mealId: Long, recipeId: Long?, forDishId: Long? = null): SetSeasoningResult

    /**
     * Sets the portions eaten at [slot] (#39 AC1), today or later, in one transaction; null goes
     * back to the default (lunch or dinner portions in Settings). An empty slot keeps them as its
     * override and a Skip on its row, for when it is filled or cleared.
     *
     * A COOK slot of a planned meal reports [CookPortions]: whether the meal now cooks fewer
     * portions than are eaten (#39 AC2), which [setPortions] can fix. A LEFTOVERS slot reports its
     * meal's [LeftoverPortions] (#39 AC3). Both report the meal's leftover slots that are no longer
     * covered; nothing is emptied.
     *
     * @throws IllegalArgumentException if [portions] is below 1
     */
    suspend fun setSlotPortions(slot: SlotRef, portions: Int?): SetSlotPortionsResult

    /**
     * The suggested fill for meal [mealId]'s unassigned leftovers (#36 AC3): the next empty slots
     * after the cook, within use-by and max leftover days, by
     * [com.asmahood.sous.engine.plan.LeftoverAllocator.suggestFill]. A cooked meal's frozen
     * leftovers aren't suggested (assign them to a slot with [assignLeftovers]). Empty when nothing
     * is unassigned; null if the meal doesn't exist.
     */
    suspend fun suggestLeftoverFill(mealId: Long): LeftoverFill?

    /**
     * Assigns meal [mealId]'s leftovers (planned or cooked, frozen leftovers included) to [slots]
     * (#36 AC3, AC4), in one transaction, all or nothing: each becomes a LEFTOVERS slot with the
     * meal and its portions. Accepting a suggestion passes [suggestLeftoverFill]'s slots.
     *
     * A planned meal's leftovers are its portions less those eaten at its COOK slot, good until the
     * lowest "leftovers keep" days of its recipes or max leftover days after cooking, whichever is
     * sooner. A cooked meal's are its leftover items in stock, each good until its use-by and,
     * unless frozen, max leftover days after cooking. Each slot must be empty, today or later and
     * after the cook, and the meal's leftovers must cover it alongside its other LEFTOVERS slots.
     *
     * @throws IllegalArgumentException for input the screen never sends: no slots, a slot twice,
     *   or portions below 1
     */
    suspend fun assignLeftovers(mealId: Long, slots: List<LeftoverAssignment>): AssignLeftoversResult

    /** Empties [slot] if it is an uneaten LEFTOVERS slot; false (and nothing changed) otherwise. */
    suspend fun unassignLeftovers(slot: SlotRef): Boolean

    /**
     * Meals, planned or cooked, whose unassigned leftovers can fill [slot] (#36 AC4), soonest
     * [LeftoverOption.lastDate] first (never-expiring last), then by meal id. Empty if [slot] isn't
     * empty or is in the past.
     */
    suspend fun leftoverOptions(slot: SlotRef): List<LeftoverOption>

    /**
     * Uneaten LEFTOVERS slots from [from] on that their meal's leftovers no longer cover, in slot
     * order: leftovers eaten, thrown out or gone off since, a cooked meal's slot past its items'
     * use-by, or a recipe or setting change. Read only; nothing is cleared. A meal's slots are
     * covered in slot order, so when its leftovers can't cover them all, a slot that doesn't fit is
     * reported and later ones that still fit are not.
     */
    suspend fun uncoveredLeftoverSlots(from: LocalDate): List<PlanSlot>
}
