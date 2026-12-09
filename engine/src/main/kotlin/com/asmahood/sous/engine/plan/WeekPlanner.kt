package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.score.ScoredRecipe
import com.asmahood.sous.engine.score.Scorer
import com.asmahood.sous.engine.score.ScoringWeights
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.LocalDate

/** A lunch or dinner on [date]. */
data class SlotRef(val date: LocalDate, val mealType: MealType)

/**
 * What to plan (#37 AC1): the [dates] to plan, the dinners on them I can cook
 * ([cookDinners]), [fixed] sessions to keep as they are (locked, #37 AC6), and
 * recipes to [avoid] proposing (shown before, on Regenerate): they rank after
 * every other candidate that fits the variety rule as well, but aren't removed.
 */
data class WeekPlanRequest(
    val dates: Set<LocalDate>,
    val cookDinners: Set<LocalDate>,
    val fixed: List<FixedSession> = emptyList(),
    val avoid: Set<Long> = emptySet(),
) {
    init {
        require(cookDinners.all { it in dates }) { "cook dinners must be planned days: ${cookDinners - dates}" }
        require(fixed.all { it.date in cookDinners }) { "fixed sessions must be on cook dinners" }
        require(fixed.map { it.date }.toSet().size == fixed.size) { "one fixed session per cook dinner" }
    }

    /**
     * The request to Regenerate [previous] (#37 AC6): its PROPOSED sessions on
     * [locked] dates are kept as [FixedSession]s, as are this request's fixed
     * sessions; the picks of the other PROPOSED sessions join [avoid], so the
     * new proposal tries other recipes. [avoid] builds up over repeated
     * regenerations. KEPT sessions stay kept: they're on the plan.
     */
    fun regenerating(previous: WeekProposal, locked: Set<LocalDate>): WeekPlanRequest {
        val proposed = previous.sessions.filter { it.status == SessionStatus.PROPOSED && it.date in cookDinners }
        val (keep, redo) = proposed.partition { it.date in locked }
        return copy(
            fixed = fixed + keep.map { it.pick!!.toFixed(it.date) },
            avoid = avoid + redo.map { it.pick!!.recipe.id },
        )
    }
}

/**
 * A session kept as is: [recipeId] cooked for dinner on [date] for [portions],
 * with its [leftovers] and [sides] (recipe ids), which reserve their stock too.
 */
data class FixedSession(
    val date: LocalDate,
    val recipeId: Long,
    val portions: Int,
    val leftovers: List<LeftoverSlot>,
    val sides: List<Long> = emptyList(),
)

/** How a cook dinner's session came about. */
enum class SessionStatus {
    /** The planner picked a main: the first candidate. */
    PROPOSED,

    /** Kept from the request's fixed sessions; its only candidate is that session. */
    FIXED,

    /** The dinner slot was already planned or skipped: kept, nothing proposed (#37 AC8). */
    KEPT,

    /** There are no mains to propose. */
    NO_CANDIDATE,
}

/**
 * A main for a session: [scored] (matched at [portions] and scored with the
 * planner's weights), the [portions] to cook (the dinner plus the slots its
 * leftovers cover) and the [leftovers] fill.
 */
data class SessionCandidate(
    val scored: ScoredRecipe,
    val portions: Int,
    val leftovers: LeftoverFill,
    /** How it repeats its neighbouring cook days (#37 AC5); empty when it fits the variety rule. */
    val clashes: List<VarietyClash> = emptyList(),
) {
    val recipe: Recipe get() = scored.match.recipe.recipe

    /** This candidate kept as is for dinner on [date], with [sides]: to lock it, or to swap it in. */
    fun toFixed(date: LocalDate, sides: List<Long> = emptyList()): FixedSession =
        FixedSession(date, recipe.id, portions, leftovers.slots, sides)
}

/**
 * The session for the cook dinner on [date]: its [candidates], best first, and
 * for a PROPOSED session the [alternatives] to swap in (#37 AC6).
 */
data class SessionProposal(
    val date: LocalDate,
    val status: SessionStatus,
    val candidates: List<SessionCandidate>,
    val alternatives: List<SessionCandidate> = emptyList(),
) {
    /** The session's main: the best candidate, unless [SessionStatus.KEPT] or there is none. */
    val pick: SessionCandidate? get() = candidates.firstOrNull()

    /** How the pick repeats its neighbouring cook days: only when no candidate fit the variety rule. */
    val clashes: List<VarietyClash> get() = pick?.clashes.orEmpty()
}

