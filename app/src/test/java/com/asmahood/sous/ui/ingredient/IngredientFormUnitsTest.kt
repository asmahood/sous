package com.asmahood.sous.ui.ingredient

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class IngredientFormUnitsTest {

    @Test
    fun `weights and volumes of a counted ingredient read per item`() {
        listOf("g", "kg", "mg", "oz", "lb", "ml", "l", "tsp", "tbsp", "cup", "grams", "Cups").forEach {
            assertTrue(it, isPerEachUnit(it, BaseUnit.EACH))
        }
    }

    @Test
    fun `named units and other base units keep the usual way round`() {
        listOf("package", "slice", "fillet", "dozen").forEach { assertFalse(it, isPerEachUnit(it, BaseUnit.EACH)) }
        assertFalse(isPerEachUnit("cup", BaseUnit.GRAM))
        assertFalse(isPerEachUnit("g", BaseUnit.MILLILITRE))
    }

    @Test
    fun `a per-item unit shows the inverse of its factor`() {
        assertEquals(400.0, UnitRow("g", 0.0025, learned = false).shownAmount(BaseUnit.EACH), 1e-9)
        assertEquals("398", formatAmount(UnitRow("ml", 0.00251256281407035, learned = false).shownAmount(BaseUnit.EACH)))
        assertEquals(6.0, UnitRow("package", 6.0, learned = false).shownAmount(BaseUnit.EACH), 0.0)
        assertEquals(90.0, UnitRow("cup", 90.0, learned = false).shownAmount(BaseUnit.GRAM), 0.0)
    }

    @Test
    fun `the factor saved for an answer round-trips to what was typed`() {
        val factor = unitFactorFor("g", BaseUnit.EACH, 400.0)
        assertEquals(0.0025, factor, 1e-12)
        assertEquals(400.0, UnitRow("g", factor, learned = false).shownAmount(BaseUnit.EACH), 1e-9)
        assertEquals(6.0, unitFactorFor("package", BaseUnit.EACH, 6.0), 0.0)
        assertEquals(90.0, unitFactorFor("cup", BaseUnit.GRAM, 90.0), 0.0)
    }
}
