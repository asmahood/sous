package com.asmahood.sous.ui.recipes

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import org.junit.Assert.assertEquals
import org.junit.Test

/** How a substitute's part amount reads on the recipe view (#30 AC2). */
class SubstitutePartAmountTest {

    private fun ingredient(name: String, baseUnit: BaseUnit = BaseUnit.EACH, each: String? = null) = Ingredient(
        id = 1, name = name, categoryId = 1, trackingMode = TrackingMode.EXACT, baseUnit = baseUnit,
        eachUnitName = each, usualLocation = Location.PANTRY, shelfLifeSource = ShelfLifeSource.SOUS_ESTIMATE,
    )

    @Test
    fun `a counted part whose name is its each unit isn't named twice`() {
        assertEquals("⅓ onion", partAmount(1.0 / 3, "each", ingredient("Onion", each = "onion")))
        assertEquals("2 onions", partAmount(2.0, "each", ingredient("Onion", each = "onion")))
        assertEquals("½ red onion", partAmount(0.5, "each", ingredient("Red onion", each = "onion")))
    }

    @Test
    fun `a counted part with another each unit names both`() {
        assertEquals("2 cans canned tomatoes", partAmount(2.0, "each", ingredient("Canned tomatoes", each = "can")))
        assertEquals("1 egg", partAmount(1.0, "each", ingredient("Egg")))
    }

    @Test
    fun `a measured part reads in its own unit`() {
        assertEquals("1 cup milk", partAmount(1.0, "cup", ingredient("Milk", BaseUnit.MILLILITRE)))
        assertEquals("2 tbsp soy sauce", partAmount(2.0, "tbsp", ingredient("Soy sauce", BaseUnit.MILLILITRE)))
    }
}