/**
 * The proposal: a session per cook dinner in date order, and the [gaps], the
 * empty lunches and dinners from today on that nothing covers.
 */
data class WeekProposal(
    val sessions: List<SessionProposal>,
    val gaps: List<SlotRef>,
)

/**
 * Proposes a cook session for each cook dinner (#37 AC2-AC4, AC8).
 *
 * Slots already on the plan are kept and never overwritten; their meals keep
 * reserving stock. [WeekPlanRequest.fixed] sessions are added first, like
 * planned meals. Then each other cook dinner, in date order:
 * - Its window is the empty lunches and dinners after it and before the next
 *   cook dinner, on the planned days, from today on, within
 *   [com.asmahood.sous.engine.snapshot.KitchenSettings.maxLeftoverDays].
 * - Every main is a candidate. It covers the window slots its leftovers keep
 *   for ([Recipe.leftoversKeepDays]; null: the window), and cooks the dinner's
 *   portions plus theirs. It's matched and scored against the stock as it will
 *   stand that day: what the plan (earlier sessions included) hasn't reserved
 *   and is still good on that day. Ranked with [Scorer.rank].
 * - Each candidate's leftovers are filled into the window by
 *   [LeftoverAllocator.suggestFill].
 * - Variety (AC5): each candidate's clashes with its neighbouring cook days on
 *   the plan so far are found by the variety rule (see [VarietyClash]): the
 *   cook day before (planned meals, fixed sessions and earlier sessions) and
 *   the one after if it's already on the plan. Candidates that fit come first,
 *   then those that clash; within each, recipes not in
 *   [WeekPlanRequest.avoid] come first; otherwise the [Scorer.rank] order is
 *   kept. So when nothing fits, the best clashing candidate is the pick and
 *   its clashes are reported.
 * - The pick joins the plan before the next session is planned, so its stock
 *   and slots are taken, and the next session varies from it.
 *
 * So stock an earlier session uses isn't counted for a later one (AC3), and
 * expiring stock goes to the earliest session that can use it and isn't counted
 * after its use-by (AC4).
 *
 * Once every session is planned, each PROPOSED session gets up to
 * [MAX_ALTERNATIVES] alternatives (AC6): the candidates after its pick, in
 * order, with their clashes against the finished plan, so against the next
 * session's pick too. When the pick fits the variety rule, only alternatives
 * that also fit are offered; when it doesn't, nothing fits, and the next best
 * are offered with their clashes. Alternatives are matched against the stock
 * left by the earlier sessions; swapping one in doesn't re-plan later ones.
 *
 * Nothing reads the clock and nothing is random: the same inputs give the same
 * proposal.
 */
object WeekPlanner {

    /** The most alternatives a session offers. */
    const val MAX_ALTERNATIVES = 5

