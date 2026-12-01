package com.asmahood.sous.engine

import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

/**
 * Proves the engine test stack is wired: JUnit 5 runs the test, Kotest supplies
 * assertions and property-based generators. Replace once real engine code lands.
 */
class TestStackSmokeTest {

    @Test
    fun `kotest assertions run under junit 5`() {
        (2 + 2) shouldBe 4
    }

    @Test
    fun `kotest property checks run under junit 5`() = runBlocking<Unit> {
        checkAll(Arb.int(), Arb.int()) { a, b ->
            (a + b) shouldBe (b + a)
        }
    }
}
