package com.asmahood.sous.engine.cook

import com.asmahood.sous.engine.match.MadeAhead
import com.asmahood.sous.engine.match.TonightCaveat
import com.asmahood.sous.engine.model.DishRole

/** A dish of the meal being cooked, with its steps in order. */
data class CookSessionDish(
    val recipeId: Long,
    val name: String,
    val role: DishRole,
    /** The recipe's steps, one string each, as the recipe lists them. */
    val steps: List<String>,
    /**
     * For a [DishRole.SEASONING] dish, the recipe id of the side it goes with (#364); null for the
     * main's (or with no main, its own tab), and for other roles.
     */
    val forRecipeId: Long? = null,
)

/** What cook mode walks through: one tab per dish, which the user switches between (#47 AC5). */
data class CookSession(val tabs: List<CookTab>)

/**
 * One dish's tab: the main or a side, each with its rub, marinade, glaze or dressing's steps
 * first. A seasoning cooked without a main or side to go with has a tab of its own.
 */
data class CookTab(
    val recipeId: Long,
    val name: String,
    val role: DishRole,
    /** Never empty: a dish without steps has [CookStep.NoSteps]. */
    val steps: List<CookStep>,
)

/** One screen of cook mode. The UI words each kind; the engine has no strings. */
sealed interface CookStep {

    /**
     * The recipe the step comes from: the tab's own, or its seasoning's. A step whose recipe isn't
     * the tab's is the seasoning's.
     */
    val recipeId: Long

    /**
     * Set on the marinade's first step when its minimum marinating time won't fit before the
     * meal; null on every other step.
     */
    val marinadeWontFit: TonightCaveat.MarinadeWontFit?

    /** A step of the recipe, with the [durations] its text mentions (from [StepDurations]). */
    data class Text(
        override val recipeId: Long,
        val text: String,
        val durations: List<StepDuration>,
        override val marinadeWontFit: TonightCaveat.MarinadeWontFit? = null,
    ) : CookStep

    /** Use the made-ahead batch of seasoning [recipeId], in place of its steps. */
    data class UseMadeAhead(
        override val recipeId: Long,
        override val marinadeWontFit: TonightCaveat.MarinadeWontFit? = null,
    ) : CookStep

    /** Recipe [recipeId] has no steps. */
    data class NoSteps(
        override val recipeId: Long,
        override val marinadeWontFit: TonightCaveat.MarinadeWontFit? = null,
    ) : CookStep
}

/**
 * Orders a cook session (#47 AC5): the main's tab first, then each side's in the order given.
 *
 * Each [DishRole.SEASONING] dish's steps go first in the tab of the dish it goes with, in the
 * order given: the side its [CookSessionDish.forRecipeId] names (#364), else the main. A seasoning
 * in `madeAheadSeasoningIds` is one [CookStep.UseMadeAhead] instead of its steps; the caller
 * decides which with [MadeAhead.batchFor]. A dish without steps is one [CookStep.NoSteps].
 * Without a main, a seasoning not for a side has a tab of its own, before the sides.
 */
object CookSessionPlanner {

    /**
     * The session for [dishes]. A `marinadeWontFit` caveat (from the meal's match) goes on the
     * first step of the first seasoning not for a side (else the first seasoning), made ahead or
     * not, since the main still has to sit in it; it is dropped when there is no seasoning.
     */
    fun plan(
        dishes: List<CookSessionDish>,
        madeAheadSeasoningIds: Set<Long>,
        marinadeWontFit: TonightCaveat.MarinadeWontFit? = null,
    ): CookSession {
        val mains = dishes.filter { it.role == DishRole.MAIN }
        require(mains.size <= 1) { "A meal has one main, got ${mains.size}" }
        val main = mains.singleOrNull()
        val sides = dishes.filter { it.role == DishRole.SIDE }
        val sideIds = sides.map { it.recipeId }.toSet()
        val seasonings = dishes.filter { it.role == DishRole.SEASONING }
        val forSide = { seasoning: CookSessionDish -> seasoning.forRecipeId?.takeIf { it in sideIds } }
        val caveatOn = seasonings.firstOrNull { forSide(it) == null } ?: seasonings.firstOrNull()
        val steps = seasonings.associateWith { seasoning ->
            val steps = stepsOf(seasoning, madeAhead = seasoning.recipeId in madeAheadSeasoningIds)
            if (seasoning === caveatOn && marinadeWontFit != null) {
                listOf(withCaveat(steps.first(), marinadeWontFit)) + steps.drop(1)
            } else {
                steps
            }
        }
        val mainSeasonings = seasonings.filter { forSide(it) == null }
        val leading = if (main != null) {
            listOf(tab(main, mainSeasonings.flatMap { steps.getValue(it) } + stepsOf(main, madeAhead = false)))
        } else {
            mainSeasonings.map { tab(it, steps.getValue(it)) }
        }
        val sideTabs = sides.map { side ->
            val own = seasonings.filter { forSide(it) == side.recipeId }
            tab(side, own.flatMap { steps.getValue(it) } + stepsOf(side, madeAhead = false))
        }
        return CookSession(leading + sideTabs)
    }

    private fun stepsOf(dish: CookSessionDish, madeAhead: Boolean): List<CookStep> = when {
        madeAhead -> listOf(CookStep.UseMadeAhead(dish.recipeId))
        dish.steps.isEmpty() -> listOf(CookStep.NoSteps(dish.recipeId))
        else -> dish.steps.map { CookStep.Text(dish.recipeId, it, StepDurations.find(it)) }
    }

    private fun withCaveat(step: CookStep, caveat: TonightCaveat.MarinadeWontFit): CookStep = when (step) {
        is CookStep.Text -> step.copy(marinadeWontFit = caveat)
        is CookStep.UseMadeAhead -> step.copy(marinadeWontFit = caveat)
        is CookStep.NoSteps -> step.copy(marinadeWontFit = caveat)
    }

    private fun tab(dish: CookSessionDish, steps: List<CookStep>) = CookTab(dish.recipeId, dish.name, dish.role, steps)
}
