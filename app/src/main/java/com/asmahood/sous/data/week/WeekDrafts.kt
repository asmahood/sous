package com.asmahood.sous.data.week

import com.asmahood.sous.data.plan.LeftoverAssignment
import com.asmahood.sous.data.plan.LeftoverClaim
import com.asmahood.sous.data.plan.LeftoverCoverage
import com.asmahood.sous.data.plan.LeftoverSource
import com.asmahood.sous.data.plan.SLOT_REF_ORDER
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.recipe.RecipeDefaults
import com.asmahood.sous.engine.compose.SideSuggester
import com.asmahood.sous.engine.compose.SideSuggestion
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.plan.DraftSummarizer
import com.asmahood.sous.engine.plan.LeftoverSlot
import com.asmahood.sous.engine.plan.ProposedDish
import com.asmahood.sous.engine.plan.ProposedMeal
import com.asmahood.sous.engine.plan.SessionCandidate
import com.asmahood.sous.engine.plan.SessionStatus
import com.asmahood.sous.engine.plan.WeekPlanRequest
import com.asmahood.sous.engine.plan.WeekPlanner
import com.asmahood.sous.engine.plan.WeekProposal
import com.asmahood.sous.engine.plan.withProposedMeal
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.LocalDate

/**
 * Building and editing a [WeekDraft]: pure functions over the draft and the snapshot it holds, no
 * database, clock or threads. Every edit ends with [refresh].
 */
internal object WeekDrafts {

    /** Proposes the draft for [setup] on [kitchen]; cook dinners before today are left out. */
    fun build(kitchen: KitchenSnapshot, setup: WeekSetup): WeekDraft {
        val cookDinners = setup.cookDinners.filterTo(HashSet()) { !it.isBefore(kitchen.today) }
        val proposal = WeekPlanner.propose(kitchen, WeekPlanRequest(setup.dates, cookDinners))
        return fromProposal(kitchen, setup.dates, cookDinners, proposal, previous = emptyList(), avoid = emptySet())
    }

    fun swap(draft: WeekDraft, date: LocalDate, recipeId: Long): DraftEditResult {
        val session = draft.session(date) ?: return DraftEditResult.NoSession(date)
        val option = session.options.firstOrNull { it.recipe.id == recipeId }
            ?: return DraftEditResult.NotAnOption(recipeId)
        if (recipeId == session.main.recipe.id) return DraftEditResult.Updated(draft)
        val taken = draftSlots(draft, except = session)
        val swapped = session.copy(main = option, leftovers = option.leftovers.slots.filter { it.ref() !in taken })
        return DraftEditResult.Updated(refresh(draft.replace(swapped)))
    }

    fun setLocked(draft: WeekDraft, date: LocalDate, locked: Boolean): DraftEditResult {
        val session = draft.session(date) ?: return DraftEditResult.NoSession(date)
        return DraftEditResult.Updated(draft.replace(session.copy(locked = locked)))
    }

    fun remove(draft: WeekDraft, date: LocalDate): DraftEditResult {
        draft.session(date) ?: return DraftEditResult.NoSession(date)
        val removed = draft.copy(sessions = draft.sessions.filter { it.date != date }, cookDinners = draft.cookDinners - date)
        return DraftEditResult.Updated(refresh(removed))
    }

    fun sideSuggestions(draft: WeekDraft, date: LocalDate): List<SideSuggestion> {
        val session = draft.session(date) ?: return emptyList()
        val sides = session.sides.mapTo(HashSet()) { it.id }
        return SideSuggester.suggest(withDraft(draft), session.main.recipe.id, date, MealType.DINNER, session.portions)
            .orEmpty()
            .filter { it.recipe.id !in sides }
    }

    fun addSide(draft: WeekDraft, date: LocalDate, recipeId: Long): DraftEditResult {
        val session = draft.session(date) ?: return DraftEditResult.NoSession(date)
        val side = draft.kitchen.recipe(recipeId)?.takeIf { it.type == RecipeType.SIDE }
            ?: return DraftEditResult.NotASide(recipeId)
        if (session.sides.any { it.id == recipeId }) return DraftEditResult.Updated(draft)
        return DraftEditResult.Updated(refresh(draft.replace(session.copy(sides = session.sides + side))))
    }

    fun removeSide(draft: WeekDraft, date: LocalDate, recipeId: Long): DraftEditResult {
        val session = draft.session(date) ?: return DraftEditResult.NoSession(date)
        if (session.sides.none { it.id == recipeId }) return DraftEditResult.Updated(draft)
        return DraftEditResult.Updated(refresh(draft.replace(session.copy(sides = session.sides.filter { it.id != recipeId }))))
    }

