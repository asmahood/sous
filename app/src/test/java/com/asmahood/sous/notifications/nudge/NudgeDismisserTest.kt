package com.asmahood.sous.notifications.nudge

import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.plan.FakePlanRepository
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** A posted nudge goes away once the next 7 days are fully planned (#53 AC3). */
@RunWith(SousJUnitRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class NudgeDismisserTest {

    private val today = LocalDate.of(2026, 12, 13)
    private val days = MutableStateFlow(today)
    private val plan = FakePlanRepository()
    private val notifications = FakeNudgeNotifications()

    private fun entry(date: LocalDate, type: MealType) =
        PlanEntry(PlanSlot(date, type, SlotKind.COOK, mealId = 1), meal = null, dishes = emptyList())

    /** Lunch and dinner for each of the 7 days from [from]. */
    private fun week(from: LocalDate): List<PlanEntry> =
        (0L until 7).flatMap { offset -> MealType.entries.map { entry(from.plusDays(offset), it) } }

    private fun TestScope.start() =
        NudgeDismisser(plan, notifications, DayTicker { days }, backgroundScope).start()

    private fun runDismisser(block: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) {
        start()
        block()
    }

    @Test
    fun `filling the week takes the nudge away`() = runDismisser {
        assertEquals(0, notifications.cancelled)

        plan.entries.value = week(today)

        assertEquals(1, notifications.cancelled)
        assertEquals(today to today.plusDays(6), plan.ranges.last())
    }

    @Test
    fun `a partly planned week keeps the nudge`() = runDismisser {
        plan.entries.value = week(today).dropLast(1)
        plan.entries.value = week(today).drop(2)

        assertEquals(0, notifications.cancelled)
    }

    @Test
    fun `further changes to a planned week don't cancel again, but re-planning it does`() = runDismisser {
        plan.entries.value = week(today)
        plan.entries.value = week(today) + entry(today.plusDays(9), MealType.DINNER)
        assertEquals(1, notifications.cancelled)

        plan.entries.value = week(today).drop(1)
        plan.entries.value = week(today)

        assertEquals(2, notifications.cancelled)
    }

    @Test
    fun `the week moves on with the day`() = runDismisser {
        plan.entries.value = week(today.plusDays(1))
        assertEquals(0, notifications.cancelled)

        days.value = today.plusDays(1)

        assertEquals(1, notifications.cancelled)
        assertEquals(today.plusDays(1) to today.plusDays(7), plan.ranges.last())
    }
}
