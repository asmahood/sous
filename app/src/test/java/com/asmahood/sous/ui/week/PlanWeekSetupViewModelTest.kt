package com.asmahood.sous.ui.week

import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.week.WeekDraft
import com.asmahood.sous.data.week.WeekSetup
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.plan.DraftSummary
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.plan.FakePlanRepository
import com.asmahood.sous.ui.plan.PlanFixture
import com.asmahood.sous.ui.plan.TODAY
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.asmahood.sous.testing.LocaleRule
import java.util.Locale
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class PlanWeekSetupViewModelTest {

    /** Weeks start on Monday: next week ends on Sun 20 Dec, 12 days after TODAY. */
    @get:Rule
    val localeRule = LocaleRule(Locale.UK)


    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun day(offset: Long): LocalDate = TODAY.plusDays(offset)

    /** The next 7 days from TODAY (a Tuesday), cooking Tue, Thu and Sat. */
    private val week = (0L until 7L).map(::day).toSet()
    private val fakeRepo = FakePlanMyWeekRepository(WeekSetup(week, setOf(day(0), day(2), day(4))))
    private val fakePlan = FakePlanRepository()
    private val fixture = PlanFixture()
    private val days = MutableStateFlow(TODAY)

    private val subject by lazy { PlanWeekSetupViewModel(fakeRepo, fakePlan, DayTicker { days }) }

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val viewModel get() = settle().let { subject }

    /** The fakes, likewise: what they recorded after the work queued so far. */
    private val repo get() = settle().let { fakeRepo }
    private val plan get() = settle().let { fakePlan }

    private val ready get() = viewModel.uiState.value as PlanWeekSetupUiState.Ready

    private val received = mutableListOf<PlanWeekSetupEvent>()

    /** The events so far, once the work queued so far has run. */
    private val events get() = settle().let { received }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private fun runWithState(block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        fakePlan.entries.value = fixture.entries()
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

    private fun draft() = WeekDraft(
        kitchen = PlanFixture().kitchen().snapshot,
        dates = week,
        cookDinners = emptySet(),
        sessions = emptyList(),
        kept = emptyList(),
        noCandidate = emptyList(),
        gaps = emptyList(),
        summary = DraftSummary(emptyList(), emptyList(), emptyList()),
    )

    @Test
    fun `loading until the default setup is read`() = runTest(mainDispatcherRule.dispatcher) {
        fakeRepo.setupReady = CompletableDeferred()
        val collector = launch { subject.uiState.collect {} }
        try {
            testScheduler.runCurrent()

            assertEquals(PlanWeekSetupUiState.Loading, viewModel.uiState.value)

            repo.setupReady.complete(Unit)
            assertTrue(viewModel.uiState.value is PlanWeekSetupUiState.Ready)
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `starts with the next 7 days, cooking on the remembered dinners`() = runWithState {
        assertEquals(TODAY, ready.start)
        assertEquals(7, ready.length)
        assertEquals((0L until 7L).map(::day), ready.days.map { it.date })
        assertEquals(listOf(day(0), day(2), day(4)), ready.cookDinners)
        assertEquals(listOf(TODAY to day(6)), plan.ranges)
        assertTrue(ready.canPlan)
    }

    @Test
    fun `dinners on the plan are kept and not cook dinners, lunches show as kept`() {
        fixture.meal(1, "Chili", "Rice")
        fixture.cook(1, 0, DINNER)
        fixture.leftovers(1, 1, LUNCH)
        fixture.leftovers(1, 2, DINNER)
        fixture.skip(4, DINNER)
        runWithState {
            val byDate = ready.days.associateBy { it.date }
            assertEquals(DinnerChoice.Kept(KeptSlot.Cook(listOf("Chili", "Rice"))), byDate.getValue(day(0)).dinner)
            assertEquals(KeptSlot.Leftovers(listOf("Chili", "Rice")), byDate.getValue(day(1)).lunch)
            assertEquals(DinnerChoice.Open(cook = false), byDate.getValue(day(1)).dinner)
            assertEquals(DinnerChoice.Kept(KeptSlot.Leftovers(listOf("Chili", "Rice"))), byDate.getValue(day(2)).dinner)
            assertEquals(DinnerChoice.Kept(KeptSlot.Skipped), byDate.getValue(day(4)).dinner)
            assertEquals(emptyList<LocalDate>(), ready.cookDinners)
            assertFalse(ready.canPlan)
        }
    }

    @Test
    fun `a dinner planned meanwhile becomes kept`() = runWithState {
        fixture.skip(2, DINNER)
        fakePlan.entries.value = fixture.entries()

        assertEquals(DinnerChoice.Kept(KeptSlot.Skipped), ready.days[2].dinner)
        assertEquals(listOf(day(0), day(4)), ready.cookDinners)
    }

    @Test
    fun `switching dinners on and off`() = runWithState {
        viewModel.setCook(day(0), false)
        viewModel.setCook(day(1), true)

        assertEquals(listOf(day(1), day(2), day(4)), ready.cookDinners)
    }

    @Test
    fun `a longer range cooks the new days by remembered weekday and keeps my switches`() = runWithState {
        viewModel.setCook(day(2), false)
        viewModel.setLength(10)

        assertEquals(10, ready.length)
        // Day 7 is a Tuesday like today, day 9 a Thursday: both remembered cook nights.
        assertEquals(DayOfWeek.TUESDAY, day(7).dayOfWeek)
        assertEquals(listOf(day(0), day(4), day(7), day(9)), ready.cookDinners)
    }

    @Test
    fun `moving the start keeps my switches for days still shown`() = runWithState {
        viewModel.setCook(day(3), true)
        viewModel.setStart(day(2))

        assertEquals(day(2), ready.start)
        assertEquals((2L until 9L).map(::day), ready.days.map { it.date })
        assertEquals(listOf(day(2), day(3), day(4), day(7)), ready.cookDinners)
        assertEquals(day(2) to day(8), plan.ranges.last())
    }

    @Test
    fun `length stays between 1 and the end of next week`() = runWithState {
        viewModel.setLength(0)
        assertEquals(1, ready.length)

        viewModel.setLength(30)
        assertEquals(13, ready.length) // today through Sun 20 Dec
        assertEquals(13, ready.maxLength)
        assertEquals(day(12), ready.last)
        assertEquals(day(12), ready.days.last().date)
    }

    @Test
    fun `a start after next week starts on its last day, for one day`() = runWithState {
        viewModel.setStart(day(30))

        assertEquals(day(12), ready.start)
        assertEquals(1, ready.length)
        assertEquals(1, ready.maxLength)
        assertEquals(day(12) to day(12), plan.ranges.last())
    }

    @Test
    fun `on the week's first day, the two weeks allow the full 14 days`() = runWithState {
        days.value = day(6) // Mon 14 Dec
        viewModel.setLength(30)

        assertEquals(MAX_SETUP_DAYS, ready.length)
    }

    @Test
    fun `a start before today starts today, and midnight moves a start that has passed`() = runWithState {
        viewModel.setStart(day(-3))
        assertEquals(TODAY, ready.start)

        viewModel.setStart(day(1))
        days.value = day(2)

        assertEquals(day(2), ready.today)
        assertEquals(day(2), ready.start)
    }

    @Test
    fun `plan builds the days shown with the chosen dinners, then opens the draft`() = runWithState {
        repo.buildGate = CompletableDeferred()
        repo.buildResult = ::draft
        viewModel.setCook(day(4), false)

        viewModel.plan()

        assertTrue(ready.building)
        assertFalse(ready.canPlan)
        assertEquals(listOf(WeekSetup(week, setOf(day(0), day(2)))), repo.builds)

        repo.buildGate.complete(Unit)

        assertEquals(listOf(PlanWeekSetupEvent.Built), events)
        assertFalse(ready.building)
    }

    @Test
    fun `plan leaves kept dinners out of the cook dinners`() {
        fixture.skip(2, DINNER)
        runWithState {
            repo.buildResult = ::draft
            viewModel.plan()

            assertEquals(setOf(day(0), day(4)), repo.builds.single().cookDinners)
            assertEquals(week, repo.builds.single().dates)
        }
    }

    @Test
    fun `a second tap while building builds once, and the controls are ignored`() = runWithState {
        repo.buildGate = CompletableDeferred()
        repo.buildResult = ::draft

        viewModel.plan()
        viewModel.plan()
        viewModel.setLength(3)
        viewModel.setCook(day(1), true)

        assertEquals(1, repo.builds.size)
        assertEquals(7, ready.length)
        assertEquals(listOf(day(0), day(2), day(4)), ready.cookDinners)
        repo.buildGate.complete(Unit)
    }

    @Test
    fun `plan does nothing with no dinner chosen`() = runWithState {
        listOf(day(0), day(2), day(4)).forEach { viewModel.setCook(it, false) }

        viewModel.plan()

        assertTrue(repo.builds.isEmpty())
        assertTrue(events.isEmpty())
    }

    @Test
    fun `a failed build reports it and the setup can plan again`() = runWithState {
        repo.buildResult = { error("engine failed") }

        viewModel.plan()

        assertEquals(listOf(PlanWeekSetupEvent.Failed), events)
        assertFalse(ready.building)
        assertTrue(ready.canPlan)
    }
}