    fun assignLeftovers(draft: WeekDraft, date: LocalDate, slots: List<LeftoverAssignment>): DraftLeftoversResult {
        require(slots.isNotEmpty()) { "no slots to assign" }
        require(slots.map { it.slot }.distinct().size == slots.size) { "a slot is assigned twice: $slots" }
        require(slots.all { it.portions == null || it.portions > 0 }) { "portions must be positive: $slots" }
        val session = draft.session(date) ?: return DraftLeftoversResult.NoSession(date)
        val kitchen = draft.kitchen
        val requested = slots.sortedWith(compareBy(SLOT_REF_ORDER) { it.slot })

        val taken = draftSlots(draft, except = null) +
            kitchen.planSlots.map { SlotRef(it.date, it.mealType) } +
            draft.cookDinners.map { SlotRef(it, MealType.DINNER) }
        requested.firstOrNull { it.slot in taken }?.let { return DraftLeftoversResult.SlotTaken(it.slot) }
        val cook = SlotRef(date, MealType.DINNER)
        requested.firstOrNull { it.slot.date.isBefore(kitchen.today) || SLOT_REF_ORDER.compare(it.slot, cook) <= 0 }
            ?.let { return DraftLeftoversResult.NotAfterCook(it.slot) }
        val source = leftoverSource(kitchen, session)
        val lastDate = leftoverLastDate(kitchen, session)
        requested.firstOrNull { it.slot.date.isAfter(lastDate) }
            ?.let { return DraftLeftoversResult.PastUseBy(it.slot, lastDate) }

        val sources = listOf(source)
        var claims = LeftoverCoverage.covered(sources, session.leftovers.map { LeftoverClaim(it.ref(), it.portions) })
        val added = requested.map { request ->
            val claim = LeftoverClaim(request.slot, request.portions ?: kitchen.portionsFor(request.slot.date, request.slot.mealType))
            if (LeftoverCoverage.uncovered(sources, claims + claim).isNotEmpty()) {
                return DraftLeftoversResult.NotEnoughPortions(request.slot, LeftoverCoverage.available(sources, claims, request.slot))
            }
            claims = claims + claim
            LeftoverSlot(claim.slot.date, claim.slot.mealType, claim.portions)
        }
        val leftovers = (session.leftovers + added).sortedWith(compareBy(SLOT_REF_ORDER) { it.ref() })
        return DraftLeftoversResult.Assigned(refresh(draft.replace(session.copy(leftovers = leftovers))))
    }

    fun unassignLeftovers(draft: WeekDraft, slot: SlotRef): DraftEditResult {
        val session = draft.sessions.firstOrNull { s -> s.leftovers.any { it.ref() == slot } }
            ?: return DraftEditResult.NoLeftovers(slot)
        return DraftEditResult.Updated(refresh(draft.replace(session.copy(leftovers = session.leftovers.filter { it.ref() != slot }))))
    }

    /**
     * Re-plans the unlocked sessions: locked ones go to the planner as fixed sessions, with their
     * sides and leftovers; the unlocked ones' mains join [WeekDraft.avoid].
     */
    fun regenerate(draft: WeekDraft): WeekDraft {
        val (locked, unlocked) = draft.sessions.partition { it.locked }
        val fixed = locked.map { it.main.toFixed(it.date, it.sides.map { side -> side.id }).copy(leftovers = it.leftovers) }
        val avoid = draft.avoid + unlocked.map { it.main.recipe.id }
        val proposal = WeekPlanner.propose(draft.kitchen, WeekPlanRequest(draft.dates, draft.cookDinners, fixed, avoid))
        return fromProposal(draft.kitchen, draft.dates, draft.cookDinners, proposal, previous = locked, avoid = avoid)
    }

    /** The draft's sessions as meals to add to the plan, by date. */
    fun meals(draft: WeekDraft): List<ProposedMeal> = draft.sessions.map { session ->
        ProposedMeal(
            date = session.date,
            mealType = MealType.DINNER,
            portions = session.portions,
            dishes = listOf(ProposedDish(session.main.recipe.id, DishRole.MAIN)) +
                session.sides.map { ProposedDish(it.id, DishRole.SIDE) },
            leftovers = session.leftovers,
        )
    }

