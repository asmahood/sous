package com.asmahood.sous.ui.plan

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.plan.LeftoverOption
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.plan.planWindow
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.ui.compose.SeasoningUi
import com.asmahood.sous.ui.recipes.SeasoningPickerView
import com.asmahood.sous.engine.plan.LeftoverFill
import java.time.LocalDate

/** Add meal (#36 AC1-AC3): the meal for an empty slot, then where its leftovers go. */
sealed interface AddMealUiState {
    data object Loading : AddMealUiState

    /**
     * Picking the meal for [slot]: [main] and [sides] (each with its bucket now), cooking [portions],
     * [eatsHere] of them eaten at the slot. [picker] is the recipe search open over the form.
     * [seasonings] are the seasoned dishes' rubs, marinades, sauces and so on (#389), by dish, which
     * [seasoningPicker] changes. Once saved with a marinade too late to marinate (#15 AC5):
     * [tooLate] is the warning, or [seasoningPicker] another marinade is picked from, or
     * [moveTargets] the slots to move to.
     */
    data class Form(
        val slot: SlotRef,
        val today: LocalDate,
        val main: RecipeOptionUi?,
        val sides: List<RecipeOptionUi>,
        val portions: Int,
        val eatsHere: Int,
        val picker: AddMealPickerUi? = null,
        val saving: Boolean = false,
        val tooLate: TooLateUi? = null,
        val seasoningPicker: SeasoningPickerView? = null,
        val moveTargets: List<SlotRef>? = null,
        val seasonings: List<SeasoningUi> = emptyList(),
    ) : AddMealUiState {
        /** Portions left over after the slot eats its own. */
        val leftovers: Int get() = (portions - eatsHere).coerceAtLeast(0)
        val canSave: Boolean get() = main != null && !saving
    }

    /**
     * The meal ([dishes], main first) is planned at [slot] with [total] leftover portions. The
     * suggested fill is [suggestion], leaving [suggestionUnassigned] portions; [pick] is set while
     * the slots are picked by hand.
     */
    data class Leftovers(
        val slot: SlotRef,
        val today: LocalDate,
        val mealId: Long,
        val dishes: List<String>,
        val total: Int,
        val suggestion: List<LeftoverSlotUi>,
        val suggestionUnassigned: Int,
        val pick: LeftoverPickUi? = null,
        val saving: Boolean = false,
    ) : AddMealUiState
}

/** Searching recipes for the main or a side: [query] typed, [candidates] that match it. */
data class AddMealPickerUi(val role: DishRole, val query: String, val candidates: List<RecipeOptionUi>)

/** [portions] of the leftovers eaten at [ref]. */
data class LeftoverSlotUi(val ref: SlotRef, val portions: Int)

/**
 * Picking leftover slots by hand: [rows] from the cook day on, [unassigned] portions not yet given
 * to a ticked row. [loading] until the slots' eligibility is known.
 */
data class LeftoverPickUi(val rows: List<LeftoverRowUi>, val unassigned: Int, val loading: Boolean = false) {
    val canAssign: Boolean get() = !loading && rows.any { it.checked }
}

/** A slot that could take [portions] of the leftovers: [checked], or [disabled] with the reason. */
data class LeftoverRowUi(val ref: SlotRef, val portions: Int, val checked: Boolean, val disabled: DisabledReason?)

/** Why a slot can't take the leftovers. */
sealed interface DisabledReason {
    /** It comes before the cook (or is in the past). */
    data object BeforeCook : DisabledReason

    /** It holds [dishes]' cook or leftovers. */
    data class Taken(val dishes: List<String>) : DisabledReason

    /** It is a Skip. */
    data object Skipped : DisabledReason

    /** The leftovers are no longer good then: past their use-by or max leftover days, [lastDate] if known. */
    data class PastUseBy(val lastDate: LocalDate?) : DisabledReason

    /** It eats more portions than are still unassigned. */
    data object NotEnough : DisabledReason
}

/** What Add meal did, handed back to the plan for its snackbar. */
data class MealAdded(val dishes: List<String>, val slot: SlotRef, val leftoverSlots: List<SlotRef>)

/**
 * The slots leftovers of a meal cooked at [cook] can be picked from: lunch and dinner from the cook
 * day through max leftover days after it, but not past next week (#372 AC3), the cook slot itself
 * left out.
 */
internal fun leftoverWindow(cook: SlotRef, kitchen: KitchenState): List<SlotRef> {
    val days = kitchen.snapshot.settings.maxLeftoverDays.toLong()
    val end = planWindow(kitchen.today).end
    return (0..days).map { cook.date.plusDays(it) }.filter { !it.isAfter(end) }.flatMap { date ->
        MealType.entries.map { SlotRef(date, it) }
    }.filter { it != cook }
}

/**
 * The suggested fill without the slots after [last] (the end of next week, #372 AC3): their
 * portions are left unassigned.
 */
internal fun LeftoverFill.within(last: LocalDate): LeftoverFill {
    val (kept, dropped) = slots.partition { !it.date.isAfter(last) }
    return LeftoverFill(kept, unassigned + dropped.sumOf { it.portions })
}

/**
 * The pick rows for leftovers of the meal cooked at [cook], [total] portions of them. [eligible]
 * are the window's slots the meal's leftovers can fill (from the plan repository), null while they
 * load; [ticked] the slots picked so far (a ticked slot that is now disabled doesn't count). A row
 * is disabled for the first reason that holds, in the order of [DisabledReason]'s cases; a ticked
 * row is never [DisabledReason.NotEnough].
 */
internal fun buildLeftoverPick(
    cook: SlotRef,
    total: Int,
    kitchen: KitchenState,
    eligible: Map<SlotRef, LeftoverOption>?,
    ticked: Set<SlotRef>,
): LeftoverPickUi {
    val snapshot = kitchen.snapshot
    val occupied = snapshot.planSlots.associateBy { SlotRef(it.date, it.mealType) }
    val lastDate = eligible?.values?.firstNotNullOfOrNull { it.lastDate }
    val window = leftoverWindow(cook, kitchen)
    val blocked = window.associateWith { ref ->
        val slot = occupied[ref]
        when {
            !ref.isAfter(cook) || ref.date.isBefore(kitchen.today) -> DisabledReason.BeforeCook
            slot?.kind == SlotKind.SKIP -> DisabledReason.Skipped
            slot != null -> DisabledReason.Taken(
                snapshot.dishesOf(slot.mealId ?: -1)
                    .filter { it.role != DishRole.SEASONING }
                    .sortedBy { it.role.ordinal }
                    .map { it.recipeName },
            )
            eligible != null && ref !in eligible -> DisabledReason.PastUseBy(lastDate)
            else -> null
        }
    }
    fun need(ref: SlotRef) = snapshot.settings.defaultPortions(ref.mealType)
    val picked = window.filter { it in ticked && blocked[it] == null }
    val unassigned = total - picked.sumOf { need(it) }
    val rows = window.map { ref ->
        val checked = ref in picked
        val reason = blocked[ref] ?: DisabledReason.NotEnough.takeIf { !checked && need(ref) > unassigned }
        LeftoverRowUi(ref, need(ref), checked, reason)
    }
    return LeftoverPickUi(rows, unassigned, loading = eligible == null)
}

/** Whether this slot comes after [other]: a later date, or dinner after lunch the same day. */
internal fun SlotRef.isAfter(other: SlotRef): Boolean =
    date.isAfter(other.date) || (date == other.date && mealType.ordinal > other.mealType.ordinal)
