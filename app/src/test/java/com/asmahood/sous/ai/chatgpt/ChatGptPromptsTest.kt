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
        assertTrue(text.contains("\"prep_minutes\": 10, \"cook_minutes\": 20"))
        assertTrue(text.contains("estimate rather than leave one out"))
        // Placeholder names in the example, so none is copied into an idea.
        assertTrue(text.contains("\"name\": \"Name\""))
        assertTrue(text.contains("\"200 g A\""))
        assertTrue(prompt.images.isEmpty())
    }

    private fun ideas(type: RecipeType) = ChatGptPrompts.recipes(
        RecipeIdeasRequest(type, cuisine = null, maxMinutes = null, portions = 2, mustUse = emptyList(), inventory = emptyList(), avoidNames = emptyList()),
    ).text

    @Test
    fun `snack ideas ask for snack-sized servings made on their own, smoothies and protein scoops included (#371)`() {
        val text = ideas(RecipeType.SNACK)
        assertTrue(text.startsWith("Suggest up to 3 new snack recipes that use what is in this kitchen."))
        assertTrue(text.contains("A snack is made on its own, not as part of a meal: each portion is one snack-sized serving"))
        assertTrue(text.contains("smoothies and shakes count as snacks, and a scoop of protein powder is a fine amount."))
        assertTrue(text.contains("\"type\" is snack."))
        assertTrue(text.contains("\"type\": \"snack\""))
    }

    @Test
    fun `dessert ideas ask for dessert servings made on their own (#371)`() {
        val text = ideas(RecipeType.DESSERT)
        assertTrue(text.startsWith("Suggest up to 3 new dessert recipes"))
        assertTrue(text.contains("A dessert is made on its own, not as part of a meal: each portion is one snack-sized serving.\n"))
        assertFalse(text.contains("smoothies"))
        assertTrue(text.contains("\"type\": \"dessert\""))
    }

    @Test
    fun `main and side ideas read as before, with no snack wording (#371)`() {
        listOf(RecipeType.MAIN to "main", RecipeType.SIDE to "side").forEach { (type, word) ->
            val text = ideas(type)
            assertTrue(text.startsWith("Suggest up to 3 new $word dish recipes that use what is in this kitchen.\n\n"))
            assertFalse(text.contains("snack-sized"))
        }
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

    @Test
    fun `photos ask for a best guess rated low rather than a field left out`() {
        val text = ChatGptPrompts.photos(PhotoExtractRequest(listOf(byteArrayOf(1)))).text
        assertFalse(text.contains("Leave out a field you can't read"))
        assertTrue(text.contains("give your best guess"))
        assertTrue(text.contains("rate it low"))
        assertTrue(text.contains("only when the page has nothing at all to go on"))
        assertTrue(text.contains("rate every field you give"))
        assertTrue(text.contains("\"times\": 0.5"))
    }

    @Test
    fun `photos keep prep and cook times apart, with a total only when that's all there is`() {
        val text = ChatGptPrompts.photos(PhotoExtractRequest(listOf(byteArrayOf(1)))).text
        assertTrue(text.contains("\"prep_minutes\": 10, \"cook_minutes\": 20"))
        assertTrue(text.contains("give \"minutes\" only when it gives just a total time"))
        // Placeholder names in the example, so none is copied into the recipe.
        assertTrue(text.contains("\"name\": \"Name\""))
        assertTrue(text.contains("\"200 g A\""))
        assertTrue(text.contains("\"cuisine\": \"Cuisine\""))
    }
}
