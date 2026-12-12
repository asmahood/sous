package com.asmahood.sous.testing

import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.JUnitCore
import org.junit.runner.Request
import org.junit.runner.RunWith
import org.junit.runners.model.TestTimedOutException

/** [SousJUnitRunner] fails a hung test at its limit, naming it, and leaves the other tests alone. */
@RunWith(SousJUnitRunner::class)
class SousJUnitRunnerTest {

    @Test
    fun `a hung test fails with a timeout that names it, even in a busy loop, and a quick one passes`() {
        System.setProperty(ARMED, "true")
        val result = try {
            JUnitCore().run(Request.runner(ShortTimeoutRunner(Fixture::class.java)))
        } finally {
            // Ends the busy loop, whose thread the runner had to leave behind.
            System.clearProperty(ARMED)
        }

        assertEquals(4, result.runCount)
        val failures = result.failures.associateBy { it.description.methodName }
        assertEquals(setOf("waitsOnALatch", "runBlockingNeverCompletes", "spinsInABusyLoop"), failures.keys)
        failures.values.forEach { failure ->
            assertTrue(
                "${failure.description} failed with ${failure.exception}",
                failure.exception is TestTimedOutException,
            )
            assertEquals(Fixture::class.java.name, failure.description.className)
        }
    }

    /** [SousJUnitRunner] with a 1 s limit, so the test above doesn't wait a minute. */
    class ShortTimeoutRunner(testClass: Class<*>) : SousJUnitRunner(testClass) {
        override val timeoutMillis: Long get() = 1_000
    }

    /** Hangs only when [SousJUnitRunnerTest] sets [ARMED]; run on its own, every test returns at once. */
    @RunWith(ShortTimeoutRunner::class)
    class Fixture {
        private val armed get() = System.getProperty(ARMED) == "true"

        @Test
        fun waitsOnALatch() {
            if (armed) CountDownLatch(1).await()
        }

        @Test
        fun runBlockingNeverCompletes() {
            if (armed) runBlocking { CompletableDeferred<Unit>().await() }
        }

        @Test
        fun spinsInABusyLoop() {
            while (armed) Thread.onSpinWait()
        }

        @Test
        fun finishesInTime() = Unit
    }

    private companion object {
        const val ARMED = "sous.test.SousJUnitRunnerTest.armed"
    }
}
