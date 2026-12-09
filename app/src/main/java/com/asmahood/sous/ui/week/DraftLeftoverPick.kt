package com.asmahood.sous.ui.week

import com.asmahood.sous.data.plan.SLOT_REF_ORDER
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.week.DraftSession
import com.asmahood.sous.data.week.WeekDraft
import com.asmahood.sous.data.week.WeekDrafts
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.ui.plan.DisabledReason
import com.asmahood.sous.ui.plan.isAfter
import java.time.LocalDate

/**
 * The slots of [draft]'s week the leftovers of [session] could fill: lunch and dinner from its cook
 * day through max leftover days after it, only on the week's days, the cook dinner left out.
 */
internal fun draftLeftoverWindow(draft: WeekDraft, session: DraftSession): List<SlotRef> {
    val cook = SlotRef(session.date, MealType.DINNER)
    val last = session.date.plusDays(draft.kitchen.settings.maxLeftoverDays.toLong())
    return draft.dates.filter { !it.isBefore(session.date) && !it.isAfter(last) }.sorted()
        .flatMap { date -> MealType.entries.map { SlotRef(date, it) } }
        .filter { it != cook }
}

/**
 * The pick rows for where [session]'s leftovers go, with [ticked] the slots picked so far. A row is
 * disabled for the first reason that holds, as [com.asmahood.sous.data.week.PlanMyWeekRepository.assignLeftovers]
 * would refuse it: before the cook (or before [today]), a Skip or a meal on the plan, a cook dinner
 * or another session's leftovers in the draft, past the leftovers' last date, or (unticked) more
 * portions than are unassigned. A slot the session eats now keeps its portions and can always be
 * toggled; a new slot eats the plan's portions for it. A ticked row that can't be toggled doesn't
 * count.
 */
internal fun buildDraftLeftoverPick(
    draft: WeekDraft,
    session: DraftSession,
    today: LocalDate,
    ticked: Set<SlotRef>,
): DraftLeftoverPickUi {
    val kitchen = draft.kitchen
    val cook = SlotRef(session.date, MealType.DINNER)
    val current = session.leftovers.associate { SlotRef(it.date, it.mealType) to it.portions }
    val onPlan = kitchen.planSlots.associateBy { SlotRef(it.date, it.mealType) }
    val cookDinners = draft.cookDinners.filter { it != session.date }.associateWith { date -> draft.session(date)?.main?.recipe?.name }
    val otherLeftovers = draft.sessions.filter { it.date != session.date }.flatMap { other ->
        other.leftovers.map { SlotRef(it.date, it.mealType) to other.main.recipe.name }
    }.toMap()
    val lastDate = WeekDrafts.leftoverLastDate(kitchen, session)
    // The slots it eats now are always listed, so saving never drops one unseen.
    val window = (draftLeftoverWindow(draft, session) + current.keys).distinct().sortedWith(SLOT_REF_ORDER)

    val blocked = window.associateWith { ref ->
        val planSlot = onPlan[ref]
        when {
            !ref.isAfter(cook) || ref.date.isBefore(today) -> DisabledReason.BeforeCook
            planSlot?.kind == SlotKind.SKIP -> DisabledReason.Skipped
            planSlot != null -> DisabledReason.Taken(
                kitchen.dishesOf(planSlot.mealId ?: -1)
                    .filter { it.role != DishRole.SEASONING }
                    .sortedBy { it.role.ordinal }
                    .map { it.recipeName },
            )
            ref.mealType == MealType.DINNER && ref.date in cookDinners -> DisabledReason.Taken(listOfNotNull(cookDinners[ref.date]))
            ref in otherLeftovers -> DisabledReason.Taken(listOf(otherLeftovers.getValue(ref)))
            ref.date.isAfter(lastDate) -> DisabledReason.PastUseBy(lastDate)
            else -> null
        }
    }
    fun portions(ref: SlotRef) = current[ref] ?: kitchen.portionsFor(ref.date, ref.mealType)
    fun toggleable(ref: SlotRef) = blocked[ref] == null || ref in current
    val picked = window.filter { it in ticked && toggleable(it) }
    val total = WeekDrafts.leftoverPortions(kitchen, session).coerceAtLeast(0)
    val unassigned = total - picked.sumOf { portions(it) }
    val rows = window.map { ref ->
        val checked = ref in picked
        val reason = blocked[ref] ?: DisabledReason.NotEnough.takeIf { !checked && portions(ref) > unassigned }
        val enabled = reason == null || (ref in current && reason != DisabledReason.NotEnough)
        DraftLeftoverRowUi(ref, portions(ref), checked, reason, enabled)
    }
    return DraftLeftoverPickUi(
        date = session.date,
        mainName = session.main.recipe.name,
        total = total,
        rows = rows,
        unassigned = unassigned,
        current = current.keys,
    )
}
