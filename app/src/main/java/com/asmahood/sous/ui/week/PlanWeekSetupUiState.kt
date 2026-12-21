package com.asmahood.sous.ui.week

import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.PlanWindow
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.SlotKind
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Plan my week's setup (#37 AC1): the days to plan and the dinners to cook on them. */
sealed interface PlanWeekSetupUiState {
    /** Waiting for the default setup or the plan. */
    data object Loading : PlanWeekSetupUiState

    /**
     * [length] days from [start] ([days], in order), at most [maxLength] so they end by [last], the
     * last day of next week (#372 AC3). [building] while Plan builds the draft: the controls are
     * disabled.
     */
    data class Ready(
        val today: LocalDate,
        val start: LocalDate,
        val length: Int,
        val days: List<SetupDay>,
        val last: LocalDate = start.plusDays(MAX_SETUP_DAYS - 1L),
        val maxLength: Int = MAX_SETUP_DAYS,
        val building: Boolean = false,
    ) : PlanWeekSetupUiState {
        /** The days I chose to cook dinner on; dinners already on the plan aren't among them. */
        val cookDinners: List<LocalDate> get() = days.filter { (it.dinner as? DinnerChoice.Open)?.cook == true }.map { it.date }

        val canPlan: Boolean get() = !building && cookDinners.isNotEmpty()
    }
}

/** A day to plan: its dinner, and its lunch when the plan already has one (kept as it is). */
data class SetupDay(val date: LocalDate, val dinner: DinnerChoice, val lunch: KeptSlot? = null)

sealed interface DinnerChoice {
    /** An empty dinner: cook on it or not. */
    data class Open(val cook: Boolean) : DinnerChoice

    /** A dinner already planned or skipped: kept, not a cook dinner Plan my week can choose. */
    data class Kept(val slot: KeptSlot) : DinnerChoice
}

/** A slot already on the plan. */
sealed interface KeptSlot {
    /** Cooking [dishes], main first. */
    data class Cook(val dishes: List<String>) : KeptSlot

    /** Eating the leftovers of [dishes], main first. */
    data class Leftovers(val dishes: List<String>) : KeptSlot

    data object Skipped : KeptSlot
}

/** Most days Plan my week plans at once. */
const val MAX_SETUP_DAYS = 14

/** Most days Plan my week can plan from [start]: up to [MAX_SETUP_DAYS], ending by [window]'s end. */
internal fun maxSetupLength(start: LocalDate, window: PlanWindow): Int =
    (ChronoUnit.DAYS.between(start, window.end) + 1).toInt().coerceIn(1, MAX_SETUP_DAYS)

/**
 * The [length] days from [start] with what the plan ([entries]) already holds; [cook] says whether
 * an empty dinner is chosen to cook.
 */
internal fun buildSetupDays(
    start: LocalDate,
    length: Int,
    entries: List<PlanEntry>,
    cook: (LocalDate) -> Boolean,
): List<SetupDay> {
    val bySlot = entries.associateBy { it.slot.date to it.slot.mealType }
    return (0 until length).map { offset ->
        val date = start.plusDays(offset.toLong())
        val dinner = bySlot[date to MealType.DINNER]?.let { DinnerChoice.Kept(it.toKept()) } ?: DinnerChoice.Open(cook(date))
        SetupDay(date, dinner, bySlot[date to MealType.LUNCH]?.toKept())
    }
}

internal fun PlanEntry.toKept(): KeptSlot = when (slot.kind) {
    SlotKind.COOK -> KeptSlot.Cook(dishes.map { it.recipeName })
    SlotKind.LEFTOVERS -> KeptSlot.Leftovers(dishes.map { it.recipeName })
    SlotKind.SKIP -> KeptSlot.Skipped
}
