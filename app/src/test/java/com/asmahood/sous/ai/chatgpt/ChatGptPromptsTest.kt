package com.asmahood.sous.ai.chatgpt

import com.asmahood.sous.ai.IngredientAmount
import com.asmahood.sous.ai.InventoryLine
import com.asmahood.sous.ai.PhotoExtractRequest
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.ai.nano.NanoPrompts
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class ChatGptPromptsTest {

    @Test
    fun `substitutes say what the on-device prompt says`() {
        val request = SubstituteRequest(IngredientAmount("Buttermilk", 1.0, "cup"), "Pancakes", DishRole.MAIN, listOf("Milk"))
        assertEquals(NanoPrompts.substitutes(request).text, ChatGptPrompts.substitutes(request).text)
    }

    @Test
    fun `recipe ideas carry the kitchen with use-soon marked, the constraints and the names to avoid`() {
        val prompt = ChatGptPrompts.recipes(
            RecipeIdeasRequest(
                type = RecipeType.SIDE,
                cuisine = "Italian",
                maxMinutes = 25,
                portions = 4,
                mustUse = listOf("Zucchini"),
                inventory = listOf(InventoryLine("Zucchini", 2.0, null, useSoon = true), InventoryLine("Rice", 500.0, "g")),
                avoidNames = listOf("Zucchini fritters"),
            ),
        )
        val text = prompt.text
        assertTrue(text.contains("- Zucchini (2), use soon"))
        assertTrue(text.contains("- Rice (500 g)\n"))
        assertTrue(text.contains("must use: Zucchini"))
        assertTrue(text.contains("Cuisine: Italian"))
        assertTrue(text.contains("at most 25 minutes"))
        assertTrue(text.contains("Portions: 4"))
        assertTrue(text.contains("do not repeat them: Zucchini fritters"))
        assertTrue(text.contains("\"type\": \"side\""))
        assertTrue(prompt.images.isEmpty())
    }

    @Test
    fun `photos send every page as an image and ask for confidence`() {
        val pages = listOf(byteArrayOf(1), byteArrayOf(2))
        val prompt = ChatGptPrompts.photos(PhotoExtractRequest(pages))
        assertEquals(2, prompt.images.size)
        assertTrue(prompt.text.contains("2 photo(s)"))
        assertTrue(prompt.text.contains("\"confidence\""))
        assertFalse(prompt.text.contains("Zucchini"))
        assertEquals("data:image/jpeg;base64,AQ==", ChatGptPrompts.dataUrl(byteArrayOf(1)))
    }
}
