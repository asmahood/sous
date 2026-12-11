package com.asmahood.sous.ui.today

import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.score.FactorScore
import com.asmahood.sous.engine.score.Score
import com.asmahood.sous.engine.score.ScoreFactor
import com.asmahood.sous.ui.suggest.ReasonUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A suggestion card's reason chips (#32 AC1-AC2, #29 AC2). */
class TodayCardReasonsTest {

    private fun scored(recipe: Recipe, vararg points: Pair<ScoreFactor, Double>) =
        suggestion(recipe).copy(score = Score(points.sumOf { it.second }, points.map { FactorScore(it.first, it.second) }, emptyList()))

    private fun loaded(vararg scored: com.asmahood.sous.engine.score.ScoredRecipe) =
        kitchenState(scored.toList()).toTodayUiState(RecipeTypeFilter.ALL, emptySet()) as TodayUiState.Loaded

    @Test
    fun `a card shows its three strongest positives and its significant drawbacks, but not thaw or marinade`() {
        val slow = recipe(10, "Slow roast", prepMinutes = 20, cookMinutes = 70)
        val state = loaded(
            scored(
                slow,
                ScoreFactor.NEVER_COOKED to 5.0,
                ScoreFactor.RATING to 12.0,
                ScoreFactor.BATCH_FRIENDLY to 8.0,
                ScoreFactor.OVER_TIME to -25.0,
                ScoreFactor.THAW to -20.0,
                ScoreFactor.MARINADE to -15.0,
            ),
        )

        val card = state.sections.first { it.bucket == Bucket.READY }.cards.single()

        // Today in the fixture is a Wednesday: a weeknight.
        assertEquals(
            listOf(ReasonUi.RatedUp, ReasonUi.CoversDays(2, 1), ReasonUi.NeverTried, ReasonUi.OverTime(90, weekend = false)),
            card.reasons,
        )
        // The over-time chip says the time, so the details line doesn't.
        assertTrue(card.timeInReasons)
    }

    @Test
    fun `a minor drawback stays off the card`() {
        val card = loaded(scored(recipe(10, "Pasta"), ScoreFactor.NEVER_COOKED to 5.0, ScoreFactor.RECENTLY_COOKED to -5.0))
            .sections.first().cards.single()

        assertEquals(listOf<ReasonUi>(ReasonUi.NeverTried), card.reasons)
    }

    @Test
    fun `a quick recipe's time is a chip`() {
        val card = loaded(scored(recipe(10, "Omelette", prepMinutes = 5, cookMinutes = 10))).sections.first().cards.single()

        assertEquals(listOf<ReasonUi>(ReasonUi.Quick(15)), card.reasons)
        assertTrue(card.timeInReasons)
    }

    @Test
    fun `the cards are suggested for today's dinner, which opens their recipe with why`() {
        val state = loaded(scored(recipe(10, "Pasta")))

        assertEquals(SlotRef(state.slot!!.date, MealType.DINNER), state.slot)
        assertEquals(kitchenState(emptyList()).snapshot.today, state.slot!!.date)
    }
}
