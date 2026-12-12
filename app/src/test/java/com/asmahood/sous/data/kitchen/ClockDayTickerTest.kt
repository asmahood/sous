package com.asmahood.sous.data.kitchen

import com.asmahood.sous.testing.SousJUnitRunner
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class ClockDayTickerTest {

    /** A clock that moves with the test's virtual time, from [start], in a zone the test can change. */
    private class VirtualClock(private val scope: TestScope, private val start: Instant, var zoneId: ZoneId) : Clock() {
        override fun getZone(): ZoneId = zoneId
        override fun withZone(zone: ZoneId): Clock = VirtualClock(scope, start, zone)
        override fun instant(): Instant = start.plusMillis(scope.testScheduler.currentTime)
    }

    @Test
    fun `emits today, then the next day just after local midnight`() = runTest {
        val clock = VirtualClock(this, Instant.parse("2026-12-02T23:59:30Z"), ZoneOffset.UTC)
        val days = mutableListOf<LocalDate>()
        val job = launch { ClockDayTicker(clock).days().toList(days) }

        runCurrent()
        assertEquals(listOf(LocalDate.of(2026, 12, 2)), days)

        advanceTimeBy(29.seconds)
        runCurrent()
        assertEquals(1, days.size)

        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(listOf(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 3)), days)
        job.cancel()
    }

    @Test
    fun `a zone change that moves the date is picked up within a minute`() = runTest {
        val clock = VirtualClock(this, Instant.parse("2026-12-02T20:00:00Z"), ZoneOffset.UTC)
        val days = mutableListOf<LocalDate>()
        val job = launch { ClockDayTicker(clock).days().toList(days) }
        runCurrent()

        clock.zoneId = ZoneId.of("Asia/Tokyo") // already Dec 3 there
        advanceTimeBy(ClockDayTicker.MAX_WAIT + 1.seconds)
        runCurrent()

        assertEquals(listOf(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 3)), days)
        job.cancel()
    }

    @Test
    fun `waits at most a minute at a time but only emits on a new day`() = runTest {
        val clock = VirtualClock(this, Instant.parse("2026-12-02T08:00:00Z"), ZoneOffset.UTC)
        val days = mutableListOf<LocalDate>()
        val job = launch { ClockDayTicker(clock).days().toList(days) }

        advanceTimeBy(90.minutes)
        runCurrent()

        assertEquals(listOf(LocalDate.of(2026, 12, 2)), days)
        job.cancel()
    }
}
