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
 * ([cookDinners]), and [fixed] sessions to keep as they are (locked, #37 AC6).
 */
data class WeekPlanRequest(
    val dates: Set<LocalDate>,
    val cookDinners: Set<LocalDate>,
    val fixed: List<FixedSession> = emptyList(),
) {
    init {
        require(cookDinners.all { it in dates }) { "cook dinners must be planned days: ${cookDinners - dates}" }
        require(fixed.all { it.date in cookDinners }) { "fixed sessions must be on cook dinners" }
        require(fixed.map { it.date }.toSet().size == fixed.size) { "one fixed session per cook dinner" }
    }
}

/** A session kept as is: [recipeId] cooked for dinner on [date] for [portions], with its [leftovers]. */
data class FixedSession(
    val date: LocalDate,
    val recipeId: Long,
    val portions: Int,
    val leftovers: List<LeftoverSlot>,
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
) {
    val recipe: Recipe get() = scored.match.recipe.recipe
}

/** The session for the cook dinner on [date]: its [candidates], best first. */
data class SessionProposal(
    val date: LocalDate,
    val status: SessionStatus,
    val candidates: List<SessionCandidate>,
) {
    /** The session's main: the best candidate, unless [SessionStatus.KEPT] or there is none. */
    val pick: SessionCandidate? get() = candidates.firstOrNull()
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
 *   [LeftoverAllocator.suggestFill]. The best candidate joins the plan before
 *   the next session is planned, so its stock and slots are taken.
 *
 * So stock an earlier session uses isn't counted for a later one (AC3), and
 * expiring stock goes to the earliest session that can use it and isn't counted
 * after its use-by (AC4). Nothing reads the clock and nothing is random: the
 * same inputs give the same proposal.
 */
object WeekPlanner {

    fun propose(
        kitchen: KitchenSnapshot,
        request: WeekPlanRequest,
        weights: ScoringWeights = ScoringWeights.PLANNER,
    ): WeekProposal {
        require(request.cookDinners.none { it.isBefore(kitchen.today) }) { "cook dinners must be from today on" }
        val onPlan = kitchen.planSlots.mapTo(HashSet()) { SlotRef(it.date, it.mealType) }
        val kept = request.cookDinners.filterTo(HashSet()) { SlotRef(it, MealType.DINNER) in onPlan }
        require(request.fixed.none { it.date in kept }) { "a fixed session's dinner is already on the plan" }

        var working = kitchen
        val fixedMeals = mutableMapOf<LocalDate, Long>()
        for (fixed in request.fixed.sortedBy { it.date }) {
            val proposed = ProposedMeal(
                date = fixed.date,
                mealType = MealType.DINNER,
                portions = fixed.portions,
                dishes = listOf(ProposedDish(fixed.recipeId, DishRole.MAIN)),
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
                sessions += SessionProposal(date, SessionStatus.FIXED, listOf(candidate))
                continue
            }
            val window = window(working, request.dates, date, cookDinners.getOrNull(index + 1))
            val mains = working.recipes.filter { it.type == RecipeType.MAIN }.sortedBy { it.id }
            val ranked = Scorer.rank(mains.map { candidate(day, it, window, weights) })
            val candidates = ranked.map { candidateOf(day, it, window) }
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
        return WeekProposal(sessions, gaps(working, request.dates))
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
