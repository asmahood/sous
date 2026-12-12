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

/** [SousTestRunner] fails a hung test at its limit, naming it, and leaves the other tests alone. */
@RunWith(SousJUnitRunner::class)
class SousTestRunnerTest {

    @Test
    fun `a hung test fails with a timeout that names it, and a quick one passes`() {
        System.setProperty(ARMED, "true")
        val result = try {
            JUnitCore().run(Request.runner(ShortTimeoutRunner(Fixture::class.java)))
        } finally {
            System.clearProperty(ARMED)
        }

        assertEquals(3, result.runCount)
        val failures = result.failures.associateBy { it.description.methodName }
        assertEquals(setOf("waitsOnALatch", "runBlockingNeverCompletes"), failures.keys)
        failures.values.forEach { failure ->
            assertTrue(
                "${failure.description} failed with ${failure.exception}",
                failure.exception is TestTimedOutException,
            )
            assertEquals(Fixture::class.java.name, failure.description.className)
        }
    }

    /** [SousTestRunner] with a 1 s limit, so the test above doesn't wait a minute. */
    class ShortTimeoutRunner(testClass: Class<*>) : SousTestRunner(testClass) {
        override val timeoutMillis: Long get() = 1_000
    }

    /**
     * Hangs only when [SousTestRunnerTest] sets [ARMED] (system properties cross Robolectric's
     * class loader); when Gradle runs this class on its own, every test returns at once.
     */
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
        fun finishesInTime() = Unit
    }

    private companion object {
        const val ARMED = "sous.test.SousTestRunnerTest.armed"
    }
}
