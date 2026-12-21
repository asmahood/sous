package com.asmahood.sous.ai.nano

import com.asmahood.sous.ai.IngredientAmount
import com.asmahood.sous.ai.RubRequest
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class NanoPromptsTest {

    @Test
    fun `the substitutes prompt names the missing ingredient, the stock, the count and the JSON shape`() {
        val prompt = NanoPrompts.substitutes(
            SubstituteRequest(
                missing = IngredientAmount("Sour cream", 120.0, "g"),
                recipeName = "Chili",
                dishRole = DishRole.MAIN,
                inStock = listOf("Greek yogurt", "Lime", "Cream cheese"),
                maxSuggestions = 2,
            ),
        ).text
        listOf("Sour cream (120 g)", "Chili (main dish)", "Greek yogurt, Lime, Cream cheese", "up to 2", "\"substitutes\"", "\"for\"", "\"parts\"", "\"amount\"", "\"note\"", "two or three used together")
            .forEach { assertTrue("missing $it in:\n$prompt", prompt.contains(it)) }
    }

    @Test
    fun `an amount to taste is left out, and a fraction kept`() {
        val base = SubstituteRequest(IngredientAmount("Salt"), "Soup", DishRole.SIDE, listOf("Soy sauce"))
        assertTrue(NanoPrompts.substitutes(base).text.contains("Missing ingredient: Salt\n"))
        val half = base.copy(missing = IngredientAmount("Salt", 0.5, "tsp"))
        assertTrue(NanoPrompts.substitutes(half).text.contains("Salt (0.5 tsp)"))
    }

    @Test
    fun `the rubs prompt names the protein, the stock, what to avoid and the JSON shape`() {
        val prompt = NanoPrompts.rubs(
            RubRequest(
                protein = Protein.PORK,
                baseCuisine = "Mexican",
                chosenCuisine = "Korean",
                inStock = listOf("Gochujang", "Sesame oil"),
                avoidNames = listOf("Bulgogi marinade"),
            ),
        ).text
        listOf("For: pork", "Mexican", "Cuisine for the ideas: Korean", "Gochujang, Sesame oil", "do not repeat: Bulgogi marinade", "\"recipes\"", "\"suits\"")
            .forEach { assertTrue("missing $it in:\n$prompt", prompt.contains(it)) }
    }

    @Test
    fun `the rubs prompt asks for one ingredient per line and none twice (#345)`() {
        val prompt = NanoPrompts.rubs(RubRequest(Protein.CHICKEN, null, null, listOf("Cumin"), emptyList())).text

        assertTrue(prompt, "each one amount and one ingredient" in prompt)
        assertTrue(prompt, "never two ingredients on a line" in prompt)
        assertTrue(prompt, "no ingredient twice" in prompt)
    }

    @Test
    fun `the rubs prompt leaves out what wasn't given`() {
        val prompt = NanoPrompts.rubs(RubRequest(Protein.NONE, null, null, listOf("Cumin"), emptyList())).text
        assertFalse(prompt.contains("For:"))
        assertFalse(prompt.contains("cuisine:"))
        assertFalse(prompt.contains("do not repeat"))
        assertFalse(prompt.contains(", none"))
    }

    @Test
    fun `the rubs prompt asks for the kind and portions, with placeholder names in its example`() {
        val request = RubRequest(Protein.BEEF, null, null, listOf("Cumin", "Garlic powder"), emptyList(), kind = SeasoningKind.MARINADE, portions = 4)
        val prompt = NanoPrompts.rubs(request)
        listOf("Suggest marinades.", "\"type\" is marinade", "Amounts for: 4 portions", "\"ingredients\": [\"1 tbsp A\", \"1 tsp B\"]")
            .forEach { assertTrue("missing $it in:\n${prompt.text}", prompt.text.contains(it)) }
        val example = prompt.text.substringAfter("Answer with JSON only")
        listOf("paprika", "garlic", "cumin", "chicken\", \"pork").forEach { assertFalse("real name $it in the example", example.contains(it, ignoreCase = true)) }
        assertEquals(NanoPrompts.RUBS_MAX_OUTPUT_TOKENS, prompt.maxOutputTokens)
        assertTrue(NanoPrompts.rubs(request.copy(kind = SeasoningKind.RUB)).text.contains("Suggest spice rubs."))
    }

    @Test
    fun `a side's prompt asks for seasonings, glazes or dressings for a side dish, by kind (#367)`() {
        val request = RubRequest(Protein.VEGETABLES, "French", null, listOf("Honey", "Butter"), listOf("Maple glaze"), kind = SeasoningKind.GLAZE, portions = 2)
        val glaze = NanoPrompts.rubs(request).text
        listOf("Suggest glazes for a side dish.", "For: vegetables", "\"type\" is glaze", "\"type\": \"glaze\"", "do not repeat: Maple glaze")
            .forEach { assertTrue("missing $it in:\n$glaze", glaze.contains(it)) }
        assertFalse(glaze, "rub" in glaze.lowercase())

        val seasoning = NanoPrompts.rubs(request.copy(kind = SeasoningKind.SEASONING)).text
        assertTrue(seasoning, "Suggest seasonings for a side dish." in seasoning)
        assertTrue(seasoning, "\"type\" is seasoning" in seasoning)
        val dressing = NanoPrompts.rubs(request.copy(kind = SeasoningKind.DRESSING)).text
        assertTrue(dressing, "Suggest dressings for a side dish." in dressing)
        assertTrue(dressing, "\"type\": \"dressing\"" in dressing)
        // A main's prompt says nothing of sides.
        assertFalse("side dish" in NanoPrompts.rubs(request.copy(kind = SeasoningKind.MARINADE)).text)
    }
}
