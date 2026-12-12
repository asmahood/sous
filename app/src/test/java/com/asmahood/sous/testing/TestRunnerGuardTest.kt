package com.asmahood.sous.testing

import java.io.File
import java.lang.reflect.Modifier
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Every test class runs under [SousTestRunner] (Robolectric) or [SousJUnitRunner] (plain JVM), each
 * of which gives every test a time limit. A class with no `@RunWith`, or with another runner such as
 * `RobolectricTestRunner` or `AndroidJUnit4`, would only have `runTest`'s timeout and the Gradle
 * task's backstop.
 */
@RunWith(SousJUnitRunner::class)
class TestRunnerGuardTest {

    @Test
    fun `every test class runs under SousTestRunner or SousJUnitRunner`() {
        val location = checkNotNull(TestRunnerGuardTest::class.java.protectionDomain?.codeSource?.location)
        val classesDir = File(location.toURI())
        assertTrue("Compiled test classes not found at $classesDir", classesDir.isDirectory)

        val testClasses = classesDir.walk()
            .filter { it.isFile && it.extension == "class" }
            .map { it.relativeTo(classesDir).path.removeSuffix(".class").replace(File.separatorChar, '.') }
            .mapNotNull { name -> loadOrNull(name) }
            .filter { it.isConcrete() && it.hasTests() }
            .toList()
        assertTrue("Found no test classes under $classesDir", TestRunnerGuardTest::class.java in testClasses)

        val offenders = testClasses
            .filterNot { cls -> cls.getAnnotation(RunWith::class.java)?.value?.java.isLimitedRunner() }
            .map { it.name }
            .sorted()

        assertTrue(
            "Add @RunWith(SousTestRunner::class) for a Robolectric test or @RunWith(SousJUnitRunner::class) " +
                "otherwise, so each test has a time limit: $offenders",
            offenders.isEmpty(),
        )
    }

    private fun loadOrNull(name: String): Class<*>? = try {
        Class.forName(name, false, javaClass.classLoader)
    } catch (_: LinkageError) {
        null
    } catch (_: ClassNotFoundException) {
        null
    }

    private fun Class<*>.isConcrete() = !isInterface && !isAnnotation && !Modifier.isAbstract(modifiers)

    private fun Class<*>.hasTests(): Boolean = try {
        generateSequence(this) { it.superclass }.any { cls ->
            cls.declaredMethods.any { it.isAnnotationPresent(Test::class.java) }
        }
    } catch (_: LinkageError) {
        false
    }

    private fun Class<*>?.isLimitedRunner() = this != null &&
        (SousTestRunner::class.java.isAssignableFrom(this) || SousJUnitRunner::class.java.isAssignableFrom(this))
}
