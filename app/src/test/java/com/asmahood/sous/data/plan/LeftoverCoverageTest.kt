package com.asmahood.sous.data.plan

import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.testing.SousJUnitRunner
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class LeftoverCoverageTest {

    private val today = LocalDate.of(2026, 12, 2)
    private fun dinner(days: Long) = SlotRef(today.plusDays(days), MealType.DINNER)
    private fun lunch(days: Long) = SlotRef(today.plusDays(days), MealType.LUNCH)

    @Test
    fun `claims take the source that goes off first`() {
        val sources = listOf(LeftoverSource(2.0, today.plusDays(10)), LeftoverSource(2.0, today.plusDays(1)))
        // Taking the long-lasting source for the first slot would leave nothing for the later one.
        val claims = listOf(LeftoverClaim(dinner(1), 2), LeftoverClaim(dinner(5), 2))

        val allocation = LeftoverCoverage.allocate(sources, claims)

        assertTrue(allocation.uncovered.isEmpty())
        assertEquals(listOf(0.0, 0.0), allocation.remaining)
    }

    @Test
    fun `a claim that doesn't fit takes nothing and later ones are still covered`() {
        val sources = listOf(LeftoverSource(3.0, today.plusDays(3)))
        val claims = listOf(LeftoverClaim(dinner(3), 1), LeftoverClaim(lunch(1), 1), LeftoverClaim(dinner(2), 2))

        // In slot order: lunch(1) takes 1, dinner(2) takes 2, dinner(3) finds nothing left.
        assertEquals(listOf(LeftoverClaim(dinner(3), 1)), LeftoverCoverage.uncovered(sources, claims))
        assertEquals(listOf(LeftoverClaim(lunch(1), 1), LeftoverClaim(dinner(2), 2)), LeftoverCoverage.covered(sources, claims))
    }

    @Test
    fun `sources past their last date or with no last date`() {
        val sources = listOf(LeftoverSource(2.0, today.plusDays(1)), LeftoverSource(1.0, null, frozen = true))

        assertEquals(listOf(LeftoverClaim(dinner(30), 2)), LeftoverCoverage.uncovered(sources, listOf(LeftoverClaim(dinner(30), 2))))
        assertTrue(LeftoverCoverage.uncovered(sources, listOf(LeftoverClaim(dinner(30), 1))).isEmpty())
    }

    @Test
    fun `available is the most whole portions a new slot can take without uncovering others`() {
        val sources = listOf(LeftoverSource(2.5, today.plusDays(2)), LeftoverSource(2.0, today.plusDays(9)))
        val claims = listOf(LeftoverClaim(dinner(4), 2))

        assertEquals(2, LeftoverCoverage.available(sources, claims, dinner(1)))
        assertEquals(0, LeftoverCoverage.available(sources, claims, dinner(5)))
        assertEquals(4, LeftoverCoverage.available(sources, emptyList(), dinner(1)))
        assertEquals(0, LeftoverCoverage.available(emptyList(), emptyList(), dinner(1)))
    }
}
