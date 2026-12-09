package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.LocalDate

/** One slot of a suggested fill: eat [portions] of the leftovers at [mealType] on [date]. */
data class LeftoverSlot(val date: LocalDate, val mealType: MealType, val portions: Int)

/**
 * A suggested fill: the [slots] in time order, and the portions no slot took
 * ([unassigned]), which are candidates for the freezer.
 */
data class LeftoverFill(val slots: List<LeftoverSlot>, val unassigned: Int)

/**
 * Suggests where a cook session's leftovers go (#36 AC3) and works out a meal's
 * unassigned portions (#35 AC3).
 */
object LeftoverAllocator {

    /**
     * The suggested fill for [portions] leftover portions of a meal cooked at
     * [cookMealType] on [cookDate], good through [useBy] (null: no use-by limit).
     *
     * Takes the empty lunch and dinner slots after the cook slot, in time order,
     * from today on and no later than [com.asmahood.sous.engine.snapshot.KitchenSettings.maxLeftoverDays]
     * after cooking or [useBy]. Each slot takes its own portions; a slot needing more
     * than are left is passed over (no partial slots), and later slots that fit
     * are still filled. What no slot takes is [LeftoverFill.unassigned].
     *
     * Only slots [eligible] accepts are considered: the week planner keeps a
     * session's leftovers to the days being planned, before the next cook dinner.
     */
    fun suggestFill(
        kitchen: KitchenSnapshot,
        cookDate: LocalDate,
        cookMealType: MealType,
        portions: Int,
        useBy: LocalDate?,
        eligible: (LocalDate, MealType) -> Boolean = { _, _ -> true },
    ): LeftoverFill {
        if (portions <= 0) return LeftoverFill(emptyList(), 0)
        val maxDate = cookDate.plusDays(kitchen.settings.maxLeftoverDays.toLong())
        val lastDate = if (useBy != null && useBy.isBefore(maxDate)) useBy else maxDate
        val occupied = kitchen.planSlots.mapTo(HashSet()) { it.date to it.mealType }

        val slots = mutableListOf<LeftoverSlot>()
        var left = portions
        var date = cookDate
        while (left > 0 && !date.isAfter(lastDate)) {
            for (mealType in MealType.entries) {
                if (date == cookDate && mealType.ordinal <= cookMealType.ordinal) continue
                if (date.isBefore(kitchen.today) || (date to mealType) in occupied) continue
                if (!eligible(date, mealType)) continue
                val need = kitchen.portionsFor(date, mealType)
                if (need > left) continue
                slots += LeftoverSlot(date, mealType, need)
                left -= need
            }
            date = date.plusDays(1)
        }
        return LeftoverFill(slots, left)
    }

    /**
     * Portions of meal [mealId] neither eaten at its cook slot nor assigned to one
     * of its LEFTOVERS slots (eaten or not), at least 0; 0 for an unknown meal.
     *
     * A cooked meal's leftovers are its recorded [com.asmahood.sous.engine.model.Meal.leftoverPortions];
     * a planned meal's (or a cooked one that never recorded them) are its portions
     * minus its cook slot's portions.
     */
    fun unassignedPortions(kitchen: KitchenSnapshot, mealId: Long): Int {
        val meal = kitchen.meals.firstOrNull { it.id == mealId } ?: return 0
        val recorded = if (meal.status == MealStatus.COOKED) meal.leftoverPortions else null
        val leftover = recorded ?: run {
            val eatenNow = kitchen.cookSlotOf(mealId)?.let { kitchen.portionsFor(it.date, it.mealType) } ?: 0
            meal.portions - eatenNow
        }
        val assigned = kitchen.planSlots
            .filter { it.kind == SlotKind.LEFTOVERS && it.mealId == mealId }
            .sumOf { kitchen.portionsFor(it.date, it.mealType) }
        return (leftover - assigned).coerceAtLeast(0)
    }
}
