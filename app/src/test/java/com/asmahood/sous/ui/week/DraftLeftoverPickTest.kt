package com.asmahood.sous.ui.week

import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.week.DraftSession
import com.asmahood.sous.data.week.WeekDraft
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.plan.LeftoverSlot
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.plan.DisabledReason
import com.asmahood.sous.ui.plan.PlanFixture
import com.asmahood.sous.ui.plan.TODAY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Where a draft session's leftovers can go. In [sampleDraft], Beef chili cooks 5 portions tonight
 * (dinner eats 2, so 3 left over) and eats them tomorrow (lunch 1, dinner 2); Beef stew cooks on
 * day 2; day 3 is a cook dinner with nothing to propose. Leftovers last up to 2 days.
 */
@RunWith(SousJUnitRunner::class)
class DraftLeftoverPickTest {

    private fun ref(days: Long, type: com.asmahood.sous.engine.model.MealType) = SlotRef(day(days), type)

    private fun WeekDraft.withMaxLeftoverDays(days: Int) = copy(kitchen = kitchen.copy(settings = kitchen.settings.copy(maxLeftoverDays = days)))

    private fun pick(draft: WeekDraft = sampleDraft(), ticked: Set<SlotRef>? = null, date: java.time.LocalDate = day(0)): DraftLeftoverPickUi {
        val session = draft.session(date)!!
        return buildDraftLeftoverPick(draft, session, TODAY, ticked ?: session.leftovers.mapTo(HashSet()) { SlotRef(it.date, it.mealType) })
    }

    private fun DraftLeftoverPickUi.row(ref: SlotRef) = rows.single { it.ref == ref }

    @Test
    fun `lists the week's lunches and dinners within max leftover days, ticked as the session eats them`() {
        val pick = pick()

        assertEquals(
            listOf(ref(0, LUNCH), ref(1, LUNCH), ref(1, DINNER), ref(2, LUNCH), ref(2, DINNER)),
            pick.rows.map { it.ref },
        )
        assertEquals(setOf(ref(1, LUNCH), ref(1, DINNER)), pick.ticked)
        assertEquals(pick.current, pick.ticked)
        assertFalse(pick.canSave)
        assertEquals(3, pick.total)
        assertEquals(0, pick.unassigned)
        assertEquals("Beef chili", pick.mainName)
    }

    @Test
    fun `only the week's days are offered`() {
        val draft = sampleDraft().let { it.copy(dates = setOf(day(0), day(1))) }

        assertEquals(listOf(ref(0, LUNCH), ref(1, LUNCH), ref(1, DINNER)), pick(draft).rows.map { it.ref })
    }

    @Test
    fun `slots before the cook, cook dinners and slots needing more than is left are disabled`() {
        val pick = pick()

        assertEquals(DisabledReason.BeforeCook, pick.row(ref(0, LUNCH)).disabled)
        assertEquals(DisabledReason.Taken(listOf("Beef stew")), pick.row(ref(2, DINNER)).disabled)
        assertEquals(DisabledReason.NotEnough, pick.row(ref(2, LUNCH)).disabled)
        assertFalse(pick.row(ref(2, LUNCH)).enabled)
        assertNull(pick.row(ref(1, LUNCH)).disabled)
        assertTrue(pick.row(ref(1, LUNCH)).enabled)
    }

    @Test
    fun `unticking a slot frees its portions for another`() {
        val pick = pick(ticked = setOf(ref(1, LUNCH)))

        assertEquals(2, pick.unassigned)
        assertNull(pick.row(ref(2, LUNCH)).disabled)
        assertEquals(1, pick.row(ref(2, LUNCH)).portions)
        assertEquals(2, pick.row(ref(1, DINNER)).portions)
        assertTrue(pick.canSave)

        val swapped = pick(ticked = setOf(ref(1, LUNCH), ref(2, LUNCH)))
        assertEquals(1, swapped.unassigned)
        assertEquals(DisabledReason.NotEnough, swapped.row(ref(1, DINNER)).disabled)
    }

    @Test
    fun `another session's leftovers and a cook dinner with nothing proposed are taken`() {
        val curry = DraftSession(day(2), curry, listOf(curry), leftovers = listOf(LeftoverSlot(day(3), LUNCH, 1)))
        val draft = sampleDraft(sessions = sampleDraft().sessions.filter { it.date == day(0) } + curry).withMaxLeftoverDays(3)

        val pick = pick(draft, ticked = emptySet())

        assertEquals(DisabledReason.Taken(listOf("Chickpea curry")), pick.row(ref(2, DINNER)).disabled)
        assertEquals(DisabledReason.Taken(listOf("Chickpea curry")), pick.row(ref(3, LUNCH)).disabled)
        assertEquals(DisabledReason.Taken(emptyList()), pick.row(ref(3, DINNER)).disabled)
    }

    @Test
    fun `slots on the plan are taken or skipped`() {
        val plan = PlanFixture().apply {
            meal(60, "Pizza", "Salad")
            cook(60, 2, LUNCH)
            skip(1, LUNCH)
        }
        val draft = sampleDraft(sessions = listOf(DraftSession(day(0), chili, listOf(chili), leftovers = emptyList())))
            .let { it.copy(kitchen = plan.kitchen().snapshot) }

        val pick = pick(draft)

        assertEquals(DisabledReason.Skipped, pick.row(ref(1, LUNCH)).disabled)
        assertEquals(DisabledReason.Taken(listOf("Pizza", "Salad")), pick.row(ref(2, LUNCH)).disabled)
        assertNull(pick.row(ref(1, DINNER)).disabled)
    }

    @Test
    fun `slots past the leftovers' last date are disabled, but one the session eats can still be unticked`() {
        val keepsOneDay = candidate(1, "Beef chili", 5, keepDays = 1)
        val session = DraftSession(day(0), keepsOneDay, listOf(keepsOneDay), leftovers = listOf(LeftoverSlot(day(1), LUNCH, 1)))
        val draft = sampleDraft(sessions = listOf(session))

        val pick = pick(draft)

        assertEquals(DisabledReason.PastUseBy(day(1)), pick.row(ref(2, LUNCH)).disabled)
        assertFalse(pick.row(ref(2, LUNCH)).enabled)
        assertNull(pick.row(ref(1, LUNCH)).disabled)
    }

    @Test
    fun `a slot the session eats that is now past use-by stays ticked and can be toggled`() {
        val chiliWithRice = DraftSession(
            day(0),
            chili,
            listOf(chili),
            sides = listOf(side(20, "Rice", keepDays = 0)),
            leftovers = listOf(LeftoverSlot(day(1), LUNCH, 1)),
        )

        val pick = pick(sampleDraft(sessions = listOf(chiliWithRice)))

        val row = pick.row(ref(1, LUNCH))
        assertTrue(row.checked)
        assertEquals(DisabledReason.PastUseBy(day(0)), row.disabled)
        assertTrue(row.enabled)
        assertEquals(2, pick.unassigned)
    }
}
