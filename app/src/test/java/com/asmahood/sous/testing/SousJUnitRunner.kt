package com.asmahood.sous.testing

import java.util.concurrent.TimeUnit
import org.junit.rules.Timeout
import org.junit.runners.BlockJUnit4ClassRunner
import org.junit.runners.model.FrameworkMethod
import org.junit.runners.model.Statement

/**
 * The runner for every plain JVM test (no Robolectric): JUnit's default runner plus a per-test time
 * limit, so a hung test fails with a `TestTimedOutException` that names it instead of stalling the
 * build.
 *
 * The limit wraps the whole test: its rules (such as [MainDispatcherRule]), `@Before`, the body and
 * `@After` all run together on one thread that JUnit's [Timeout] starts. That thread is why
 * Robolectric tests use [SousTestRunner] instead. At the limit the test fails, with the stack of
 * where it was stuck, and its thread is interrupted, which stops a blocked `runBlocking`, wait or sleep. A busy loop keeps its (daemon)
 * thread spinning, but the test still fails and the run moves on.
 *
 * Use it as `@RunWith(SousJUnitRunner::class)`; TestRunnerGuardTest fails on a test class without
 * this runner or [SousTestRunner].
 */
open class SousJUnitRunner(testClass: Class<*>) : BlockJUnit4ClassRunner(testClass) {
    /** The per-test limit. */
    protected open val timeoutMillis: Long = TimeUnit.SECONDS.toMillis(60)

    override fun methodBlock(method: FrameworkMethod): Statement =
        Timeout.builder()
            .withTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
            .build()
            .apply(super.methodBlock(method), describeChild(method))
}
