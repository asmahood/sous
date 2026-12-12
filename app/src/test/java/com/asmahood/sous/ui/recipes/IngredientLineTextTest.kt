package com.asmahood.sous.ui.recipes

import com.asmahood.sous.engine.recipes.IngredientLineParser
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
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

    private fun optional(text: String) = IngredientLineParser.parse(text).optional

    @Test
    fun `marking a line optional appends the marker the parser reads`() {
        val text = IngredientLineText.withOptional("2 tbsp cilantro, chopped ", optional = true)

        assertEquals("2 tbsp cilantro, chopped (optional)", text)
        val parsed = IngredientLineParser.parse(text)
        assertTrue(parsed.optional)
        assertEquals("cilantro", parsed.ingredient)
        assertEquals("chopped", parsed.prepNote)
    }

    @Test
    fun `unmarking removes the optional note wherever it was written`() {
        val cases = mapOf(
            "2 tbsp cilantro (optional)" to "2 tbsp cilantro",
            "2 tbsp cilantro, optional" to "2 tbsp cilantro",
            "2 tbsp cilantro, Optional, chopped" to "2 tbsp cilantro, chopped",
            "2 tbsp cilantro, chopped, optional" to "2 tbsp cilantro, chopped",
            "2 tbsp cilantro (optional, chopped)" to "2 tbsp cilantro (chopped)",
            "2 tbsp cilantro (chopped, OPTIONAL)" to "2 tbsp cilantro (chopped)",
            "2 tbsp cilantro (Optional) (chopped)" to "2 tbsp cilantro (chopped)",
            "2 tbsp (optional) cilantro" to "2 tbsp cilantro",
        )
        for ((text, expected) in cases) {
            val unmarked = IngredientLineText.withOptional(text, optional = false)
            assertEquals(text, expected, unmarked)
            assertFalse(text, optional(unmarked))
            assertEquals(text, IngredientLineParser.parse(text).ingredient, IngredientLineParser.parse(unmarked).ingredient)
            assertEquals(text, IngredientLineParser.parse(text).prepNote, IngredientLineParser.parse(unmarked).prepNote)
        }
    }

    @Test
    fun `a line already in the asked-for state, or blank, is left as it is`() {
        assertEquals("salt", IngredientLineText.withOptional("salt", optional = false))
        assertEquals("salt (optional)", IngredientLineText.withOptional("salt (optional)", optional = true))
        assertEquals("salt, optional", IngredientLineText.withOptional("salt, optional", optional = true))
        assertEquals("", IngredientLineText.withOptional("", optional = true))
        assertEquals("  ", IngredientLineText.withOptional("  ", optional = true))
    }

    @Test
    fun `marking and unmarking gives the line back`() {
        val text = "1 cup peas, thawed"
        assertEquals(text, IngredientLineText.withOptional(IngredientLineText.withOptional(text, true), false))
    }
}
