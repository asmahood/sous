package com.asmahood.sous.ui.week

import com.asmahood.sous.ui.today.recipe
import com.asmahood.sous.ui.plan.PlanFixture
import com.asmahood.sous.ui.compose.SeasoningUi
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.plan.LeftoverAssignment
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.week.AcceptResult
import com.asmahood.sous.data.week.DraftEditResult
import com.asmahood.sous.data.week.DraftLeftoversResult
import com.asmahood.sous.data.week.SkipReason
import com.asmahood.sous.data.week.SkippedSession
import com.asmahood.sous.data.week.TooLateMeal
import com.asmahood.sous.engine.compose.SideSuggestion
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.plan.ClashKind
import com.asmahood.sous.engine.plan.VarietyClash
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.plan.FakePlanRepository
import com.asmahood.sous.ui.plan.TODAY
import com.asmahood.sous.ui.plan.TooLateUi
import com.asmahood.sous.ui.plan.WeekAccepted
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class PlanWeekDraftViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val fakeRepo = FakePlanMyWeekRepository()
    private val fakePlan = FakePlanRepository()
    private val days = MutableStateFlow(TODAY)

    private val kitchen = FakeKitchenStateRepository()

    private val subject by lazy { PlanWeekDraftViewModel(fakeRepo, fakePlan, DayTicker { days }, kitchen) }

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val viewModel get() = settle().let { subject }

    /** The fakes, likewise: what they recorded after the work queued so far. */
    private val repo get() = settle().let { fakeRepo }
    private val plan get() = settle().let { fakePlan }

    private val state get() = viewModel.uiState.value
    private val ready get() = state as PlanWeekDraftUiState.Ready

    private val received = mutableListOf<PlanWeekDraftEvent>()

    /** The events so far, once the work queued so far has run. */
    private val events get() = settle().let { received }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private fun runWithDraft(block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        fakeRepo.drafts.value = sampleDraft()
        fakePlan.entries.value = planWithToast().entries()
        val collectors = listOf(
            launch { subject.uiState.collect {} },
            launch { subject.events.toList(received) },
        )
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collectors.forEach { it.cancel() }
        }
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
    fun `no draft is gone`() = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        try {
            testScheduler.runCurrent()

            assertEquals(PlanWeekDraftUiState.Gone, state)
        } finally {
            collector.cancel()
        }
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
            fakeRepo.drafts.value = null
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
    fun `accepting hands on the marinades already too late`() = runWithDraft {
        repo.acceptResult = {
            AcceptResult.Accepted(
                mealIds = mapOf(day(0) to 7L),
                skippedSessions = emptyList(),
                keptSlots = emptyList(),
                tooLate = listOf(TooLateMeal(SlotRef(day(0), DINNER), "Overnight marinade", 8.0)),
            )
        }

        viewModel.accept()

        assertEquals(
            listOf<PlanWeekDraftEvent>(
                PlanWeekDraftEvent.Accepted(
                    WeekAccepted(1, emptyList(), emptyList(), listOf(TooLateUi("Overnight marinade", 8.0, SlotRef(day(0), DINNER)))),
                ),
            ),
            events,
        )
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
            fakeRepo.drafts.value = null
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

    // ---- Sides ----

    private fun suggestion(id: Long, name: String, bucket: Bucket = Bucket.READY, sharesCuisine: Boolean = false) =
        SideSuggestion(candidate(id, name, 4, bucket = bucket, missing = if (bucket == Bucket.READY) emptyList() else listOf(coriander)).scored, sharesCuisine)

    @Test
    fun `a session shows its sides and its leftover portions`() = runWithDraft {
        val withRice = sampleDraft().sessions.first().copy(sides = listOf(side(20, "Rice")))
        repo.drafts.value = sampleDraft(sessions = listOf(withRice))

        val chili = ready.session(day(0))!!
        assertEquals(listOf(SideUi(20, "Rice")), chili.sides)
        assertEquals(3, chili.leftoverPortions)
    }

    @Test
    fun `opening Add side loads the session's suggestions`() = runWithDraft {
        repo.suggestionsGate = CompletableDeferred()
        repo.suggestions = { listOf(suggestion(20, "Rice", sharesCuisine = true), suggestion(21, "Slaw", Bucket.ALMOST)) }

        viewModel.openSides(day(0))

        assertEquals(SidePickerUi(day(0), "Beef chili", loading = true, options = emptyList(), picked = emptySet()), ready.sidePicker)
        assertFalse(ready.sidePicker!!.canAdd)
        repo.suggestionsGate.complete(Unit)
        assertEquals(
            listOf(SideOptionUi(20, "Rice", Bucket.READY, 0, sharesCuisine = true), SideOptionUi(21, "Slaw", Bucket.ALMOST, 1, sharesCuisine = false)),
            ready.sidePicker!!.options,
        )
        assertEquals(listOf(listOf<Any>("sideSuggestions", day(0))), repo.calls)
    }

    @Test
    fun `ticked sides are added best first and the sheet closes`() = runWithDraft {
        repo.suggestions = { listOf(suggestion(20, "Rice"), suggestion(21, "Slaw"), suggestion(22, "Naan")) }
        viewModel.openSides(day(0))

        viewModel.toggleSide(22)
        viewModel.toggleSide(20)
        viewModel.toggleSide(21)
        viewModel.toggleSide(21)
        assertEquals(setOf(20L, 22L), ready.sidePicker!!.picked)
        assertTrue(ready.sidePicker!!.canAdd)
        viewModel.addSides()

        assertEquals(null, ready.sidePicker)
        assertEquals(
            listOf(listOf<Any>("sideSuggestions", day(0)), listOf("addSide", day(0), 20L), listOf("addSide", day(0), 22L)),
            repo.calls,
        )
        assertTrue(ready.edited)
        assertFalse(ready.busy)
    }

    @Test
    fun `adding sides stops at the first one refused`() = runWithDraft {
        repo.suggestions = { listOf(suggestion(20, "Rice"), suggestion(21, "Slaw"), suggestion(22, "Naan")) }
        repo.addSideResult = { id -> if (id == 21L) DraftEditResult.NotASide(21) else DraftEditResult.Updated(fakeRepo.drafts.value!!) }
        viewModel.openSides(day(0))
        listOf(20L, 21L, 22L).forEach(viewModel::toggleSide)

        viewModel.addSides()

        assertEquals(listOf(listOf("addSide", day(0), 20L), listOf("addSide", day(0), 21L)), repo.calls.drop(1))
        assertEquals(listOf<PlanWeekDraftEvent>(PlanWeekDraftEvent.SessionChanged), events)
    }

    @Test
    fun `the side sheet closes when its session goes`() = runWithDraft {
        viewModel.openSides(day(0))
        assertEquals(day(0), ready.sidePicker?.date)

        repo.drafts.value = sampleDraft(sessions = sampleDraft().sessions.drop(1))

        assertEquals(null, ready.sidePicker)
    }

    @Test
    fun `a side is taken off`() = runWithDraft {
        viewModel.removeSide(day(0), 20)

        assertEquals(listOf(listOf<Any>("removeSide", day(0), 20L)), repo.calls)
        assertTrue(ready.edited)
    }

    // ---- Seasonings (#389) ----

    /** Tonight's Beef chili is rubbed, with two rubs to pick from and none used with it yet. */
    private fun rubbedChili() {
        kitchen.state.value = PlanFixture().kitchen(
            recipes = listOf(
                recipe(1, "Beef chili").copy(seasoning = Seasoning.RUBBED),
                recipe(3, "Beef stew"),
                recipe(310, "Cajun rub", RecipeType.SPICE_RUB),
                recipe(311, "Jerk rub", RecipeType.SPICE_RUB),
            ),
        )
    }

    @Test
    fun `a seasoned session shows its seasoning, and the picker's choice goes to the draft`() = runWithDraft {
        rubbedChili()

        assertEquals(listOf(SeasoningUi(Seasoning.RUBBED, null, null, 1)), ready.session(day(0))!!.seasonings)
        assertEquals(emptyList<SeasoningUi>(), ready.session(day(2))!!.seasonings)

        viewModel.openSeasoningPicker(day(0), 1)
        val picker = ready.seasoningPicker!!
        assertEquals(listOf(310L, 311L), picker.library.map { it.option.recipeId })

        viewModel.chooseSeasoning(311)

        assertNull(ready.seasoningPicker)
        assertEquals(listOf(listOf<Any>("setSeasoning", day(0), 1L, 311L)), repo.calls)
        assertTrue(ready.edited)
    }

    @Test
    fun `a session with a seasoning chosen shows it, None this time included`() = runWithDraft {
        rubbedChili()
        val draft = sampleDraft()
        repo.drafts.value = draft.copy(sessions = draft.sessions.map { if (it.date == day(0)) it.copy(seasonings = mapOf(1L to 310L)) else it })
        assertEquals(listOf(SeasoningUi(Seasoning.RUBBED, 310, "Cajun rub", 1)), ready.session(day(0))!!.seasonings)

        repo.drafts.value = draft.copy(sessions = draft.sessions.map { if (it.date == day(0)) it.copy(seasonings = mapOf(1L to null)) else it })
        assertEquals(listOf(SeasoningUi(Seasoning.RUBBED, null, null, 1, noneChosen = true)), ready.session(day(0))!!.seasonings)

        viewModel.openSeasoningPicker(day(0), 1)
        viewModel.dismissSeasoningPicker()
        assertNull(ready.seasoningPicker)
        assertTrue(repo.calls.isEmpty())
    }

    // ---- Leftovers ----

    private val tomorrowLunch = SlotRef(day(1), LUNCH)
    private val tomorrowDinner = SlotRef(day(1), DINNER)
    private val day2Lunch = SlotRef(day(2), LUNCH)
    private val day2Dinner = SlotRef(day(2), DINNER)

    @Test
    fun `opening leftovers ticks the slots the session eats`() = runWithDraft {
        viewModel.openLeftovers(day(0))

        val pick = ready.leftoverPick!!
        assertEquals(setOf(tomorrowLunch, tomorrowDinner), pick.ticked)
        assertEquals(0, pick.unassigned)
        assertFalse(pick.canSave)

        viewModel.dismissLeftovers()
        assertEquals(null, ready.leftoverPick)
    }

    @Test
    fun `a disabled slot can't be ticked`() = runWithDraft {
        viewModel.openLeftovers(day(0))

        viewModel.toggleLeftover(day2Dinner)
        viewModel.toggleLeftover(day2Lunch)

        assertEquals(setOf(tomorrowLunch, tomorrowDinner), ready.leftoverPick!!.ticked)
    }

    @Test
    fun `saving takes the leftovers out of unticked slots, then assigns the new ones`() = runWithDraft {
        viewModel.openLeftovers(day(0))
        viewModel.toggleLeftover(tomorrowDinner)
        viewModel.toggleLeftover(day2Lunch)
        assertEquals(1, ready.leftoverPick!!.unassigned)

        viewModel.saveLeftovers()

        assertEquals(
            listOf(
                listOf<Any>("unassignLeftovers", tomorrowDinner),
                listOf("assignLeftovers", day(0), listOf(LeftoverAssignment(day2Lunch))),
            ),
            repo.calls,
        )
        assertEquals(null, ready.leftoverPick)
        assertTrue(ready.edited)
        assertEquals(emptyList<PlanWeekDraftEvent>(), events)
    }

    @Test
    fun `saving only unticked slots assigns nothing`() = runWithDraft {
        viewModel.openLeftovers(day(0))
        viewModel.toggleLeftover(tomorrowLunch)

        viewModel.saveLeftovers()

        assertEquals(listOf(listOf<Any>("unassignLeftovers", tomorrowLunch)), repo.calls)
        assertEquals(null, ready.leftoverPick)
    }

    @Test
    fun `a refused save puts the slots back and says why`() = runWithDraft {
        val refusal = DraftLeftoversResult.PastUseBy(day2Lunch, day(1))
        repo.leftoversResult = { slots -> if (slots.single().slot == day2Lunch) refusal else DraftLeftoversResult.Assigned(fakeRepo.drafts.value!!) }
        viewModel.openLeftovers(day(0))
        viewModel.toggleLeftover(tomorrowDinner)
        viewModel.toggleLeftover(day2Lunch)

        viewModel.saveLeftovers()

        assertEquals(
            listOf(
                listOf<Any>("unassignLeftovers", tomorrowDinner),
                listOf("assignLeftovers", day(0), listOf(LeftoverAssignment(day2Lunch))),
                listOf("assignLeftovers", day(0), listOf(LeftoverAssignment(tomorrowDinner, 2))),
            ),
            repo.calls,
        )
        assertEquals(listOf<PlanWeekDraftEvent>(PlanWeekDraftEvent.LeftoversRefused(refusal)), events)
        assertEquals(setOf(tomorrowLunch, day2Lunch), ready.leftoverPick!!.ticked)
        assertFalse(ready.busy)
    }

    @Test
    fun `saving leftovers is one action at a time`() = runWithDraft {
        repo.editGate = CompletableDeferred()
        viewModel.openLeftovers(day(0))
        viewModel.toggleLeftover(tomorrowLunch)

        viewModel.saveLeftovers()
        assertTrue(ready.busy)
        viewModel.remove(day(0))
        viewModel.openSides(day(0))
        repo.editGate.complete(Unit)

        assertEquals(listOf(listOf<Any>("unassignLeftovers", tomorrowLunch)), repo.calls)
        assertEquals(null, ready.sidePicker)
    }
}
