package com.asmahood.sous.ui.plan

import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.SlotKind
import java.time.LocalDate

/** A day's lunch and dinner, as a slot picker offers them. */
data class SlotChoiceDay(val lunch: SlotChoice, val dinner: SlotChoice) {
    val date get() = lunch.ref.date
}

/** One slot a picker lists: [Open] to pick, or [Taken] with what's there. */
sealed interface SlotChoice {
    val ref: SlotRef

    data class Open(override val ref: SlotRef) : SlotChoice

    data class Taken(override val ref: SlotRef, val occupant: Occupant) : SlotChoice
}

/** What fills a taken slot. */
sealed interface Occupant {
    /** A meal cooked here: its [dishes], main first. */
    data class Cook(val dishes: List<String>) : Occupant

    /** Leftovers of the meal of [dishes]. */
    data class Leftovers(val dishes: List<String>) : Occupant

    data object Skip : Occupant
}

/**
 * [days] days of slots from [today] on with the plan's [entries] in them: empty slots open, the
 * rest taken with what's there.
 */
internal fun buildSlotChoices(today: LocalDate, days: Int, entries: List<PlanEntry>): List<SlotChoiceDay> {
    val byRef = entries.associateBy { SlotRef(it.slot.date, it.slot.mealType) }
    fun choice(ref: SlotRef): SlotChoice {
        val entry = byRef[ref] ?: return SlotChoice.Open(ref)
        val occupant = when (entry.slot.kind) {
            SlotKind.SKIP -> Occupant.Skip
            SlotKind.COOK -> Occupant.Cook(mealName(entry.dishes))
            SlotKind.LEFTOVERS -> Occupant.Leftovers(mealName(entry.dishes))
        }
        return SlotChoice.Taken(ref, occupant)
    }
    return (0 until days).map { offset ->
        val date = today.plusDays(offset.toLong())
        SlotChoiceDay(choice(SlotRef(date, MealType.LUNCH)), choice(SlotRef(date, MealType.DINNER)))
    }
}
