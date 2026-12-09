package com.asmahood.sous.data.week

import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.plan.DraftSummary
import com.asmahood.sous.engine.plan.LeftoverSlot
import com.asmahood.sous.engine.plan.SessionCandidate
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.LocalDate

/** What Plan my week plans (#37 AC1): the [dates] to plan and the dinners on them I can cook. */
data class WeekSetup(val dates: Set<LocalDate>, val cookDinners: Set<LocalDate>) {
    init {
        require(cookDinners.all { it in dates }) { "cook dinners must be planned days: ${cookDinners - dates}" }
    }
}

/**
 * A Plan my week draft (#37): proposed cook sessions not on the plan yet, edited in memory until
 * accepted. Every edit and Regenerate works against [kitchen], the snapshot the draft was built
 * from, so the draft stays consistent; accepting checks the plan as it stands then.
 */
data class WeekDraft(
    /** The kitchen state the draft was built from. */
    val kitchen: KitchenSnapshot,
    val dates: Set<LocalDate>,
    /** The cook dinners still planned: removing a session takes its date out. */
    val cookDinners: Set<LocalDate>,
    /** A session per proposed cook dinner, by date. */
    val sessions: List<DraftSession>,
    /** Cook dinners already planned or skipped on the plan: kept, nothing proposed (#37 AC8). */
    val kept: List<LocalDate>,
    /** Cook dinners with no main to propose. */
    val noCandidate: List<LocalDate>,
    /** Empty lunches and dinners on [dates], from today on, that neither the plan nor the draft fills. */
    val gaps: List<SlotRef>,
    /** Grocery items and use-soon items the draft uses (#37 AC7), as it stands. */
    val summary: DraftSummary,
    /** Recipes Regenerate has moved away from; it grows with each Regenerate. */
    val avoid: Set<Long> = emptySet(),
) {
    /** The session cooking on [date], if any. */
    fun session(date: LocalDate): DraftSession? = sessions.firstOrNull { it.date == date }
}

/**
 * A draft cook session: [main] cooked for dinner on [date] with [sides], its leftovers eaten in
 * [leftovers].
 */
data class DraftSession(
    val date: LocalDate,
    /** The main: its portions, score and variety clashes (refreshed after every edit). */
    val main: SessionCandidate,
    /** The proposed main and its alternatives, in the planner's order; [main] is one of them. */
    val options: List<SessionCandidate>,
    val sides: List<Recipe> = emptyList(),
    /** Where the leftovers go, by date then lunch before dinner. */
    val leftovers: List<LeftoverSlot>,
    /** Kept as is by Regenerate. */
    val locked: Boolean = false,
    /** Leftover portions no slot takes: candidates for the freezer. */
    val unassignedPortions: Int = 0,
) {
    /** The options to swap in (#37 AC6): every option but [main]. */
    val alternatives: List<SessionCandidate> get() = options.filter { it.recipe.id != main.recipe.id }

    val portions: Int get() = main.portions
}
