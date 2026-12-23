package com.asmahood.sous.ai.chatgpt

import com.asmahood.sous.ai.CookPlanDish
import com.asmahood.sous.ai.CookPlanRequest
import com.asmahood.sous.ai.CookPlanSeasoning
import com.asmahood.sous.ai.IngredientAmount
import com.asmahood.sous.ai.InventoryLine
import com.asmahood.sous.ai.LibrarySeasoning
import com.asmahood.sous.ai.PhotoExtractRequest
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.ai.SeasoningDish
import com.asmahood.sous.ai.SeasoningIdeasRequest
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.ai.nano.NanoPrompts
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Protein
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

    private fun seasoningRequest(kind: SeasoningKind = SeasoningKind.MARINADE, hasTime: Boolean = false, library: Boolean = true) =
        SeasoningIdeasRequest(
            dish = SeasoningDish(
                name = "Whole roast chicken",
                protein = Protein.CHICKEN,
                cuisine = "British",
                kind = kind,
                portions = 4,
                method = listOf("Heat the oven to 200C.", "Roast the whole bird 90 minutes."),
                hasMarinateTime = hasTime,
            ),
            library = if (library) {
                listOf(
                    LibrarySeasoning("L1", "Lemon herb marinade", "Mediterranean", listOf("Lemon", "Thyme")),
                    LibrarySeasoning("L2", "Tandoori marinade", null, emptyList()),
                )
            } else {
                emptyList()
            },
            inStock = listOf("Paprika", "Garlic"),
            avoidNames = listOf("Garlic butter marinade"),
        )

    @Test
    fun `seasoning ideas carry the dish, its method, the library by reference, the kitchen and what to avoid`() {
        val text = ChatGptPrompts.seasoningIdeas(seasoningRequest()).text
        assertTrue(text.contains("Suggest a marinade for one dish: up to 3 options"))
        assertTrue(text.contains("The dish: Whole roast chicken"))
        assertTrue(text.contains("Protein: chicken"))
        assertTrue(text.contains("Cuisine: British"))
        assertTrue(text.contains("Portions: 4"))
        assertTrue(text.contains("1. Heat the oven to 200C.\n2. Roast the whole bird 90 minutes."))
        assertTrue(text.contains("- L1: Lemon herb marinade; Mediterranean; Lemon, Thyme"))
        assertTrue(text.contains("- L2: Tandoori marinade\n"))
        assertTrue(text.contains("do not suggest: Garlic butter marinade"))
        assertTrue(text.contains("Spices and staples in stock: Paprika, Garlic"))
        // The rules: suit the cut, cuisine and method, with the tandoori example; common names so lines link.
        assertTrue(text.contains("suits this dish's cut, cuisine and cooking method"))
        assertTrue(text.contains("not for a whole roast chicken"))
        assertTrue(text.contains("common name"))
        assertTrue(text.contains("no options at all is a fine answer"))
        assertTrue(text.contains("\"library\": \"L1\""))
        assertTrue(text.contains("\"type\": \"marinade\""))
        // A marinade for a dish with no time asks for hours.
        assertTrue(text.contains("\"marinate_hours\": 4"))
        assertTrue(text.contains("how long to marinate this dish"))
    }

    @Test
    fun `seasoning ideas ask for no hours when the dish has a time or it isn't a marinade`() {
        assertFalse(ChatGptPrompts.seasoningIdeas(seasoningRequest(hasTime = true)).text.contains("marinate_hours"))
        val sauce = ChatGptPrompts.seasoningIdeas(seasoningRequest(kind = SeasoningKind.SAUCE)).text
        assertFalse(sauce.contains("marinate_hours"))
        assertTrue(sauce.contains("My sauces (reference: name, cuisine, key ingredients):"))
        assertTrue(sauce.contains("\"type\": \"sauce\""))
    }

    @Test
    fun `seasoning ideas with an empty library say so`() {
        val text = ChatGptPrompts.seasoningIdeas(seasoningRequest(kind = SeasoningKind.RUB, library = false)).text
        assertTrue(text.contains("I have no spice rubs yet."))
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

    @Test
    fun `photos and main or side ideas ask for a recipe's own seasoning apart (#391)`() {
        val ask = "put it in \"component\""
        assertTrue(ChatGptPrompts.photos(PhotoExtractRequest(listOf(byteArrayOf(1)))).text.contains(ask))
        assertTrue(ideas(RecipeType.MAIN).contains(ask))
        assertTrue(ideas(RecipeType.SIDE).contains(ask))
        assertFalse(ideas(RecipeType.SNACK).contains(ask))
    }

    private fun cookPlanRequest() = CookPlanRequest(
        dishes = listOf(
            CookPlanDish(
                ref = "D1",
                name = "Roast chicken",
                role = DishRole.MAIN,
                ingredients = listOf("1 whole chicken", "2 tbsp olive oil"),
                steps = listOf("Roast at 220°C for 1 hour.", "Rest 10 minutes."),
                prepMinutes = 15,
                cookMinutes = 70,
                seasonings = listOf(CookPlanSeasoning("rub", "Smoky rub", listOf("Mix the spices.", "Rub them in."))),
            ),
            CookPlanDish(
                ref = "D2",
                name = "Rice",
                role = DishRole.SIDE,
                ingredients = listOf("200 g rice"),
                steps = listOf("Simmer 20 minutes."),
                prepMinutes = null,
                cookMinutes = null,
                enteredMinutes = 25,
            ),
            CookPlanDish("D3", "Carrots", DishRole.SIDE, emptyList(), emptyList(), null, 10, reheatOnly = true),
        ),
        minutesUntilEat = 45,
    )

    @Test
    fun `a cooking plan carries each dish by reference with its times, steps and seasoning, and the time until eating`() {
        val prompt = ChatGptPrompts.cookPlan(cookPlanRequest())
        val text = prompt.text

        assertEquals(ChatGptPrompts.INSTRUCTIONS, prompt.instructions)
        assertTrue(text.contains("We eat in 45 minutes."))
        assertTrue(text.contains("D1: Roast chicken (main)"))
        assertTrue(text.contains("Times: prep 15 minutes, cook 70 minutes"))
        assertTrue(text.contains("Ingredients: 1 whole chicken; 2 tbsp olive oil"))
        assertTrue(text.contains("Its rub, Smoky rub, made first:\n  1. Mix the spices.\n  2. Rub them in."))
        assertTrue(text.contains("Steps:\n  1. Roast at 220°C for 1 hour.\n  2. Rest 10 minutes."))
        assertTrue(text.contains("D2: Rice (side)\nTimes: not given\nI expect it to take 25 minutes in all this time."))
        assertTrue(text.contains("Times: cook 10 minutes\nMade ahead: it only needs reheating."))
        assertTrue(text.contains("Write 5 to 12 short lines, grouped by moment"))
        assertTrue(text.contains("nothing comes after it"))
        assertTrue(text.contains("""{"lines": [{"minutes_before": 45, "dish": "D1", "text": """))
    }
}
