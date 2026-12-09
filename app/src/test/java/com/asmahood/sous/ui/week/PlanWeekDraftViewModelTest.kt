package com.asmahood.sous.ui.week

import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.week.AcceptResult
import com.asmahood.sous.data.week.DraftEditResult
import com.asmahood.sous.data.week.SkipReason
import com.asmahood.sous.data.week.SkippedSession
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.plan.ClashKind
import com.asmahood.sous.engine.plan.VarietyClash
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.ui.plan.FakePlanRepository
import com.asmahood.sous.ui.plan.TODAY
import com.asmahood.sous.ui.plan.WeekAccepted
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PlanWeekDraftViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repo = FakePlanMyWeekRepository()
    private val plan = FakePlanRepository()
    private val days = MutableStateFlow(TODAY)

    private val viewModel by lazy { PlanWeekDraftViewModel(repo, plan, DayTicker { days }) }

    private val state get() = viewModel.uiState.value
    private val ready get() = state as PlanWeekDraftUiState.Ready

    private val events = mutableListOf<PlanWeekDraftEvent>()

    private fun runWithDraft(block: suspend CoroutineScope.() -> Unit) = runTest {
        repo.drafts.value = sampleDraft()
        plan.entries.value = planWithToast().entries()
        val collector = launch(mainDispatcherRule.dispatcher) { viewModel.uiState.collect {} }
        val eventCollector = launch(mainDispatcherRule.dispatcher) { viewModel.events.toList(events) }
        block()
        collector.cancel()
        eventCollector.cancel()
    }

    // ---- The draft by day ----

    @Test
    fun `shows each day's lunch and dinner from the draft and the plan`() = runWithDraft {
        assertEquals((0L until 4L).map(::day), ready.days.map { it.date })
        val (today, tomorrow, day2, day3) = ready.days
        assertEquals(DraftSlotUi.OnPlan(KeptSlot.Cook(listOf("Toast"))), today.lunch)
        assertEquals("Beef chili", (today.dinner as DraftSlotUi.Cook).session.name)
        assertEquals(DraftSlotUi.Leftovers("Beef chili", day(0), 1), tomorrow.lunch)
        assertEquals(DraftSlotUi.Leftovers("Beef chili", day(0), 2), tomorrow.dinner)
        assertEquals(DraftSlotUi.Gap, day2.lunch)
        assertEquals("Beef stew", (day2.dinner as DraftSlotUi.Cook).session.name)
        assertEquals(DraftSlotUi.Gap, day3.lunch)
        assertEquals(DraftSlotUi.NoCandidate, day3.dinner)
        assertEquals(listOf(day(0) to day(3)), plan.ranges.distinct())
    }

    @Test
    fun `a session shows its portions, leftovers, spare portions, clashes, lock and alternatives`() = runWithDraft {
        val chili = ready.session(day(0))!!
        assertEquals(5, chili.portions)
        assertEquals(listOf(LeftoverUi(SlotRef(day(1), LUNCH), 1), LeftoverUi(SlotRef(day(1), DINNER), 2)), chili.leftovers)
        assertEquals(1, chili.sparePortions)
        assertFalse(chili.locked)
        assertEquals(
            listOf(AlternativeUi(2, "Chickpea curry", Bucket.ALMOST, 1, 4, listOf(VarietyClash(ClashKind.CUISINE, day(2))))),
            chili.alternatives,
        )
        val stew = ready.session(day(2))!!
        assertTrue(stew.locked)
        assertEquals(listOf(VarietyClash(ClashKind.PROTEIN, day(0))), stew.clashes)
        assertEquals(emptyList<AlternativeUi>(), stew.alternatives)
    }

    @Test
    fun `days before today are left out`() = runWithDraft {
        days.value = day(1)

        assertEquals((1L until 4L).map(::day), ready.days.map { it.date })
    }

    @Test
    fun `the summary lists the grocery items and the use-soon items, marking those used`() = runWithDraft {
        val summary = ready.summary
        assertEquals(listOf("Coriander"), summary.groceryItems)
        assertEquals(
            listOf(
                UseSoonUi("Spinach", UseByLabel.of(day(1), TODAY), used = true),
                UseSoonUi("Cream", UseByLabel.of(day(2), TODAY), used = false),
            ),
            summary.useSoon,
        )
        assertEquals(1, summary.useSoonUsedCount)
        assertEquals(2, summary.useSoonCount)
    }

    @Test
    fun `follows the draft as it changes`() = runWithDraft {
        repo.drafts.value = sampleDraft(sessions = emptyList())

        assertEquals(emptyList<SessionUi>(), ready.sessions)
        assertFalse(ready.canAccept)
        assertFalse(ready.canRegenerate)
    }

    @Test
    fun `regenerate needs an unlocked session`() = runWithDraft {
        assertTrue(ready.canRegenerate)

        val draft = sampleDraft()
        repo.drafts.value = draft.copy(sessions = draft.sessions.map { it.copy(locked = true) })

        assertFalse(ready.canRegenerate)
        assertTrue(ready.canAccept)
    }

    @Test
    fun `no draft is gone`() = runTest {
        val collector = launch(mainDispatcherRule.dispatcher) { viewModel.uiState.collect {} }

        assertEquals(PlanWeekDraftUiState.Gone, state)
        collector.cancel()
    }

    // ---- Edits ----

    @Test
    fun `swap, lock, remove and regenerate edit the draft and mark it edited`() = runWithDraft {
        assertFalse(ready.edited)

        viewModel.swap(day(0), 2)
        viewModel.setLocked(day(0), true)
        viewModel.remove(day(2))
        viewModel.regenerate()

        assertEquals(
            listOf(listOf("swap", day(0), 2L), listOf("setLocked", day(0), true), listOf("remove", day(2)), listOf("regenerate")),
            repo.calls,
        )
        assertTrue(ready.edited)
        assertFalse(ready.busy)
    }

    @Test
    fun `one action at a time, busy meanwhile`() = runWithDraft {
        repo.editGate = CompletableDeferred()

        viewModel.swap(day(0), 2)
        assertTrue(ready.busy)
        assertFalse(ready.canAccept)
        viewModel.regenerate()
        viewModel.accept()

        assertEquals(listOf(listOf("swap", day(0), 2L)), repo.calls)
        repo.editGate.complete(Unit)
        assertFalse(ready.busy)
    }

    @Test
    fun `an edit refused because the session changed says so and changes nothing`() = runWithDraft {
        repo.editResult = { DraftEditResult.NoSession(day(0)) }

        viewModel.remove(day(0))

        assertEquals(listOf<PlanWeekDraftEvent>(PlanWeekDraftEvent.SessionChanged), events)
        assertFalse(ready.edited)
    }

    @Test
    fun `a failed edit says so and frees the actions`() = runWithDraft {
        repo.editResult = { error("boom") }

        viewModel.regenerate()

        assertEquals(listOf<PlanWeekDraftEvent>(PlanWeekDraftEvent.Failed), events)
        assertFalse(ready.busy)
    }

    @Test
    fun `an edit finding no draft shows it gone`() = runWithDraft {
        repo.editResult = {
            repo.drafts.value = null
            DraftEditResult.NoDraft
        }

        viewModel.swap(day(0), 2)

        assertEquals(PlanWeekDraftUiState.Gone, state)
        assertEquals(emptyList<PlanWeekDraftEvent>(), events)
    }

    // ---- Accept and discard ----

    @Test
    fun `accepting reports what was written and keeps showing the draft as it closes`() = runWithDraft {
        repo.acceptResult = {
            AcceptResult.Accepted(
                mealIds = mapOf(day(0) to 7L),
                skippedSessions = listOf(SkippedSession(day(2), SkipReason.DINNER_TAKEN)),
                keptSlots = listOf(SlotRef(day(1), LUNCH)),
            )
        }

        viewModel.accept()

        assertEquals(
            listOf<PlanWeekDraftEvent>(
                PlanWeekDraftEvent.Accepted(
                    WeekAccepted(1, listOf(SkippedSession(day(2), SkipReason.DINNER_TAKEN)), listOf(SlotRef(day(1), LUNCH))),
                ),
            ),
            events,
        )
        assertEquals(listOf(listOf<Any>("accept")), repo.calls)
        assertEquals("Beef chili", ready.session(day(0))?.name)
    }

    @Test
    fun `a failed accept says so and keeps the draft`() = runWithDraft {
        repo.acceptResult = { error("boom") }

        viewModel.accept()

        assertEquals(listOf<PlanWeekDraftEvent>(PlanWeekDraftEvent.AcceptFailed), events)
        assertFalse(ready.busy)
        repo.drafts.value = null
        assertEquals(PlanWeekDraftUiState.Gone, state)
    }

    @Test
    fun `accepting with no draft shows it gone`() = runWithDraft {
        repo.acceptResult = {
            repo.drafts.value = null
            AcceptResult.NoDraft
        }

        viewModel.accept()

        assertEquals(PlanWeekDraftUiState.Gone, state)
        assertEquals(emptyList<PlanWeekDraftEvent>(), events)
    }

    @Test
    fun `discarding drops the draft and keeps showing it as the screen leaves`() = runWithDraft {
        viewModel.discard()

        assertEquals(listOf(listOf<Any>("discard")), repo.calls)
        assertTrue(state is PlanWeekDraftUiState.Ready)
    }
}
