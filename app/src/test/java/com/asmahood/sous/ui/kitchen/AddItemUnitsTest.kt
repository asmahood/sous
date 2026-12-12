package com.asmahood.sous.ui.kitchen

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class AddItemUnitsTest {

    private fun ingredient(baseUnit: BaseUnit, eachUnitName: String? = null) = Ingredient(
        id = 1,
        name = "Thing",
        categoryId = 1,
        trackingMode = TrackingMode.EXACT,
        baseUnit = baseUnit,
        eachUnitName = eachUnitName,
        usualLocation = Location.PANTRY,
        shelfLifeSource = ShelfLifeSource.CUSTOM,
    )

    @Test
    fun `a gram ingredient takes the mass units`() {
        assertEquals(listOf("g", "mg", "kg", "oz", "lb"), addItemUnits(ingredient(BaseUnit.GRAM), emptyList()))
    }

    @Test
    fun `a millilitre ingredient takes the volume units`() {
        assertEquals(
            listOf("ml", "l", "tsp", "tbsp", "cup"),
            addItemUnits(ingredient(BaseUnit.MILLILITRE), emptyList()),
        )
    }

    @Test
    fun `a density unit adds the other volumes, and named units follow, each once`() {
        val flour = ingredient(BaseUnit.GRAM)
        val units = listOf(IngredientUnit(1, 1, "ml", 0.53), IngredientUnit(2, 1, "Cups", 130.0), IngredientUnit(3, 1, "scoop", 30.0))

        assertEquals(
            listOf("g", "mg", "kg", "oz", "lb", "ml", "l", "tsp", "tbsp", "cup", "scoop"),
            addItemUnits(flour, units),
        )
    }

    @Test
    fun `an each ingredient takes its each unit, or a plain count without one`() {
        assertEquals(listOf("egg"), addItemUnits(ingredient(BaseUnit.EACH, "egg"), emptyList()))
        assertEquals(listOf(null), addItemUnits(ingredient(BaseUnit.EACH), emptyList()))
        assertEquals(
            listOf("egg", "dozen"),
            addItemUnits(ingredient(BaseUnit.EACH, "egg"), listOf(IngredientUnit(1, 1, "dozen", 12.0))),
        )
    }

    @Test
    fun `amounts are positive numbers with a point or a comma`() {
        assertEquals(1.5, parseAmount(" 1,5 ")!!, 0.0)
        assertEquals(0.25, parseAmount(".25")!!, 0.0)
        listOf("", "0", "-1", "abc", "1.2.3", "NaN", "Infinity").forEach { assertNull(it, parseAmount(it)) }
    }
}
