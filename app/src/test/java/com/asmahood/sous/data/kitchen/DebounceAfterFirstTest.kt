package com.asmahood.sous.data.kitchen

import com.asmahood.sous.testing.SousJUnitRunner
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Runs on virtual time: emission times are exact. */
@RunWith(SousJUnitRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class DebounceAfterFirstTest {

    /**
     * 1 at 0 ms; a burst of 2, 3 at 10 and 20 ms; 4 alone at 500 ms. Stays open a while after,
     * since debounce passes the last value at once when its source completes.
     */
    private val source = flow {
        emit(1)
        delay(10)
        emit(2)
        delay(10)
        emit(3)
        delay(480)
        emit(4)
        delay(1_000)
    }

    private fun TestScope.timed() = source.debounceAfterFirst(150.milliseconds).map { it to currentTime }

    @Test
    fun `the first value passes at once and later bursts become one`() = runTest {
        assertEquals(listOf(1 to 0L, 3 to 170L, 4 to 650L), timed().toList())
    }

    @Test
    fun `each collection passes its own first value at once`() = runTest {
        timed().toList()
        val start = currentTime

        val again = timed().toList()

        assertEquals(1 to start, again.first())
    }
}
