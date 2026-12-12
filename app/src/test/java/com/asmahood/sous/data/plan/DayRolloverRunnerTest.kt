package com.asmahood.sous.data.plan

import com.asmahood.sous.testing.SousTestRunner
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Running the day rollover on start and at each new day. */
@RunWith(SousTestRunner::class)
class DayRolloverRunnerTest {

    private val days = MutableStateFlow(LocalDate.of(2026, 12, 2))
    private val calls = MutableStateFlow(0)

    /** Counts rollovers; the first one fails. */
    private val rollover = object : DayRollover {
        override suspend fun rollOver(): List<RolledSlot> {
            calls.value += 1
            if (calls.value == 1) error("database busy")
            return emptyList()
        }

        override fun observeMissedMeals(): Flow<List<PlanEntry>> = error("not used")

        override suspend fun correctNotEaten(slot: SlotRef): NotEatenResult = error("not used")
    }

    @Test
    fun `rolls over on start and again each new day, after a failure too, once however often it is started`() = runTest {
        val runner = DayRolloverRunner(rollover, { days }, backgroundScope)
        runner.start()
        runner.start()
        calls.first { it == 1 }

        days.value = days.value.plusDays(1)
        calls.first { it == 2 }
        days.value = days.value.plusDays(1)
        calls.first { it == 3 }
        assertEquals(3, calls.value)
    }
}
