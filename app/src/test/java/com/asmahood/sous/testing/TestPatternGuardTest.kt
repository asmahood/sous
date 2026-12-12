package com.asmahood.sous.testing

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Old test patterns that docs/TESTING.md rules out stay out of the test sources. */
@RunWith(SousJUnitRunner::class)
class TestPatternGuardTest {

    // Gradle runs unit tests from the module directory.
    private val sources = File("src/test")

    private fun offenders(under: File = sources, pattern: Regex): List<String> {
        assertTrue("Test sources not found at ${under.absolutePath}", under.isDirectory)
        return under.walk()
            .filter { it.isFile && it.extension in setOf("kt", "java") && it.name != "TestPatternGuardTest.kt" }
            .filter { pattern.containsMatchIn(it.readText()) }
            .map { it.relativeTo(sources).path }
            .sorted()
            .toList()
    }

    @Test
    fun `no test uses the v1 Compose test rules`() {
        val v1 = Regex(
            """^import androidx\.compose\.ui\.test\.(junit4\.(createComposeRule|createAndroidComposeRule|createEmptyComposeRule)|runComposeUiTest|runAndroidComposeUiTest|runEmptyComposeUiTest)\b""",
            RegexOption.MULTILINE,
        )
        val found = offenders(pattern = v1)
        assertTrue(
            "Import the v2 rules (androidx.compose.ui.test.junit4.v2 / androidx.compose.ui.test.v2), docs/TESTING.md rule 4: $found",
            found.isEmpty(),
        )
    }

    @Test
    fun `no UI test blocks the main thread with runBlocking`() {
        val ui = sources.walk().single { it.isDirectory && it.path.endsWith("com/asmahood/sous/ui".replace('/', File.separatorChar)) }
        val found = offenders(under = ui, pattern = Regex("""\brunBlocking\b"""))
        assertTrue("Use runTest instead of runBlocking, docs/TESTING.md rule 1: $found", found.isEmpty())
    }
}
