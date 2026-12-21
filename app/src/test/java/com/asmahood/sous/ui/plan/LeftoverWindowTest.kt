package com.asmahood.sous.ui.plan

import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.testing.LocaleRule
import com.asmahood.sous.testing.SousJUnitRunner
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Add meal's leftover slots stop at the end of next week (#372 AC3). */
@RunWith(SousJUnitRunner::class)
class LeftoverWindowTest {

    /** Weeks start on Monday: next week ends on Sun 20 Dec, 12 days after TODAY. */
    @get:Rule
    val localeRule = LocaleRule(Locale.UK)

    private val kitchen = PlanFixture().kitchen()

    @Test
    fun `the window runs max leftover days after the cook`() {
        val days = kitchen.snapshot.settings.maxLeftoverDays.toLong()

        val window = leftoverWindow(ref(1, DINNER), kitchen)

        assertEquals(ref(1 + days, DINNER), window.last())
        assertEquals(ref(1, LUNCH), window.first())
    }

    @Test
    fun `but not past the end of next week`() {
        assertEquals(listOf(ref(12, LUNCH)), leftoverWindow(ref(12, DINNER), kitchen))
        assertEquals(listOf(ref(11, LUNCH), ref(12, LUNCH), ref(12, DINNER)), leftoverWindow(ref(11, DINNER), kitchen))
    }
}