    fun propose(
        kitchen: KitchenSnapshot,
        request: WeekPlanRequest,
        weights: ScoringWeights = ScoringWeights.PLANNER,
    ): WeekProposal {
        require(request.cookDinners.none { it.isBefore(kitchen.today) }) { "cook dinners must be from today on" }
        val onPlan = kitchen.planSlots.mapTo(HashSet()) { SlotRef(it.date, it.mealType) }
        val kept = request.cookDinners.filterTo(HashSet()) { SlotRef(it, MealType.DINNER) in onPlan }
        require(request.fixed.none { it.date in kept }) { "a fixed session's dinner is already on the plan" }

        val variety = Variety(kitchen)
        var working = kitchen
        val fixedMeals = mutableMapOf<LocalDate, Long>()
        for (fixed in request.fixed.sortedBy { it.date }) {
            val proposed = ProposedMeal(
                date = fixed.date,
                mealType = MealType.DINNER,
                portions = fixed.portions,
                dishes = listOf(ProposedDish(fixed.recipeId, DishRole.MAIN)) +
                    fixed.sides.map { ProposedDish(it, DishRole.SIDE) },
                leftovers = fixed.leftovers,
            )
            val added = working.withProposedMeal(proposed)
            working = added.kitchen
            fixedMeals[fixed.date] = added.mealId
        }

        val sessions = mutableListOf<SessionProposal>()
        val cookDinners = request.cookDinners.sorted()
        for ((index, date) in cookDinners.withIndex()) {
            if (date in kept) {
                sessions += SessionProposal(date, SessionStatus.KEPT, emptyList())
                continue
            }
            val day = DayView.of(working, date)
            val fixedMealId = fixedMeals[date]
            if (fixedMealId != null) {
                val fixed = request.fixed.first { it.date == date }
                val candidate = fixedCandidate(day, fixed, fixedMealId, weights)
                val clashes = variety.around(working, date).clashesOf(candidate.recipe)
                sessions += SessionProposal(date, SessionStatus.FIXED, listOf(candidate.copy(clashes = clashes)))
                continue
            }
            val window = window(working, request.dates, date, cookDinners.getOrNull(index + 1))
            val mains = working.recipes.filter { it.type == RecipeType.MAIN }.sortedBy { it.id }
            val ranked = Scorer.rank(mains.map { candidate(day, it, window, weights) })
            val neighbours = variety.around(working, date)
            val candidates = ranked
                .map { candidateOf(day, it, window).let { c -> c.copy(clashes = neighbours.clashesOf(c.recipe)) } }
                .sortedWith(compareBy({ it.clashes.isNotEmpty() }, { it.recipe.id in request.avoid }))
            val pick = candidates.firstOrNull()
            if (pick == null) {
                sessions += SessionProposal(date, SessionStatus.NO_CANDIDATE, emptyList())
                continue
            }
            working = working.withProposedMeal(
                ProposedMeal(
                    date = date,
                    mealType = MealType.DINNER,
                    portions = pick.portions,
                    dishes = listOf(ProposedDish(pick.recipe.id, DishRole.MAIN)),
                    leftovers = pick.leftovers.slots,
                ),
            ).kitchen
            sessions += SessionProposal(date, SessionStatus.PROPOSED, candidates)
        }
        val final = working
        val withAlternatives = sessions.map { session ->
            if (session.status != SessionStatus.PROPOSED) return@map session
            session.copy(alternatives = alternatives(session, variety.around(final, session.date)))
        }
        return WeekProposal(withAlternatives, gaps(working, request.dates))
    }

    /**
     * How [recipe] as the main cooked for dinner on [date] repeats the mains on
     * its neighbouring cook days on [plan]'s plan (#37 AC5), by the variety rule
     * the planner uses (see [VarietyClash]): to refresh a draft's warnings after
     * an edit, with the draft's meals added to [plan] ([withProposedMeal]).
     * Meals cooked on [date] itself never count. Empty when it fits.
     */
    fun clashes(plan: KitchenSnapshot, date: LocalDate, recipe: Recipe): List<VarietyClash> =
        Variety(plan).around(plan, date).clashesOf(recipe)

    /** The [session]'s next-best candidates after its pick, with their clashes with its final [neighbours]. */
    private fun alternatives(session: SessionProposal, neighbours: Variety.Neighbours): List<SessionCandidate> {
        val pickFits = session.clashes.isEmpty()
        return session.candidates.asSequence()
            .drop(1)
            .map { it.copy(clashes = neighbours.clashesOf(it.recipe)) }
            .filter { !pickFits || it.clashes.isEmpty() }
            .take(MAX_ALTERNATIVES)
            .toList()
    }

    /** The kitchen and plan simulation as they will stand on [date], for matching and scoring. */
    private class DayView(
        val plan: KitchenSnapshot,
        val kitchen: KitchenSnapshot,
        val simulation: PlanSimulation,
        val date: LocalDate,
    ) {
        companion object {
            /**
             * [plan] simulated, then narrowed to [date]: ingredient batches past
             * their use-by that day are dropped, and availability is what's
             * unreserved and still good that day.
             */
            fun of(plan: KitchenSnapshot, date: LocalDate): DayView {
                val simulation = PlanSimulator.simulate(plan)
                val kitchen = plan.copy(
                    inventory = plan.inventory.filter { item ->
                        item.kind != InventoryKind.INGREDIENT || item.useBy?.isBefore(date) != true
                    },
                )
                val available = PlanSimulator.availableOn(plan, simulation, date)
                return DayView(plan, kitchen, simulation.copy(available = available), date)
            }
        }
    }

