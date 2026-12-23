package com.asmahood.sous.ui.suggest

import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

/** The times a suggested dish's steps state (#406). */
@RunWith(SousJUnitRunner::class)
class StepTimesTest {

    @Test
    fun `explicit minutes and hours add up across steps`() {
        assertEquals(
            20 + 90 + 15,
            StepTimes.stated(listOf("Simmer for 20 minutes.", "Bake 1½ hours, then rest 15 mins.")),
        )
        assertEquals(90, StepTimes.stated(listOf("Steam for 1.5 hours.")))
        assertEquals(120, StepTimes.stated(listOf("Chill 2 h")))
    }

    @Test
    fun `a range counts its low end, and words count too`() {
        assertEquals(10, StepTimes.stated(listOf("Fry for 10–15 minutes until golden.")))
        assertEquals(10, StepTimes.stated(listOf("Fry for 10 to 15 min.")))
        assertEquals(60, StepTimes.stated(listOf("Soak in syrup for an hour.")))
        assertEquals(30, StepTimes.stated(listOf("Rest for half an hour.")))
    }

    @Test
    fun `marinating, side-by-side work and steps with no time don't count`() {
        assertEquals(
            0,
            StepTimes.stated(
                listOf(
                    "Marinate the beef for 2 hours.",
                    "Meanwhile, slice the onions for 5 minutes.",
                    "While it rests, toast the sesame for 3 minutes.",
                    "Serve hot.",
                    "Use 2 cups of rice.",
                ),
            ),
        )
    }

    @Test
    fun `a total below what the steps state is raised, the prep kept, and one above is trusted`() {
        val quick = AiRecipeDraft(name = "Yakgwa", prepMinutes = 5, cookMinutes = 15, ingredientLines = emptyList(), steps = listOf("Deep-fry for 15 minutes.", "Soak in syrup for 2 hours."))
        val raised = StepTimes.floor(quick)
        assertEquals(5, raised.prepMinutes)
        assertEquals(135, raised.totalMinutes())

        val total = quick.copy(minutes = 20, prepMinutes = null, cookMinutes = null)
        assertEquals(135, StepTimes.floor(total).minutes)

        val honest = quick.copy(cookMinutes = 200)
        assertSame(honest, StepTimes.floor(honest))
    }
}
