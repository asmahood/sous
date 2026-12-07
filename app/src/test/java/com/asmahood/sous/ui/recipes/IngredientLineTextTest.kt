package com.asmahood.sous.ui.recipes

import com.asmahood.sous.engine.recipes.IngredientLineParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IngredientLineTextTest {

    private fun amount(line: String) = IngredientLineText.amount(IngredientLineParser.parse(line))

    @Test
    fun `amounts read as written, with kitchen fractions`() {
        assertEquals("2 clove", amount("2 cloves garlic"))
        assertEquals("1½ cup", amount("1 1/2 cups flour"))
        assertEquals("¼ tsp", amount("0.25 tsp salt"))
        assertEquals("500 g", amount("500g flour"))
        assertEquals("1.5 kg", amount("1½ kg potatoes"))
        assertEquals("1.33 kg", amount("1 1/3 kg potatoes"))
        assertEquals("1500 g", amount("1,500 g flour"))
        assertEquals("3", amount("3 eggs"))
    }

    @Test
    fun `a range shows both ends`() {
        assertEquals("2–3 tbsp", amount("2-3 tbsp oil"))
    }

    @Test
    fun `litres read as L`() {
        assertEquals("1 L", amount("1 litre stock"))
        assertEquals("250 ml", amount("250 ml milk"))
    }

    @Test
    fun `a line without an amount has none, which is to taste`() {
        assertNull(amount("salt to taste"))
        assertNull(amount("pepper"))
    }
}
