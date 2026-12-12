package com.asmahood.sous.ui.today

import com.asmahood.sous.testing.SousJUnitRunner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Runs on virtual time. */
@RunWith(SousJUnitRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class StartedNowWhileSubscribedTest {

    private var starts = 0
    private var active = false

    private val upstream = flow {
        starts++
        active = true
        try {
            emit(starts)
            awaitCancellation()
        } finally {
            active = false
        }
    }

    private fun TestScope.shared() = upstream.stateIn(backgroundScope, startedNowWhileSubscribed(5_000), 0)

    @Test
    fun `starts before anything subscribes`() = runTest {
        val state = shared()
        runCurrent()

        assertEquals(1, state.value)
        assertEquals(true, active)
    }

    @Test
    fun `stops after the timeout when nothing subscribes, keeping the value`() = runTest {
        val state = shared()
        advanceTimeBy(4_999)
        assertEquals(true, active)

        advanceTimeBy(2)

        assertEquals(false, active)
        assertEquals(1, state.value)
    }

    @Test
    fun `a subscriber within the timeout keeps it running, then it stops after the last leaves`() = runTest {
        val state = shared()
        runCurrent()
        val subscriber = launch { state.collect {} }
        advanceTimeBy(10_000)
        assertEquals(true, active)
        assertEquals(1, starts)

        subscriber.cancelAndJoin()
        advanceTimeBy(5_001)

        assertEquals(false, active)
    }

    @Test
    fun `a subscriber after a stop starts it again`() = runTest {
        val state = shared()
        advanceTimeBy(5_001)

        val subscriber = launch { state.collect {} }
        runCurrent()

        assertEquals(2, starts)
        assertEquals(2, state.value)
        subscriber.cancelAndJoin()
    }
}
