package com.asmahood.sous.data.week

import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.plan.PlanFixture
import com.asmahood.sous.ui.week.candidate
import com.asmahood.sous.ui.week.day
import com.asmahood.sous.ui.week.side
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** How long a draft session's leftovers last, and how many there are. Dinners eat 2 portions. */
@RunWith(SousJUnitRunner::class)
class WeekDraftsLeftoverTest {

    private fun kitchen(maxLeftoverDays: Int): KitchenSnapshot {
        val snapshot = PlanFixture().kitchen().snapshot
        return snapshot.copy(settings = snapshot.settings.copy(maxLeftoverDays = maxLeftoverDays))
    }

    private fun session(keepDays: Int? = null, sides: List<com.asmahood.sous.engine.model.Recipe> = emptyList()): DraftSession {
        val main = candidate(1, "Beef chili", 6, keepDays = keepDays)
        return DraftSession(day(1), main, listOf(main), sides = sides, leftovers = emptyList())
    }

    @Test
    fun `leftovers keep 3 days when no recipe says`() {
        assertEquals(day(4), WeekDrafts.leftoverLastDate(kitchen(maxLeftoverDays = 7), session()))
    }

    @Test
    fun `the main's keep days count`() {
        assertEquals(day(6), WeekDrafts.leftoverLastDate(kitchen(maxLeftoverDays = 7), session(keepDays = 5)))
    }

    @Test
    fun `a side that keeps fewer days brings the date in`() {
        val withSide = session(keepDays = 5, sides = listOf(side(20, "Rice", keepDays = 1), side(21, "Salad")))
        assertEquals(day(2), WeekDrafts.leftoverLastDate(kitchen(maxLeftoverDays = 7), withSide))
    }

    @Test
    fun `max leftover days caps the date`() {
        assertEquals(day(3), WeekDrafts.leftoverLastDate(kitchen(maxLeftoverDays = 2), session(keepDays = 5)))
    }

    @Test
    fun `leftover portions are the session's less the dinner's`() {
        assertEquals(4, WeekDrafts.leftoverPortions(kitchen(maxLeftoverDays = 2), session()))
    }
}
