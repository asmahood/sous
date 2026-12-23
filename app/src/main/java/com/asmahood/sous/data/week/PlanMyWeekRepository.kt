package com.asmahood.sous.data.week

import com.asmahood.sous.data.plan.LeftoverAssignment
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.compose.SideSuggestion
import java.time.LocalDate
import kotlinx.coroutines.flow.StateFlow

/** The outcome of a draft edit. On a refusal nothing changed. */
sealed interface DraftEditResult {
    /** Done: the draft as it now stands. */
    data class Updated(val draft: WeekDraft) : DraftEditResult

    /** There is no draft (none built yet, or it was accepted or discarded). */
    data object NoDraft : DraftEditResult

    /** The draft has no session cooking on [date]. */
    data class NoSession(val date: LocalDate) : DraftEditResult

    /** Recipe [recipeId] isn't one of the session's options. */
    data class NotAnOption(val recipeId: Long) : DraftEditResult

    /** Recipe [recipeId] isn't a side recipe (or no longer exists). */
    data class NotASide(val recipeId: Long) : DraftEditResult

    /** No draft session eats leftovers at [slot]. */
    data class NoLeftovers(val slot: SlotRef) : DraftEditResult
}

/**
 * The outcome of [PlanMyWeekRepository.assignLeftovers]: all or nothing, refused for the same
 * reasons as [com.asmahood.sous.data.plan.PlanRepository.assignLeftovers]; [slot] is the first
 * slot refused.
 */
sealed interface DraftLeftoversResult {
    /** Done: the draft as it now stands. */
    data class Assigned(val draft: WeekDraft) : DraftLeftoversResult

    data object NoDraft : DraftLeftoversResult

    data class NoSession(val date: LocalDate) : DraftLeftoversResult

    /** [slot] is on the plan, a cook dinner of the draft, or eats another session's leftovers (or these). */
    data class SlotTaken(val slot: SlotRef) : DraftLeftoversResult

    /** [slot] is before today, or not after the session's dinner. */
    data class NotAfterCook(val slot: SlotRef) : DraftLeftoversResult

    /** The leftovers aren't good on [slot]'s date: they last until [lastDate]. */
    data class PastUseBy(val slot: SlotRef, val lastDate: LocalDate) : DraftLeftoversResult

    /** Only [available] unassigned whole portions are left for [slot]. */
    data class NotEnoughPortions(val slot: SlotRef, val available: Int) : DraftLeftoversResult
}

/** Why accepting skipped a session; it was skipped with its leftovers. */
enum class SkipReason {
    /** Its dinner was planned or skipped since the draft was built (#37 AC8). */
    DINNER_TAKEN,

    /** Its date is now in the past. */
    PAST,

    /** Its main recipe was deleted since the draft was built. */
    RECIPE_GONE,
}

data class SkippedSession(val date: LocalDate, val reason: SkipReason)

/**
 * A meal accepting planned at [slot] with [marinade], which needs [marinateMinHours] h and it's
 * already too late to start it for that long (#15 AC5).
 */
data class TooLateMeal(val slot: SlotRef, val marinade: String, val marinateMinHours: Double)

sealed interface AcceptResult {
    /**
     * Written to the plan: [mealIds] by cook date. [skippedSessions] weren't written at all;
     * [keptSlots] are leftover slots filled on the plan since the draft was built, kept as they
     * are, by date then lunch before dinner. [tooLate] are the meals written with a marinade it's
     * already too late to marinate long enough, by date.
     */
    data class Accepted(
        val mealIds: Map<LocalDate, Long>,
        val skippedSessions: List<SkippedSession>,
        val keptSlots: List<SlotRef>,
        val tooLate: List<TooLateMeal> = emptyList(),
    ) : AcceptResult

    data object NoDraft : AcceptResult
}

/**
 * Plan my week (#37 AC1, AC6, AC8, AC9): builds a draft week from the kitchen state, edits it in
 * memory and writes it into the plan.
 *
 * There is one draft at a time, shared by every screen through [draft]. Building and every edit
 * run the engine off the main thread, one at a time in call order. After each edit the draft's
 * variety clashes, gaps and summary are worked out again.
 */
