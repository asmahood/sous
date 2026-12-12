package com.asmahood.sous.notifications.nudge

import com.asmahood.sous.data.kitchen.MutableClock
import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import com.asmahood.sous.ui.plan.FakePlanRepository
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** One weekly nudge run (#53 AC1, AC3): a reminder unless the next 7 days are fully planned. */
@RunWith(SousJUnitRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class NudgeRunnerTest {

    private val today = LocalDate.of(2026, 12, 13)
    private val settings = FakeSettingsRepository(Settings(setupCompleted = true, weeklyNudgeEnabled = true))
    private val plan = FakePlanRepository()
    private val store = FakeNudgeStateStore()
    private val notifications = FakeNudgeNotifications()
    private val scheduler = FakeNudgeScheduler()
    private val clock = MutableClock(Instant.parse("2026-12-13T10:00:00Z"), ZoneOffset.UTC)
    private val runner = NudgeRunner(settings, plan, store, notifications, scheduler, clock)

    private fun entry(date: LocalDate, type: MealType, kind: SlotKind) =
        PlanEntry(PlanSlot(date, type, kind, mealId = if (kind == SlotKind.SKIP) null else 1), meal = null, dishes = emptyList())

    /** Every lunch and dinner from today for 7 days, a mix of Cook, Leftovers and Skip. */
    private fun fullWeek(): List<PlanEntry> = (0L until 7).flatMap { offset ->
        val date = today.plusDays(offset)
        listOf(
            entry(date, MealType.LUNCH, if (offset % 2 == 0L) SlotKind.LEFTOVERS else SlotKind.SKIP),
            entry(date, MealType.DINNER, SlotKind.COOK),
        )
    }

    @Test
    fun `an unplanned week gets the nudge`() = runTest {
        assertEquals(NudgeRunResult.POSTED, runner.run())

        assertEquals(1, notifications.posted)
        assertEquals(today, store.lastRunDate.value)
        assertEquals(1, scheduler.reschedules)
        assertEquals(listOf(today to today.plusDays(6)), plan.ranges)
    }

    @Test
    fun `a fully planned week gets no nudge`() = runTest {
        plan.entries.value = fullWeek()

        assertEquals(NudgeRunResult.PLANNED, runner.run())

        assertEquals(0, notifications.posted)
        assertEquals(1, scheduler.reschedules)
    }

    @Test
    fun `one empty slot in the week is enough for the nudge`() = runTest {
        plan.entries.value = fullWeek().filterNot { it.slot.date == today.plusDays(6) && it.slot.mealType == MealType.LUNCH }

        assertEquals(NudgeRunResult.POSTED, runner.run())
    }

    @Test
    fun `fully planned counts only today and the 6 days after`() {
        val shifted = fullWeek().map { it.copy(slot = it.slot.copy(date = it.slot.date.plusDays(1))) }

        assertFalse(isWeekFullyPlanned(shifted, today))
        assertTrue(isWeekFullyPlanned(shifted, today.plusDays(1)))
        assertTrue(isWeekFullyPlanned(fullWeek() + shifted, today))
    }

    @Test
    fun `turned off, nothing runs`() = runTest {
        settings.settings.value = Settings(weeklyNudgeEnabled = false)

        assertEquals(NudgeRunResult.DISABLED, runner.run())

        assertEquals(0, notifications.posted)
        assertEquals(null, store.lastRunDate.value)
        assertEquals(1, scheduler.reschedules)
    }

    @Test
    fun `a day gets one nudge, even if the alarm goes off again`() = runTest {
        runner.run()

        assertEquals(NudgeRunResult.ALREADY_RAN, runner.run())

        assertEquals(1, notifications.posted)
        assertEquals(2, scheduler.reschedules)
    }

    @Test
    fun `with notifications blocked nothing is posted`() = runTest {
        notifications.allowed = false

        assertEquals(NudgeRunResult.BLOCKED, runner.run())

        assertEquals(0, notifications.posted)
    }

    @Test
    fun `the debug trigger posts even when off, already run and planned`() = runTest {
        settings.settings.value = Settings(weeklyNudgeEnabled = false)
        store.setLastRunDate(today.minusDays(7))
        plan.entries.value = fullWeek()

        assertEquals(NudgeRunResult.POSTED, runner.run(force = true))
        assertEquals(NudgeRunResult.POSTED, runner.run(force = true))

        assertEquals(2, notifications.posted)
        // It doesn't count as today's run: the real one still happens.
        assertEquals(today.minusDays(7), store.lastRunDate.value)
    }

    @Test
    fun `a run that times out reading the plan is retried that day and still reschedules`() = runTest {
        val stuck = object : PlanRepository by plan {
            override fun observeSlots(from: LocalDate, to: LocalDate): Flow<List<PlanEntry>> = flow { awaitCancellation() }
        }
        val stuckRunner = NudgeRunner(settings, stuck, store, notifications, scheduler, clock)

        val run = launch { stuckRunner.run() }
        runCurrent()
        assertTrue("the run is still waiting", run.isActive)
        run.cancelAndJoin()

        assertEquals(1, scheduler.reschedules)
        assertEquals(null, store.lastRunDate.value)
        assertEquals(NudgeRunResult.POSTED, runner.run())
    }
}
