package com.asmahood.sous.data.plan

import java.time.LocalDate
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Running the day rollover on start and at each new day. */
@RunWith(RobolectricTestRunner::class)
class DayRolloverRunnerTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `rolls over on start and again each new day, after a failure too, once however often it is started`() = runBlocking {
        val runner = DayRolloverRunner(rollover, { days }, scope)
        runner.start()
        runner.start()
        withTimeout(5.seconds) { calls.first { it == 1 } }

        days.value = days.value.plusDays(1)
        withTimeout(5.seconds) { calls.first { it == 2 } }
        days.value = days.value.plusDays(1)
        withTimeout(5.seconds) { calls.first { it == 3 } }
        assertEquals(3, calls.value)
    }
}
