package com.asmahood.sous.ui.suggest

import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.score.Reason
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.ui.plan.PlanFixture
import com.asmahood.sous.ui.plan.TODAY
import com.asmahood.sous.ui.today.ingredient
import com.asmahood.sous.ui.today.recipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Engine reasons made ready for chips (#32). */
class ReasonUiTest {

    private val kitchen = PlanFixture().kitchen(recipes = listOf(recipe(100, "Chicken curry")))

    @Test
    fun `every kind maps over in order, use-by labelled from today`() {
        val thighs = ingredient(1, "Chicken thighs")
        val reasons = listOf(
            Reason.Positive.UsesSoon(thighs, TODAY.plusDays(1), 30.0),
            Reason.Positive.NotMadeIn(3, 10.0),
            Reason.Positive.Quick(25),
            Reason.Positive.CoversDays(6, 3, 8.0),
            Reason.Positive.RatedUp(5.0),
            Reason.Positive.NeverTried(2.0),
            Reason.Drawback.MadeRecently(4, -20.0),
            Reason.Drawback.OverTime(90, -25.0),
            Reason.Drawback.ThawNeeded(-20.0),
            Reason.Drawback.MarinadeWontFit(-15.0),
        )

        val ui = reasons.toReasonUi(kitchen, TODAY)

        assertEquals(
            listOf(
                ReasonUi.UsesSoon("chicken thighs", UseByLabel.of(TODAY.plusDays(1), TODAY)),
                ReasonUi.NotMadeIn(3),
                ReasonUi.Quick(25),
                ReasonUi.CoversDays(6, 3),
                ReasonUi.RatedUp,
                ReasonUi.NeverTried,
                ReasonUi.MadeRecently(4),
                ReasonUi.OverTime(90, weekend = false),
                ReasonUi.ThawNeeded,
                ReasonUi.MarinadeWontFit,
            ),
            ui,
        )
        assertEquals(UseByLabel.Kind.TOMORROW, (ui.first() as ReasonUi.UsesSoon).useBy!!.kind)
        assertEquals(listOf(false, false, false, false, false, false, true, true, true, true), ui.map { it.drawback })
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
    fun `a recipe the kitchen doesn't have has no reasons`() {
        assertNull(suggestionReasons(kitchen, 999, TODAY.plusDays(2), DINNER))
    }

    @Test
    fun `a recipe suggested for another day is scored for that day`() {
        val reasons = suggestionReasons(kitchen, 100, TODAY.plusDays(2), DINNER)!!

        assertTrue(reasons.all.any { it is Reason.Positive.NeverTried })
    }
}
