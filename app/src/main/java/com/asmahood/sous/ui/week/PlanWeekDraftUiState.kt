package com.asmahood.sous.ui.week

import com.asmahood.sous.ui.compose.SeasoningUi
import com.asmahood.sous.ui.recipes.SeasoningPickerView
import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.week.DraftSession
import com.asmahood.sous.data.week.WeekDraft
import com.asmahood.sous.data.week.WeekDrafts
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.plan.SessionCandidate
import com.asmahood.sous.engine.plan.VarietyClash
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.ui.plan.DisabledReason
import java.time.LocalDate

/** The Plan my week draft (#37 AC2, AC6, AC7). */
sealed interface PlanWeekDraftUiState {
    /** Waiting for the draft and the plan. */
    data object Loading : PlanWeekDraftUiState

    /** There is no draft: it was never built here, or the app was restarted since. */
    data object Gone : PlanWeekDraftUiState

    /**
     * The draft by day ([days], from today on) with its [summary]. [busy] while an edit, Regenerate
     * or Accept runs: the actions are disabled. [edited] once I changed the draft here, so leaving
     * asks first.
     */
    data class Ready(
        val today: LocalDate,
        val days: List<DraftDayUi>,
        val summary: DraftSummaryUi,
        val busy: Boolean = false,
        val edited: Boolean = false,
        val sidePicker: SidePickerUi? = null,
        val leftoverPick: DraftLeftoverPickUi? = null,
        /** The seasoning picker for a session's main or side (#389), while it's open. */
        val seasoningPicker: SeasoningPickerView? = null,
    ) : PlanWeekDraftUiState {
        val sessions: List<SessionUi> get() = days.mapNotNull { (it.dinner as? DraftSlotUi.Cook)?.session }

        /** Regenerate re-plans the unlocked sessions: there must be one. */
        val canRegenerate: Boolean get() = !busy && sessions.any { !it.locked }

        val canAccept: Boolean get() = !busy && sessions.isNotEmpty()

        fun session(date: LocalDate): SessionUi? = sessions.firstOrNull { it.date == date }
    }
}

/** A planned day: what its lunch and dinner will be. */
data class DraftDayUi(val date: LocalDate, val lunch: DraftSlotUi, val dinner: DraftSlotUi)

/** What a lunch or dinner of the draft week holds. */
sealed interface DraftSlotUi {
    /** A draft cook session cooks this dinner. */
    data class Cook(val session: SessionUi) : DraftSlotUi

    /** [portions] of the leftovers of [recipe], cooked on [cookDate] in the draft. */
    data class Leftovers(val recipe: String, val cookDate: LocalDate, val portions: Int) : DraftSlotUi

    /** Already on the plan, kept as it is (#37 AC8). */
    data class OnPlan(val slot: KeptSlot) : DraftSlotUi

    /** A cook dinner with no main to propose. */
    data object NoCandidate : DraftSlotUi

    /** Nothing covers it. */
    data object Gap : DraftSlotUi
}

/**
 * A draft cook session: [name] cooked for dinner on [date], [portions] in all, its leftovers eaten
 * in [leftovers]; [sparePortions] no slot takes. [clashes] are how it repeats its neighbouring cook
 * days (#37 AC5). [alternatives] are the options to swap in (#37 AC6). [sides] are served with it;
 * [leftoverPortions] is how many portions are left over once the dinner has eaten.
 */
data class SessionUi(
    val date: LocalDate,
    val recipeId: Long,
    val name: String,
    val bucket: Bucket,
    val missingCount: Int,
    val portions: Int,
    val leftovers: List<LeftoverUi>,
    val sparePortions: Int,
    val clashes: List<VarietyClash>,
    val locked: Boolean,
    val alternatives: List<AlternativeUi>,
    val sides: List<SideUi> = emptyList(),
    val leftoverPortions: Int = 0,
    /** Its seasoned dishes' rubs, marinades, sauces and so on, as accepting would plan them (#389). */
    val seasonings: List<SeasoningUi> = emptyList(),
)

/** A side served with a session's main. */
data class SideUi(val recipeId: Long, val name: String)

/**
 * Adding sides to the session on [date] (#37 AC6, #34): [options] are the suggestions, best first,
 * [picked] the ones ticked. [loading] until the suggestions are known.
 */
data class SidePickerUi(
    val date: LocalDate,
    val mainName: String,
    val loading: Boolean,
    val options: List<SideOptionUi>,
    val picked: Set<Long>,
) {
    val canAdd: Boolean get() = !loading && picked.isNotEmpty()
}

/** A suggested side: how it stands against stock, and whether it shares the main's cuisine. */
data class SideOptionUi(
    val recipeId: Long,
    val name: String,
    val bucket: Bucket,
    val missingCount: Int,
    val sharesCuisine: Boolean,
)

/**
 * Changing where the leftovers of the session on [date] go (#37 AC6): [rows] are the slots of the
 * week they could fill, [total] portions in all, [unassigned] of them not given to a ticked row.
 * [current] are the slots the session eats now; saving is offered once the ticked ones differ.
 */