    /**
     * Works out what follows from the sessions: each main's and option's variety clashes against
     * the plan with the whole draft added, the unassigned portions, the gaps and the summary.
     */
    fun refresh(draft: WeekDraft): WeekDraft {
        val plan = withDraft(draft)
        val kitchen = draft.kitchen
        val sessions = draft.sessions.map { session ->
            fun SessionCandidate.rechecked() = copy(clashes = WeekPlanner.clashes(plan, session.date, recipe))
            val eatenNow = kitchen.portionsFor(session.date, MealType.DINNER)
            session.copy(
                main = session.main.rechecked(),
                options = session.options.map { it.rechecked() },
                unassignedPortions = (session.portions - eatenNow - session.leftovers.sumOf { it.portions }).coerceAtLeast(0),
            )
        }
        val filled = plan.planSlots.mapTo(HashSet()) { SlotRef(it.date, it.mealType) }
        val gaps = draft.dates.filter { !it.isBefore(kitchen.today) }.sorted()
            .flatMap { day -> MealType.entries.map { SlotRef(day, it) } }
            .filter { it !in filled }
        return draft.copy(
            sessions = sessions,
            gaps = gaps,
            summary = DraftSummarizer.summarize(kitchen, draft.dates, meals(draft)),
        )
    }

    private fun fromProposal(
        kitchen: KitchenSnapshot,
        dates: Set<LocalDate>,
        cookDinners: Set<LocalDate>,
        proposal: WeekProposal,
        previous: List<DraftSession>,
        avoid: Set<Long>,
    ): WeekDraft {
        val sessions = proposal.sessions.mapNotNull { proposed ->
            val pick = proposed.pick ?: return@mapNotNull null
            when (proposed.status) {
                SessionStatus.PROPOSED ->
                    DraftSession(proposed.date, pick, listOf(pick) + proposed.alternatives, leftovers = pick.leftovers.slots)
                SessionStatus.FIXED -> previous.single { it.date == proposed.date }.copy(main = pick)
                SessionStatus.KEPT, SessionStatus.NO_CANDIDATE -> null
            }
        }
        val draft = WeekDraft(
            kitchen = kitchen,
            dates = dates,
            cookDinners = cookDinners,
            sessions = sessions,
            kept = proposal.sessions.filter { it.status == SessionStatus.KEPT }.map { it.date },
            noCandidate = proposal.sessions.filter { it.status == SessionStatus.NO_CANDIDATE }.map { it.date },
            gaps = emptyList(),
            summary = DraftSummarizer.summarize(kitchen, dates, emptyList<ProposedMeal>()),
            avoid = avoid,
        )
        return refresh(draft)
    }

    /** The snapshot with every draft session added to the plan. */
    private fun withDraft(draft: WeekDraft): KitchenSnapshot =
        meals(draft).fold(draft.kitchen) { kitchen, meal -> kitchen.withProposedMeal(meal).kitchen }

    /** The slots the draft's sessions fill, cook dinners and leftovers, but [except]'s. */
    private fun draftSlots(draft: WeekDraft, except: DraftSession?): Set<SlotRef> =
        draft.sessions.filter { it.date != except?.date }.flatMapTo(HashSet()) { session ->
            listOf(SlotRef(session.date, MealType.DINNER)) + session.leftovers.map { it.ref() }
        }

    /**
     * The session's leftovers as one source: [leftoverPortions] of them, good until
     * [leftoverLastDate], as [com.asmahood.sous.data.plan.PlanRepository] counts a planned meal's.
     */
    private fun leftoverSource(kitchen: KitchenSnapshot, session: DraftSession): LeftoverSource = LeftoverSource(
        portions = leftoverPortions(kitchen, session).toDouble(),
        lastDate = leftoverLastDate(kitchen, session),
    )

    /** The session's leftover portions: its portions less what its dinner eats. */
    fun leftoverPortions(kitchen: KitchenSnapshot, session: DraftSession): Int =
        session.portions - kitchen.portionsFor(session.date, MealType.DINNER)

    /**
     * The last date the session's leftovers are good: the lowest "leftovers keep" days of its main
     * and sides (the default when none sets it) or max leftover days after cooking, whichever is
     * sooner.
     */
    fun leftoverLastDate(kitchen: KitchenSnapshot, session: DraftSession): LocalDate {
        val keepDays = (listOf(session.main.recipe) + session.sides).mapNotNull { it.leftoversKeepDays }.minOrNull()
            ?: RecipeDefaults.LEFTOVERS_KEEP_DAYS
        val limit = session.date.plusDays(kitchen.settings.maxLeftoverDays.toLong())
        return minOf(session.date.plusDays(keepDays.toLong()), limit)
    }

    private fun WeekDraft.replace(session: DraftSession): WeekDraft =
        copy(sessions = sessions.map { if (it.date == session.date) session else it })

    private fun LeftoverSlot.ref() = SlotRef(date, mealType)
}
