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
)

/** What cook mode walks through: one tab per dish, which the user switches between (#47 AC5). */
data class CookSession(val tabs: List<CookTab>)

/**
 * One dish's tab: the main, with its rub or marinade's steps first, or a side. A rub or
 * marinade cooked without a main has a tab of its own.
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
     * The recipe the step comes from: the tab's own, or its rub or marinade's. A step whose
     * recipe isn't the tab's is the rub or marinade's.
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

    /** Use the made-ahead batch of rub or marinade [recipeId], in place of its steps. */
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
 * The main's tab holds its rub or marinade's steps (every [DishRole.SEASONING] dish, in the order
 * given) and then its own. A seasoning in `madeAheadSeasoningIds` is one [CookStep.UseMadeAhead]
 * instead of its steps; the caller decides which with [MadeAhead.batchFor]. A dish without steps
 * is one [CookStep.NoSteps]. Without a main, each seasoning has a tab of its own, before the sides.
 */
object CookSessionPlanner {

    /**
     * The session for [dishes]. A `marinadeWontFit` caveat (from the meal's match) goes on the
     * first step of the first seasoning, made ahead or not, since the main still has to sit in
     * it; it is dropped when there is no seasoning.
     */
    fun plan(
        dishes: List<CookSessionDish>,
        madeAheadSeasoningIds: Set<Long>,
        marinadeWontFit: TonightCaveat.MarinadeWontFit? = null,
    ): CookSession {
        val mains = dishes.filter { it.role == DishRole.MAIN }
        require(mains.size <= 1) { "A meal has one main, got ${mains.size}" }
        val main = mains.singleOrNull()
        val seasonings = dishes.filter { it.role == DishRole.SEASONING }
        val seasoningSteps = seasonings.mapIndexed { i, seasoning ->
            val steps = stepsOf(seasoning, madeAhead = seasoning.recipeId in madeAheadSeasoningIds)
            if (i == 0 && marinadeWontFit != null) {
                listOf(withCaveat(steps.first(), marinadeWontFit)) + steps.drop(1)
            } else {
                steps
            }
        }
        val leading = if (main != null) {
            listOf(tab(main, seasoningSteps.flatten() + stepsOf(main, madeAhead = false)))
        } else {
            seasonings.zip(seasoningSteps) { seasoning, steps -> tab(seasoning, steps) }
        }
        val sides = dishes.filter { it.role == DishRole.SIDE }.map { tab(it, stepsOf(it, madeAhead = false)) }
        return CookSession(leading + sides)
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
