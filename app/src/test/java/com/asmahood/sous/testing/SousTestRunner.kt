package com.asmahood.sous.testing

import java.util.concurrent.TimeUnit
import org.junit.runners.model.FrameworkMethod
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.internal.SandboxTestRunner
import org.robolectric.junit.rules.TimeoutRule

/**
 * The runner for every Robolectric test: [RobolectricTestRunner] plus a per-test time limit, so a
 * hung test fails with a `TestTimedOutException` that names it instead of stalling the build.
 *
 * The limit wraps the whole test, outside its rules, `@Before` and `@After`; the sandbox and
 * application setup run before it starts. It uses Robolectric's [TimeoutRule], not JUnit's
 * `Timeout`, which runs the test on another thread (Robolectric needs the test on its main
 * thread). [TimeoutRule] interrupts the test thread at the limit, which stops a blocked
 * `runBlocking`, wait or sleep but not a busy loop; the Gradle test task's `timeout` is the
 * backstop for those. The slowest test on CI takes about 5 s, so 60 s leaves plenty of room.
 *
 * Use it as `@RunWith(SousTestRunner::class)`; plain JVM tests use [SousJUnitRunner].
 * TestRunnerGuardTest fails on a test class with neither, such as one that uses
 * `RobolectricTestRunner` or `AndroidJUnit4` directly.
 */
open class SousTestRunner(testClass: Class<*>) : RobolectricTestRunner(testClass) {
    /** The per-test limit. */
    protected open val timeoutMillis: Long = TimeUnit.SECONDS.toMillis(60)

    override fun getHelperTestRunner(bootstrappedTestClass: Class<*>): SandboxTestRunner.HelperTestRunner {
        val limit = timeoutMillis
        return object : RobolectricTestRunner.HelperTestRunner(bootstrappedTestClass) {
            override fun methodBlock(method: FrameworkMethod): Statement =
                TimeoutRule.millis(limit).apply(super.methodBlock(method), describeChild(method))
        }
    }
}
