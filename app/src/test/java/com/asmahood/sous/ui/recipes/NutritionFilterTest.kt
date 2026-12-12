package com.asmahood.sous.ui.recipes

import com.asmahood.sous.engine.nutrition.NutritionBadge.CAUTION_SODIUM
import com.asmahood.sous.engine.nutrition.NutritionBadge.CAUTION_SUGARS
import com.asmahood.sous.engine.nutrition.NutritionBadge.HIGH_CALCIUM
import com.asmahood.sous.engine.nutrition.NutritionBadge.HIGH_FIBRE
import com.asmahood.sous.engine.nutrition.NutritionBadge.HIGH_IRON
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** [NutritionFilter] on its own (#68 AC1). */
@RunWith(SousJUnitRunner::class)
class NutritionFilterTest {

    @Test
    fun `an empty filter matches everything`() {
        assertFalse(NutritionFilter().isSet)
        assertTrue(NutritionFilter().matches(emptyList()))
        assertTrue(NutritionFilter().matches(listOf(HIGH_FIBRE, CAUTION_SODIUM)))
    }

    @Test
    fun `toggle puts each badge in the set for its kind and takes it out again`() {
        val filter = NutritionFilter().toggle(HIGH_FIBRE).toggle(CAUTION_SODIUM).toggle(HIGH_IRON)

        assertEquals(NutritionFilter(highIn = setOf(HIGH_FIBRE, HIGH_IRON), exclude = setOf(CAUTION_SODIUM)), filter)
        assertEquals(NutritionFilter(highIn = setOf(HIGH_IRON)), filter.toggle(HIGH_FIBRE).toggle(CAUTION_SODIUM))
    }

    @Test
    fun `picks list High in first, in badge order`() {
        val filter = NutritionFilter(highIn = setOf(HIGH_CALCIUM, HIGH_FIBRE), exclude = setOf(CAUTION_SUGARS, CAUTION_SODIUM))

        assertEquals(listOf(HIGH_FIBRE, HIGH_CALCIUM, CAUTION_SODIUM, CAUTION_SUGARS), filter.picks)
        assertTrue(filter.isPicked(CAUTION_SUGARS))
        assertFalse(filter.isPicked(HIGH_IRON))
    }

    @Test
    fun `matches needs any High in pick and no excluded caution`() {
        val filter = NutritionFilter(highIn = setOf(HIGH_FIBRE, HIGH_IRON), exclude = setOf(CAUTION_SODIUM))

        assertTrue(filter.matches(listOf(HIGH_IRON, HIGH_CALCIUM, CAUTION_SUGARS)))
        assertFalse(filter.matches(listOf(HIGH_CALCIUM)))
        assertFalse(filter.matches(listOf(HIGH_FIBRE, CAUTION_SODIUM)))
        assertFalse(filter.matches(emptyList()))
        assertTrue(NutritionFilter(exclude = setOf(CAUTION_SODIUM)).matches(emptyList()))
    }

    @Test
    fun `badges of the wrong kind are rejected`() {
        assertThrows(IllegalArgumentException::class.java) { NutritionFilter(highIn = setOf(CAUTION_SODIUM)) }
        assertThrows(IllegalArgumentException::class.java) { NutritionFilter(exclude = setOf(HIGH_FIBRE)) }
    }

    @Test
    fun `fromNames drops unknown names and names of the wrong kind`() {
        assertEquals(
            NutritionFilter(highIn = setOf(HIGH_FIBRE), exclude = setOf(CAUTION_SODIUM)),
            NutritionFilter.fromNames(arrayOf("HIGH_FIBRE", "CAUTION_SUGARS", "NOPE"), arrayOf("CAUTION_SODIUM", "HIGH_IRON")),
        )
    }
}
