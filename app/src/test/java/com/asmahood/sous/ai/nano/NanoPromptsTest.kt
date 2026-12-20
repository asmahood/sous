package com.asmahood.sous.ai.nano

import com.asmahood.sous.ai.IngredientAmount
import com.asmahood.sous.ai.RubRequest
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.testing.SousJUnitRunner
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
    fun `the rubs prompt leaves out what wasn't given`() {
        val prompt = NanoPrompts.rubs(RubRequest(Protein.NONE, null, null, listOf("Cumin"), emptyList())).text
        assertFalse(prompt.contains("For:"))
        assertFalse(prompt.contains("cuisine:"))
        assertFalse(prompt.contains("do not repeat"))
        assertFalse(prompt.contains(", none"))
    }
}