interface PlanMyWeekRepository {

    /** The current draft; null before [build] and after [accept] or [discard]. */
    val draft: StateFlow<WeekDraft?>

    /**
     * The setup to start from (#37 AC1): the next 7 days from today, cooking on those whose
     * weekday I cooked on last time (every day if I never planned a week).
     */
    suspend fun defaultSetup(): WeekSetup

    /**
     * Proposes a draft for [setup] from the current kitchen state and makes it [draft]. Cook
     * dinners before today are left out. The cook weekdays among [WeekSetup.dates] are remembered
     * for next time; weekdays outside them keep what was remembered.
     */
    suspend fun build(setup: WeekSetup): WeekDraft

    /**
     * Swaps the main of the session on [date] for its option [recipeId] (#37 AC6), with that
     * option's portions and leftovers. Leftover slots another session has taken since are left out.
     * Other sessions aren't re-planned. Swapping in the current main changes nothing.
     */
    suspend fun swap(date: LocalDate, recipeId: Long): DraftEditResult

    /** Locks or unlocks the session on [date]: Regenerate keeps a locked session as it is. */
    suspend fun setLocked(date: LocalDate, locked: Boolean): DraftEditResult

    /**
     * Removes the session on [date] with its leftovers: its dinner is no longer a cook dinner of the
     * draft, so it shows as a gap and Regenerate doesn't plan it again.
     */
    suspend fun remove(date: LocalDate): DraftEditResult

    /**
     * Sides for the session on [date] (#34), best first, matched against the stock left once the
     * plan and the whole draft have theirs; sides already on the session are left out. Empty if
     * there is no draft or no such session.
     */
    suspend fun sideSuggestions(date: LocalDate): List<SideSuggestion>

    /** Adds side recipe [recipeId] to the session on [date]; adding one it has changes nothing. */
    suspend fun addSide(date: LocalDate, recipeId: Long): DraftEditResult

    /** Takes side [recipeId] off the session on [date]; one it hasn't got changes nothing. */
    suspend fun removeSide(date: LocalDate, recipeId: Long): DraftEditResult

    /**
     * Chooses [seasoningId] (null: None this time) for the session on [date]'s main or side
     * [baseId] (#389); accepting writes it in place of the default. [DraftEditResult.NotAnOption]
     * when [baseId] isn't the session's main or one of its sides.
     */
    suspend fun setSeasoning(date: LocalDate, baseId: Long, seasoningId: Long?): DraftEditResult

    /**
     * Adds [slots] to the session on [date]'s leftovers, all or nothing (#37 AC6). The session's
     * leftovers are its portions less the dinner's, good until the lowest "leftovers keep" days of
     * its main and sides (3 when none sets it) or max leftover days after cooking, whichever is
     * sooner; each slot must be empty on the plan and in the draft (cook dinners included), today
     * or later and after the dinner, and covered alongside the session's other leftover slots.
     *
     * @throws IllegalArgumentException for no slots, a slot twice, or portions below 1
     */
    suspend fun assignLeftovers(date: LocalDate, slots: List<LeftoverAssignment>): DraftLeftoversResult

    /** Takes [slot] out of the leftovers of the session that eats it there. */
    suspend fun unassignLeftovers(slot: SlotRef): DraftEditResult

    /**
     * Re-plans the unlocked sessions (#37 AC6): locked ones are kept with their sides and leftovers;
     * the others' current mains join the recipes to avoid, which build up over Regenerates.
     */
    suspend fun regenerate(): DraftEditResult

    /**
     * Writes the draft into the plan in one transaction (#37 AC8, AC9): each session as a planned
     * meal (main, then sides, then each seasoned dish's seasoning: the one chosen in the draft, else
     * the one [com.asmahood.sous.engine.pairing.SeasoningPicker.defaultPick] pre-selects, #38 AC1,
     * #389; [seasoningsIn]) with
     * its COOK slot and its LEFTOVERS slots. Nothing on the plan is
     * overwritten: a session whose dinner was filled since is skipped, and a leftover slot filled
     * since is kept and reported. Clears the draft.
     */
    suspend fun accept(): AcceptResult

    /** Drops the draft. */
    fun discard()
}
