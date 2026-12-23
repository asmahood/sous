package com.asmahood.sous.ai.chatgpt

import com.asmahood.sous.ai.CookPlanDish
import com.asmahood.sous.ai.CookPlanRequest
import com.asmahood.sous.ai.CookPlanSeasoning
import com.asmahood.sous.ai.ExistingRecipe
import com.asmahood.sous.ai.IdeaKind
import com.asmahood.sous.ai.IngredientAmount
import com.asmahood.sous.ai.InventoryLine
import com.asmahood.sous.ai.LibraryDish
import com.asmahood.sous.ai.LibrarySeasoning
import com.asmahood.sous.ai.PhotoExtractRequest
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.ai.SeasoningDish
import com.asmahood.sous.ai.SeasoningIdeasRequest
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.ai.SidesWanted
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.ai.nano.NanoPrompts
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Protein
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

    private fun mealRequest(
        sides: SidesWanted = SidesWanted.ANY,
        minutesToNextMeal: Int? = 150,
        maxMinutes: Int? = 40,
    ) = RecipeIdeasRequest(
        kind = IdeaKind.MEAL,
        cuisine = "Korean",
        maxMinutes = maxMinutes,
        portions = 4,
        mustUse = listOf("Zucchini"),
        inventory = listOf(InventoryLine("Zucchini", 2.0, null, useSoon = true), InventoryLine("Rice", 500.0, "g")),
        existing = listOf(ExistingRecipe("Bulgogi", "Korean"), ExistingRecipe("Plain rice", null)),
        sides = sides,
        librarySides = listOf(LibraryDish("S1", "Kimchi", "Korean", listOf("Napa cabbage", "Gochugaru")), LibraryDish("S2", "Plain rice", null, emptyList())),
        librarySeasonings = listOf(LibrarySeasoning("L1", "Gochujang glaze", "Korean", listOf("Gochujang", "Honey"), SeasoningKind.GLAZE)),
        minutesToNextMeal = minutesToNextMeal,
    )

    @Test
    fun `meal ideas put the cuisine first, the kitchen only as a tie-breaker, and spread what must be bought (#398)`() {
        val prompt = ChatGptPrompts.recipes(mealRequest())
        val text = prompt.text
        assertTrue(text.startsWith("Suggest 3 whole meals, each a new main dish with one or two side dishes, true to the cuisine and the choices below.\n"))
        assertTrue(text.contains("Cuisine: Korean"))
        assertTrue(text.contains("Portions: 4"))
        assertTrue(text.contains("Every meal must use: Zucchini"))
        assertTrue(text.contains("The whole meal is ready in at most 40 minutes, its dishes cooked side by side."))
        assertFalse(text.contains("Ready in at most"))
        assertTrue(text.contains("- Zucchini (2), use soon"))
        assertTrue(text.contains("- Rice (500 g)\n"))
        assertTrue(text.contains(ChatGptPrompts.PRIORITY))
        assertTrue(text.contains("only a tie-breaker"))
        assertTrue(text.contains("buying ingredients is fine"))
        assertTrue(text.contains("Basic staples (flour, sugar, oil, salt and the like) may be missing too"))
        assertFalse(text.contains("Use mostly what is in the kitchen"))
        assertTrue(text.contains(ChatGptPrompts.SPREAD))
        assertTrue(text.contains("the first cookable with what is in my kitchen"))
        assertTrue(text.contains("the second needing a few items"))
        assertTrue(text.contains("the third the best fit for what I asked even if it needs a shop"))
        assertTrue(prompt.images.isEmpty())
    }

    @Test
    fun `meal ideas send my sides and seasonings by reference and my recipes to stay clearly different from (#398)`() {
        val text = ChatGptPrompts.recipes(mealRequest()).text
        assertTrue(text.contains("My side dishes (reference: name; cuisine; key ingredients):\n- S1: Kimchi; Korean; Napa cabbage, Gochugaru\n- S2: Plain rice\n"))
        assertTrue(text.contains("My rubs, marinades, glazes, dressings and sauces (reference: kind: name; cuisine; key ingredients):\n- L1: glaze: Gochujang glaze; Korean; Gochujang, Honey\n"))
        assertTrue(text.contains("My mains and sides already: Bulgogi (Korean), Plain rice\n"))
        assertTrue(text.contains("clearly different from these: not the same dish under another name, and not a minor variation of one."))
        assertTrue(text.contains("The main is always a new dish. Each side is either one of my side dishes, by its reference, or a new side recipe."))
        assertTrue(text.contains("\"seasoning\": {\"kind\": \"marinade\", \"library\": \"L1\"}"))
        assertTrue(text.contains("{\"meals\": [{\"why\": \"Why it fits.\", \"main\": {"))
        assertTrue(text.contains("{\"existing\": \"S1\", \"reason\": "))
        // Placeholder names in the example, so none is copied into an idea.
        assertTrue(text.contains("\"name\": \"Name\""))
        assertFalse(text.contains("put it in \"component\""))
    }

    @Test
    fun `meal ideas with no sides saved say so and ask for the sides count picked (#398)`() {
        val none = ChatGptPrompts.recipes(mealRequest().copy(librarySides = emptyList(), librarySeasonings = emptyList(), existing = emptyList())).text
        assertTrue(none.contains("I have no side dishes saved."))
        assertFalse(none.contains("My rubs"))
        assertFalse(none.contains("already:"))
        assertTrue(ChatGptPrompts.recipes(mealRequest(SidesWanted.ONE)).text.contains("each a new main dish with one side dish,"))
        assertTrue(ChatGptPrompts.recipes(mealRequest(SidesWanted.TWO)).text.contains("each a new main dish with two side dishes,"))
        assertFalse(ChatGptPrompts.recipes(mealRequest(maxMinutes = null)).text.contains("ready in at most"))
    }

    @Test
    fun `a marinated main gives hours, and the cookable-now idea keeps to the time until the next meal (#398, AC7)`() {
        val text = ChatGptPrompts.recipes(mealRequest(minutesToNextMeal = 150)).text
        assertTrue(text.contains("A marinated main gives \"marinate_hours\""))
        assertTrue(text.contains("The first idea, cookable now, marinates for at most 2 hours: that's when we eat next."))
        assertTrue(text.contains("\"marinate_hours\": 2"))
        assertTrue(ChatGptPrompts.recipes(mealRequest(minutesToNextMeal = 70)).text.contains("at most 1 hour:"))
        assertTrue(ChatGptPrompts.recipes(mealRequest(minutesToNextMeal = 30)).text.contains("The first idea, cookable now, has no marinade: we eat too soon."))
        assertTrue(ChatGptPrompts.recipes(mealRequest(minutesToNextMeal = null)).text.contains("The first idea, cookable now, avoids long marinades."))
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
        assertTrue(text.contains("Suggest a marinade for one dish: give 3 options"))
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
        // Three options, the rest made up with new ones; fewer only when nothing good can be made (#407).
        assertTrue(text.contains("Give 3 clearly different options."))
        assertTrue(text.contains("make up the rest with new ones from what is in stock"))
        assertFalse(text.contains("no options at all is a fine answer"))
        assertFalse(text.contains("up to 3"))
        // A new one's name only names flavours it has (#407).
        assertTrue(text.contains("name describes what is in it: only name a flavour or ingredient"))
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

    private fun ideas(kind: IdeaKind) = ChatGptPrompts.recipes(
        RecipeIdeasRequest(
            kind,
            cuisine = "Korean",
            maxMinutes = 25,
            portions = 2,
            mustUse = listOf("Banana"),
            inventory = listOf(InventoryLine("Banana", 3.0, null)),
            existing = listOf(ExistingRecipe("Hotteok", "Korean")),
        ),
    ).text

    @Test
    fun `snack ideas ask for snack-sized servings made on their own, smoothies and protein scoops included (#371)`() {
        val text = ideas(IdeaKind.SNACK)
        assertTrue(text.startsWith("Suggest 3 new snack recipes, true to the cuisine and the choices below."))
        assertTrue(text.contains("A snack is made on its own, not as part of a meal: each portion is one snack-sized serving"))
        assertTrue(text.contains("smoothies and shakes count as snacks, and a scoop of protein powder is a fine amount."))
        assertTrue(text.contains("\"type\" is snack."))
        assertTrue(text.contains("\"type\": \"snack\""))
    }

    @Test
    fun `dessert ideas ask for dessert servings made on their own (#371)`() {
        val text = ideas(IdeaKind.DESSERT)
        assertTrue(text.startsWith("Suggest 3 new dessert recipes"))
        assertTrue(text.contains("A dessert is made on its own, not as part of a meal: each portion is one snack-sized serving.\n"))
        assertFalse(text.contains("smoothies"))
        assertTrue(text.contains("\"type\": \"dessert\""))
    }

    @Test
    fun `snack and dessert ideas put the cuisine first, spread what must be bought and stay clearly different (#398)`() {
        listOf(IdeaKind.SNACK, IdeaKind.DESSERT).forEach { kind ->
            val text = ideas(kind)
            assertTrue(text.contains("Cuisine: Korean"))
            assertTrue(text.contains("Ready in at most 25 minutes"))
            assertTrue(text.contains("Every idea must use: Banana"))
            assertTrue(text.contains(ChatGptPrompts.PRIORITY))
            assertTrue(text.contains(ChatGptPrompts.SPREAD))
            assertFalse(text.contains("Use mostly what is in the kitchen"))
            assertTrue(text.contains("already: Hotteok (Korean)\n"))
            assertTrue(text.contains("\"why\": \"Why it fits.\""))
            assertTrue(text.contains("\"prep_minutes\": 10, \"cook_minutes\": 20"))
            assertTrue(text.contains("estimate rather than leave one out"))
            assertFalse(text.contains("put it in \"component\""))
        }
    }

    @Test
    fun `every idea is of the picked cuisine and says so, the spread never bending it (#406)`() {
        listOf(IdeaKind.SNACK, IdeaKind.DESSERT).forEach { kind ->
            val text = ideas(kind)
            assertTrue(text.contains("Every idea is a Korean dish that a Korean cook would recognise: no fusion, and nothing from another cuisine."))
            assertTrue(text.contains("Give \"cuisine\" for every dish: \"Korean\" when it is one."))
        }
        val meal = ChatGptPrompts.recipes(mealRequest()).text
        assertTrue(meal.contains("Every dish (the main and every new side) is a Korean dish that a Korean cook would recognise"))
        assertTrue(ChatGptPrompts.SPREAD.contains("The spread never bends the cuisine"))
        assertTrue(ChatGptPrompts.SPREAD.contains("the first idea is the true one that needs the fewest items bought"))
        // With Any cuisine there's no cuisine rule.
        val any = ChatGptPrompts.recipes(mealRequest().copy(cuisine = null)).text
        assertFalse(any.contains("cook would recognise"))
    }

    @Test
    fun `a library side is used only when it suits the cuisine, else a new side of it is written (#406)`() {
        val text = ChatGptPrompts.recipes(mealRequest()).text
        assertTrue(text.contains("Use one of mine only when a cook from the cuisine would serve it with this main"))
        assertTrue(text.contains("one with no cuisine only when it is a usual side in this cuisine, like plain steamed rice"))
        assertTrue(text.contains("Otherwise write a new side of the cuisine."))
        assertFalse(text.contains("Use one of mine when it genuinely suits"))
    }

    @Test
    fun `times are honest totals, reasons specific, and a dish's lines never repeat its seasoning's (#406)`() {
        val meal = ChatGptPrompts.recipes(mealRequest()).text
        listOf(meal, ideas(IdeaKind.DESSERT), ideas(IdeaKind.SNACK)).forEach { text ->
            assertTrue(text.contains(ChatGptPrompts.TIMES))
            assertTrue(text.contains(ChatGptPrompts.WHY))
        }
        assertTrue(ChatGptPrompts.TIMES.contains("cooking rice, soaking, resting, chilling, frying, soaking in syrup and cooling all count"))
        assertTrue(ChatGptPrompts.WHY.contains("never a generic phrase like \"uses ingredients from your kitchen\""))
        assertTrue(meal.contains("The dish's own \"ingredients\" never repeat its seasoning's lines"))
        // Durations in the steps, so Sous can raise a total below them.
        assertTrue(ChatGptPrompts.TIMES.contains("Give each step that takes time its duration (\"Fry for 4-5 minutes.\""))
    }

    @Test
    fun `a dessert idea is a sweet dish, never a savoury one (#406)`() {
        assertTrue(ideas(IdeaKind.DESSERT).contains(ChatGptPrompts.DESSERT))
        assertTrue(ChatGptPrompts.DESSERT.contains("Every dessert is a sweet dish"))
        assertFalse(ideas(IdeaKind.SNACK).contains(ChatGptPrompts.DESSERT))
        assertFalse(ChatGptPrompts.recipes(mealRequest()).text.contains(ChatGptPrompts.DESSERT))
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
    fun `photos ask for a recipe's own seasoning apart (#391)`() {
        assertTrue(ChatGptPrompts.photos(PhotoExtractRequest(listOf(byteArrayOf(1)))).text.contains("put it in \"component\""))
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
        assertTrue(text.contains("Every dish must be cooked. Give each dish at least one line of its own"))
        assertTrue(text.contains("The last line is at 0 or just before."))
        assertTrue(text.contains("""{"lines": [{"minutes_before": 45, "dish": "D1", "text": """))
    }
}
