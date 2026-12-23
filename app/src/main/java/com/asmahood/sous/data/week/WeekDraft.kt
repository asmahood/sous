package com.asmahood.sous.data.week

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SeasoningRules
import com.asmahood.sous.engine.pairing.SeasoningPicker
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
 * [leftovers]. [seasonings] are the rubs, marinades, sauces and so on chosen for its main and sides
 * (#389), by base recipe id (null: None this time); a seasoned dish not in it gets the default
 * ([seasoningsIn]).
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
    val seasonings: Map<Long, Long?> = emptyMap(),
) {
    /** The options to swap in (#37 AC6): every option but [main]. */
    val alternatives: List<SessionCandidate> get() = options.filter { it.recipe.id != main.recipe.id }

    val portions: Int get() = main.portions
}

/**
 * The seasoning of each seasoned dish (the main, then each side) of [this] session in [state]
 * (#389), by base recipe id: the one chosen ([DraftSession.seasonings]) while it's still of the
 * dish's kind, else the default ([SeasoningPicker.defaultPick] at the session's portions, the last
 * one used with it, else what it comes with); null for none.
 */
fun DraftSession.seasoningsIn(state: KitchenState): Map<Long, Long?> {
    val snapshot = state.snapshot
    // As the recipes are now: one edited since the draft was built is seasoned as it says now.
    return (listOf(main.recipe) + sides).map { snapshot.recipe(it.id) ?: it }.filter { it.seasoning != Seasoning.NONE }.associate { base ->
        val type = SeasoningRules.pairedType(base.seasoning)
        val chosen = if (seasonings.containsKey(base.id)) seasonings[base.id] else NOT_CHOSEN
        base.id to when {
            chosen == null -> null
            chosen != NOT_CHOSEN && snapshot.recipe(chosen)?.type == type -> chosen
            else -> SeasoningPicker.defaultPick(snapshot, state.simulation, base.id, portions)?.recipe?.id
        }
    }
}

/** Not in [DraftSession.seasonings]; Room ids start at 1. */
private const val NOT_CHOSEN = -1L