    /** [recipe] matched and scored for dinner on the day, sized to the window slots its leftovers keep for. */
    private fun candidate(day: DayView, recipe: Recipe, window: List<SlotRef>, weights: ScoringWeights): ScoredRecipe {
        val covered = covered(day.date, recipe, window)
        val portions = day.plan.portionsFor(day.date, MealType.DINNER) +
            covered.sumOf { day.plan.portionsFor(it.date, it.mealType) }
        val match = Matcher.match(day.kitchen, day.simulation, recipe.id, portions)!!
        val score = Scorer.score(match, day.kitchen, day.simulation, day.date, MealType.DINNER, weights)
        return ScoredRecipe(match, score)
    }

    private fun candidateOf(day: DayView, scored: ScoredRecipe, window: List<SlotRef>): SessionCandidate {
        val recipe = scored.match.recipe.recipe
        val portions = scored.match.recipe.portions
        val eligible = window.toSet()
        val fill = LeftoverAllocator.suggestFill(
            kitchen = day.plan,
            cookDate = day.date,
            cookMealType = MealType.DINNER,
            portions = portions - day.plan.portionsFor(day.date, MealType.DINNER),
            useBy = recipe.leftoversKeepDays?.let { day.date.plusDays(it.toLong()) },
            eligible = { date, mealType -> SlotRef(date, mealType) in eligible },
        )
        return SessionCandidate(scored, portions, fill)
    }

    /** A fixed session (already on [DayView.plan] as meal [mealId]) as its one candidate. */
    private fun fixedCandidate(day: DayView, fixed: FixedSession, mealId: Long, weights: ScoringWeights): SessionCandidate {
        val match = Matcher.match(day.kitchen, day.simulation, fixed.recipeId, fixed.portions, forMealId = mealId)!!
        val score = Scorer.score(match, day.kitchen, day.simulation, day.date, MealType.DINNER, weights)
        val eatenNow = day.plan.portionsFor(day.date, MealType.DINNER)
        val unassigned = (fixed.portions - eatenNow - fixed.leftovers.sumOf { it.portions }).coerceAtLeast(0)
        return SessionCandidate(ScoredRecipe(match, score), fixed.portions, LeftoverFill(fixed.leftovers, unassigned))
    }

    /**
     * The empty lunches and dinners after dinner on [date] and before dinner on
     * [next] (the next cook dinner, if any), on [dates], from today on and
     * within the max leftover days, in time order.
     */
    private fun window(plan: KitchenSnapshot, dates: Set<LocalDate>, date: LocalDate, next: LocalDate?): List<SlotRef> {
        val onPlan = plan.planSlots.mapTo(HashSet()) { SlotRef(it.date, it.mealType) }
        val last = date.plusDays(plan.settings.maxLeftoverDays.toLong()).let { max ->
            if (next != null && next.isBefore(max)) next else max
        }
        return generateSequence(date.plusDays(1)) { it.plusDays(1) }
            .takeWhile { !it.isAfter(last) }
            .flatMap { day -> MealType.entries.map { SlotRef(day, it) } }
            .filter { it.date in dates && !it.date.isBefore(plan.today) && it !in onPlan }
            .filter { next == null || it != SlotRef(next, MealType.DINNER) }
            .toList()
    }

    /** The [window] slots the recipe's leftovers keep for after cooking on [date]. */
    private fun covered(date: LocalDate, recipe: Recipe, window: List<SlotRef>): List<SlotRef> {
        val keepDays = recipe.leftoversKeepDays ?: return window
        val last = date.plusDays(keepDays.toLong())
        return window.filter { !it.date.isAfter(last) }
    }

    /** The empty lunches and dinners on [dates] from today on, in time order. */
    private fun gaps(plan: KitchenSnapshot, dates: Set<LocalDate>): List<SlotRef> {
        val onPlan = plan.planSlots.mapTo(HashSet()) { SlotRef(it.date, it.mealType) }
        return dates.filter { !it.isBefore(plan.today) }.sorted()
            .flatMap { day -> MealType.entries.map { SlotRef(day, it) } }
            .filter { it !in onPlan }
    }
}
