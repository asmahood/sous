package com.asmahood.sous.ui.suggest

import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.engine.score.Reason
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.plan.PlanFixture
import com.asmahood.sous.ui.plan.TODAY
import com.asmahood.sous.ui.today.ingredient
import com.asmahood.sous.ui.today.recipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Engine reasons made ready for chips (#32). */
@RunWith(SousJUnitRunner::class)
class ReasonUiTest {

    private val kitchen = PlanFixture().kitchen(recipes = listOf(recipe(100, "Chicken curry")))

    @Test
    fun `every kind maps over in order, use-by labelled from today`() {
        // Quick is left out here: it never shows beside an over-time drawback (see below).
        val thighs = ingredient(1, "Chicken thighs")
        val reasons = listOf(
            Reason.Positive.UsesSoon(thighs, TODAY.plusDays(1), 30.0),
            Reason.Positive.NotMadeIn(3, 10.0),
            Reason.Positive.CoversDays(6, 3, 8.0),
            Reason.Positive.RatedUp(5.0),
            Reason.Positive.NeverTried(2.0),
            Reason.Positive.HighIn(Nutrient.FIBRE, 10.0),
            Reason.Drawback.MadeRecently(4, -20.0),
            Reason.Drawback.OverTime(90, -25.0),
            Reason.Drawback.ThawNeeded(-20.0),
            Reason.Drawback.MarinadeWontFit(-15.0),
            Reason.Drawback.HighInCaution(Nutrient.SODIUM, -10.0),
        )

        val ui = reasons.toReasonUi(kitchen, TODAY)

        assertEquals(
            listOf(
                ReasonUi.UsesSoon("chicken thighs", UseByLabel.of(TODAY.plusDays(1), TODAY)),
                ReasonUi.NotMadeIn(3),
                ReasonUi.CoversDays(6, 3),
                ReasonUi.RatedUp,
                ReasonUi.NeverTried,
                ReasonUi.HighIn(NutritionBadge.HIGH_FIBRE),
                ReasonUi.MadeRecently(4),
                ReasonUi.OverTime(90, weekend = false),
                ReasonUi.ThawNeeded,
                ReasonUi.MarinadeWontFit,
                ReasonUi.HighInCaution(NutritionBadge.CAUTION_SODIUM),
            ),
            ui,
        )
        assertEquals(UseByLabel.Kind.TOMORROW, (ui.first() as ReasonUi.UsesSoon).useBy!!.kind)
        assertEquals(listOf(false, false, false, false, false, false, true, true, true, true, true), ui.map { it.drawback })
    }

    @Test
    fun `over time on a weekend day says so`() {
        // The fixture's today is a Tuesday; Saturday is a weekend day by default.
        val saturday = TODAY.plusDays(4)
        val weeknight = listOf(Reason.Drawback.OverTime(90, -25.0)).toReasonUi(kitchen, TODAY).single() as ReasonUi.OverTime
        val weekend = listOf(Reason.Drawback.OverTime(90, -25.0)).toReasonUi(kitchen, saturday).single() as ReasonUi.OverTime

        assertFalse(weeknight.weekend)
        assertTrue(weekend.weekend)
    }

    @Test
    fun `made recently counts to today, not to a later slot`() {
        // Cooked 2 days before today; scored for a slot 3 days out, the engine says 5 days.
        val ui = listOf(Reason.Drawback.MadeRecently(5, -20.0)).toReasonUi(kitchen, TODAY.plusDays(3))

        assertEquals(listOf<ReasonUi>(ReasonUi.MadeRecently(2)), ui)
    }

    @Test
    fun `no quick chip beside an over-time drawback, nor for no time at all`() {
        val overLimit = listOf(Reason.Positive.Quick(25), Reason.Drawback.OverTime(25, -25.0)).toReasonUi(kitchen, TODAY)
        val noTime = listOf(Reason.Positive.Quick(0)).toReasonUi(kitchen, TODAY)

        assertEquals(listOf<ReasonUi>(ReasonUi.OverTime(25, weekend = false)), overLimit)
        assertEquals(emptyList<ReasonUi>(), noTime)
    }

    @Test
    fun `a slot that has passed has no reasons`() {
        assertNull(suggestionReasons(kitchen, 100, TODAY.minusDays(1), DINNER))
    }

    @Test
    fun `a recipe the kitchen doesn't have has no reasons`() {
        assertNull(suggestionReasons(kitchen, 999, TODAY.plusDays(2), DINNER))
    }

    @Test
    fun `a recipe suggested for another day is scored for that day`() {
        val reasons = suggestionReasons(kitchen, 100, TODAY.plusDays(2), DINNER)!!

        assertTrue(reasons.all.any { it is Reason.Positive.NeverTried })
    }
}
