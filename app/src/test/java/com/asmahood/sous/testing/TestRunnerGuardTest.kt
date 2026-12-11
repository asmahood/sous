package com.asmahood.sous.testing

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every Robolectric test runs under [SousTestRunner], which gives it a per-test time limit.
 * `RobolectricTestRunner` and `AndroidJUnit4` (which delegates to it) would skip the limit.
 */
class TestRunnerGuardTest {

    @Test
    fun `no test uses RobolectricTestRunner or AndroidJUnit4 directly`() {
        // Gradle runs unit tests from the module directory.
        val sources = File("src/test")
        assertTrue("Test sources not found at ${sources.absolutePath}", sources.isDirectory)

        val bypassing = Regex("""@RunWith\(\s*(RobolectricTestRunner|AndroidJUnit4)::class""")
        val offenders = sources.walk()
            .filter { it.isFile && it.extension in setOf("kt", "java") }
            .filter { bypassing.containsMatchIn(it.readText()) }
            .map { it.relativeTo(sources).path }
            .sorted()
            .toList()

        assertTrue(
            "Use @RunWith(SousTestRunner::class) instead, so the test has a time limit: $offenders",
            offenders.isEmpty(),
        )
    }
}