data class DraftLeftoverPickUi(
    val date: LocalDate,
    val mainName: String,
    val total: Int,
    val rows: List<DraftLeftoverRowUi>,
    val unassigned: Int,
    val current: Set<SlotRef>,
) {
    val ticked: Set<SlotRef> get() = rows.filter { it.checked }.mapTo(HashSet()) { it.ref }
    val canSave: Boolean get() = ticked != current
}

/**
 * A slot that could take [portions] of the leftovers: [checked], or [disabled] with the reason.
 * [enabled] says whether it can be toggled: a slot the session eats now always can, whatever its
 * reason (its leftovers may no longer last until then once a side was added).
 */
data class DraftLeftoverRowUi(
    val ref: SlotRef,
    val portions: Int,
    val checked: Boolean,
    val disabled: DisabledReason?,
    val enabled: Boolean = disabled == null,
)

data class LeftoverUi(val slot: SlotRef, val portions: Int)

/** A main to swap in: how it stands against stock, its portions and variety clashes. */
data class AlternativeUi(
    val recipeId: Long,
    val name: String,
    val bucket: Bucket,
    val missingCount: Int,
    val portions: Int,
    val clashes: List<VarietyClash>,
)

/**
 * The draft's summary (#37 AC7): the [groceryItems] it needs, and the use-soon items it could
 * still use ([useSoon]), [useSoonUsedCount] of them used.
 */
data class DraftSummaryUi(
    val groceryItems: List<String>,
    val useSoon: List<UseSoonUi>,
) {
    val groceryCount: Int get() = groceryItems.size
    val useSoonUsedCount: Int get() = useSoon.count { it.used }
    val useSoonCount: Int get() = useSoon.size
}

/** A use-soon ingredient batch the draft could use; [used] when it does. */
data class UseSoonUi(val name: String, val useBy: UseByLabel?, val used: Boolean)

/**
 * [draft] by day from [today] on: each session's dinner, the slots its leftovers fill, what the
 * plan ([entries]) already holds, cook dinners with nothing to propose, and gaps.
 */
internal fun buildDraftReady(draft: WeekDraft, entries: List<PlanEntry>, today: LocalDate): PlanWeekDraftUiState.Ready {
    val onPlan = entries.associateBy { SlotRef(it.slot.date, it.slot.mealType) }
    val leftovers = buildMap {
        for (session in draft.sessions) {
            for (slot in session.leftovers) {
                put(SlotRef(slot.date, slot.mealType), DraftSlotUi.Leftovers(session.main.recipe.name, session.date, slot.portions))
            }
        }
    }
    val sessions = draft.sessions.associate { it.date to it.toUi(draft.kitchen) }
    fun slot(date: LocalDate, mealType: MealType): DraftSlotUi {
        val ref = SlotRef(date, mealType)
        if (mealType == MealType.DINNER) sessions[date]?.let { return DraftSlotUi.Cook(it) }
        leftovers[ref]?.let { return it }
        onPlan[ref]?.let { return DraftSlotUi.OnPlan(it.toKept()) }
        if (mealType == MealType.DINNER && date in draft.noCandidate) return DraftSlotUi.NoCandidate
        return DraftSlotUi.Gap
    }
    val days = draft.dates.filter { !it.isBefore(today) }.sorted().map { date ->
        DraftDayUi(date, slot(date, MealType.LUNCH), slot(date, MealType.DINNER))
    }
    return PlanWeekDraftUiState.Ready(today = today, days = days, summary = draft.summaryUi(today))
}

private fun DraftSession.toUi(kitchen: KitchenSnapshot) = SessionUi(
    date = date,
    recipeId = main.recipe.id,
    name = main.recipe.name,
    bucket = main.scored.match.bucket,
    missingCount = main.scored.match.missingCount,
    portions = portions,
    leftovers = leftovers.map { LeftoverUi(SlotRef(it.date, it.mealType), it.portions) },
    sparePortions = unassignedPortions,
    clashes = main.clashes,
    locked = locked,
    alternatives = alternatives.map { it.toAlternative() },
    sides = sides.map { SideUi(it.id, it.name) },
    leftoverPortions = WeekDrafts.leftoverPortions(kitchen, this).coerceAtLeast(0),
)

private fun SessionCandidate.toAlternative() = AlternativeUi(
    recipeId = recipe.id,
    name = recipe.name,
    bucket = scored.match.bucket,
    missingCount = scored.match.missingCount,
    portions = portions,
    clashes = clashes,
)

private fun WeekDraft.summaryUi(today: LocalDate): DraftSummaryUi {
    val used = summary.useSoonUsed.mapTo(HashSet()) { it.id }
    return DraftSummaryUi(
        groceryItems = summary.groceryItems.map { it.name },
        useSoon = summary.useSoonStillUsable.map { item ->
            UseSoonUi(
                name = item.ingredientId?.let { kitchen.ingredient(it)?.name } ?: item.name.orEmpty(),
                useBy = UseByLabel.of(item.useBy, today),
                used = item.id in used,
            )
        },
    )
}
