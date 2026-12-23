package com.asmahood.sous.ai

import com.asmahood.sous.engine.importer.ImportedComponent
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class AiDraftParserTest {

    private val badOutput = AiResult.Failed(AiFailure.BadOutput)

    private fun <T> AiResult<T>.value(): T = (this as AiResult.Success).value

    // ---- Substitutes ----

    @Test
    fun `reads good substitutes`() {
        val result = AiDraftParser.parseSubstitutes(
            """{"substitutes": [
                {"ingredient": "Greek yogurt", "ratio": 1.0, "note": "less tangy"},
                {"ingredient": "Crème fraîche", "ratio": 0.75}
            ]}""",
        )

        assertEquals(
            listOf(
                AiSubstituteDraft("Greek yogurt", 1.0, "less tangy"),
                AiSubstituteDraft("Crème fraîche", 0.75, null),
            ),
            result.value(),
        )
    }

    @Test
    fun `reads substitutes wrapped in a code fence and prose`() {
        val result = AiDraftParser.parseSubstitutes(
            "Sure! Here you go:\n```json\n{\"substitutes\": [{\"ingredient\": \"Lime juice\", \"ratio\": 1}]}\n```\nEnjoy.",
        )

        assertEquals(listOf(AiSubstituteDraft("Lime juice", 1.0)), result.value())
    }

    @Test
    fun `reads a bare list and a single substitute`() {
        assertEquals(
            listOf(AiSubstituteDraft("Shallot", 1.0)),
            AiDraftParser.parseSubstitutes("""[{"ingredient": "Shallot", "ratio": "1"}]""").value(),
        )
        assertEquals(
            listOf(AiSubstituteDraft("Shallot", 2.0)),
            AiDraftParser.parseSubstitutes("""{"ingredient": "Shallot", "ratio": 2}""").value(),
        )
    }

    @Test
    fun `partial substitutes keep the usable ones`() {
        val result = AiDraftParser.parseSubstitutes(
            """{"substitutes": [
                {"ingredient": "Honey"},
                {"name": "Maple syrup", "ratio": "3/4 cup", "note": "  "},
                {"ingredient": "Agave", "ratio": 0},
                {"ingredient": "Molasses", "ratio": "lots"},
                {"ratio": 1},
                {"ingredient": "  "},
                "sugar",
                {"ingredient": "Date syrup", "ratio": "1.5x", "extra": {"x": 1}}
            ]}""",
        )

        assertEquals(
            listOf(
                AiSubstituteDraft("Honey", 1.0),
                AiSubstituteDraft("Maple syrup", 0.75),
                AiSubstituteDraft("Date syrup", 1.5),
            ),
            result.value(),
        )
    }

    @Test
    fun `reads a substitute made of several parts, with amounts and what they're for`() {
        val result = AiDraftParser.parseSubstitutes(
            """{"substitutes": [
                {"for": "1 cup", "parts": [{"ingredient": "Milk", "amount": "1 cup"}, {"ingredient": "Lemon juice", "amount": "1 tbsp"}],
                 "note": "a little thinner"},
                {"for": "250 ml", "parts": [{"name": "Plain yogurt", "amount": "1 1/2", "unit": "cup"}]},
                {"parts": [{"ingredient": "Lime juice", "amount": "1/2 tbsp."}, {"ingredient": "Water"}]}
            ]}""",
        )

        assertEquals(
            listOf(
                AiSubstituteDraft(
                    listOf(AiSubstitutePart("Milk", 1.0, "cup"), AiSubstitutePart("Lemon juice", 1.0, "tbsp")),
                    forAmount = 1.0,
                    forUnit = "cup",
                    note = "a little thinner",
                ),
                AiSubstituteDraft(listOf(AiSubstitutePart("Plain yogurt", 1.5, "cup")), forAmount = 250.0, forUnit = "ml"),
                AiSubstituteDraft(listOf(AiSubstitutePart("Lime juice", 0.5, "tbsp"), AiSubstitutePart("Water", 1.0, null))),
            ),
            result.value(),
        )
    }

    @Test
    fun `a substitute with a part that can't be read is dropped whole`() {
        val result = AiDraftParser.parseSubstitutes(
            """{"substitutes": [
                {"parts": [{"ingredient": "Milk", "amount": "1 cup"}, {"amount": "1 tbsp"}]},
                {"parts": [{"ingredient": "Milk", "amount": "-1 cup"}]},
                {"parts": []},
                {"for": "a splash", "parts": [{"ingredient": "Milk"}]},
                {"parts": [{"ingredient": "Cream", "amount": 2}]}
            ]}""",
        )

        assertEquals(listOf(AiSubstituteDraft(listOf(AiSubstitutePart("Cream", 2.0, null)))), result.value())
    }

    @Test
    fun `the one-ingredient form is a single part per unit of the original`() {
        assertEquals(
            AiSubstituteDraft(listOf(AiSubstitutePart("Greek yogurt", 0.75, null)), note = "thicker"),
            AiDraftParser.parseSubstitutes("""{"ingredient": "Greek yogurt", "ratio": 0.75, "note": "thicker"}""").value().single(),
        )
    }

    @Test
    fun `no substitutes is a valid answer`() {
        assertEquals(emptyList<AiSubstituteDraft>(), AiDraftParser.parseSubstitutes("""{"substitutes": []}""").value())
    }

    @Test
    fun `garbage substitutes are bad output`() {
        listOf(
            "",
            "I can't help with that.",
            "{not json at all",
            """{"substitutes": [{"ingredient": "Honey", "ratio": 1}""",
            """{"substitutes": "honey"}""",
            """{"answer": 42}""",
            """{"substitutes": [{"ratio": 1}, {"ingredient": "X", "ratio": -1}]}""",
            "42",
            "] nonsense [",
        ).forEach { text ->
            assertEquals("for <$text>", badOutput, AiDraftParser.parseSubstitutes(text))
        }
    }

    // ---- Recipes ----

    private val tacos = """
        {"name": "Smoky bean tacos", "description": "Quick and cheap", "type": "main",
         "minutes": 30, "portions": 2,
         "ingredients": ["400 g black beans", "1 tsp smoked paprika"],
         "steps": ["Warm the beans.", "Fill the tacos."],
         "suits": [], "cuisine": "Mexican",
         "confidence": {"name": 0.9, "portions": 0.4, "ingredients": [0.95, 0.3]}}
    """

    @Test
    fun `reads a good recipe`() {
        val result = AiDraftParser.parseRecipes("""{"recipes": [$tacos]}""")

        assertEquals(
            listOf(
                AiRecipeDraft(
                    name = "Smoky bean tacos",
                    description = "Quick and cheap",
                    type = RecipeType.MAIN,
                    minutes = 30,
                    portions = 2,
                    ingredientLines = listOf("400 g black beans", "1 tsp smoked paprika"),
                    steps = listOf("Warm the beans.", "Fill the tacos."),
                    cuisine = "Mexican",
                    confidence = mapOf(DraftField.NAME to 0.9, DraftField.PORTIONS to 0.4),
                    lineConfidence = listOf(0.95, 0.3),
                ),
            ),
            result.value(),
        )
    }

    @Test
    fun `reads a rub with what it suits`() {
        val result = AiDraftParser.parseRecipes(
            """[{"name": "Cajun rub", "type": "Spice_Rub", "ingredients": "2 tsp paprika",
                 "suits": ["Chicken", "PORK", "dragon"]}]""",
        )

        val rub = result.value().single()
        assertEquals(RecipeType.SPICE_RUB, rub.type)
        assertEquals(setOf(Protein.CHICKEN, Protein.PORK), rub.suits)
        assertEquals(listOf("2 tsp paprika"), rub.ingredientLines)
        assertEquals(listOf<Double?>(null), rub.lineConfidence)
    }

    @Test
    fun `reads snack and dessert types, a smoothie as a snack (#371)`() {
        val result = AiDraftParser.parseRecipes(
            """[{"name": "Protein balls", "type": "snack", "ingredients": ["1 scoop protein powder"]},
                {"name": "Banana shake", "type": "Smoothie", "ingredients": ["1 banana"]},
                {"name": "Brownies", "type": "Dessert", "ingredients": ["100 g chocolate"]}]""",
        )
        assertEquals(listOf(RecipeType.SNACK, RecipeType.SNACK, RecipeType.DESSERT), result.value().map { it.type })
    }

    @Test
    fun `partial recipes keep the usable ones and empty the bad fields`() {
        val result = AiDraftParser.parseRecipes(
            """```
            {"recipes": [
              {"name": "No ingredients", "ingredients": []},
              {"ingredients": ["1 egg"]},
              {"name": "Omelette", "minutes": "about 10 min", "portions": -2, "type": "breakfast",
               "ingredients": ["2 eggs", null, {"x": 1}, "1 knob butter"],
               "steps": "Whisk and cook.", "cuisine": 7,
               "confidence": {"name": 95, "minutes": -1, "steps": "high", "ingredients": [0.5, 0.9, 0.1, 2]}}
            ]}
            ```""",
        )

        assertEquals(
            listOf(
                AiRecipeDraft(
                    name = "Omelette",
                    minutes = 10,
                    portions = null,
                    type = null,
                    ingredientLines = listOf("2 eggs", "1 knob butter"),
                    steps = listOf("Whisk and cook."),
                    cuisine = "7",
                    confidence = mapOf(DraftField.NAME to 1.0, DraftField.MINUTES to 0.0),
                    lineConfidence = listOf(0.5, 1.0),
                ),
            ),
            result.value(),
        )
    }

    @Test
    fun `prep and cook times are read apart from a total`() {
        val apart = AiDraftParser.parseRecipe(
            """{"name": "Stew", "prep_minutes": 20, "cook_minutes": "50 min", "ingredients": ["1 onion"]}""",
        ).value()
        assertEquals(20, apart.prepMinutes)
        assertEquals(50, apart.cookMinutes)
        assertNull(apart.minutes)
        assertEquals(70, apart.totalMinutes())

        val camel = AiDraftParser.parseRecipe("""{"name": "Stew", "prepMinutes": 5, "cookMinutes": 0, "ingredients": ["1 onion"]}""").value()
        assertEquals(5, camel.prepMinutes)
        assertNull(camel.cookMinutes)
        assertEquals(5, camel.totalMinutes())

        val total = AiDraftParser.parseRecipe("""{"name": "Stew", "total_minutes": 90, "ingredients": ["1 onion"]}""").value()
        assertEquals(90, total.minutes)
        assertNull(total.prepMinutes)
        assertNull(total.cookMinutes)
        assertEquals(90, total.totalMinutes())

        assertNull(AiDraftParser.parseRecipe("""{"name": "Stew", "ingredients": ["1 onion"]}""").value().totalMinutes())
    }

    @Test
    fun `the times' confidence is the lowest of the time keys rated`() {
        fun times(confidence: String) = AiDraftParser.parseRecipe(
            """{"name": "Stew", "ingredients": ["1 onion"], "confidence": $confidence}""",
        ).value().confidence[DraftField.MINUTES]

        assertEquals(0.4, times("""{"times": 0.4}"""))
        assertEquals(0.3, times("""{"times": 0.9, "cook_minutes": 0.3}"""))
        assertEquals(0.6, times("""{"minutes": 0.6, "prep_minutes": 0.8}"""))
        assertNull(times("""{"name": 0.9}"""))
    }

    @Test
    fun `one recipe from photos is the first usable one`() {
        assertEquals("Smoky bean tacos", AiDraftParser.parseRecipe(tacos).value().name)
        assertEquals("Smoky bean tacos", AiDraftParser.parseRecipe("""{"recipes": [{"name": ""}, $tacos]}""").value().name)
    }

    @Test
    fun `garbage recipes are bad output`() {
        listOf(
            "",
            "Sorry, I can't read that photo.",
            """{"recipes": [{"name": "Truncated", "ingredients": ["1 egg"""",
            """{"recipes": [{"name": "Nothing in it"}]}""",
            """{"recipes": [1, 2, 3]}""",
            """{"title": "Wrong shape"}""",
            "null",
        ).forEach { text ->
            assertEquals("for <$text>", badOutput, AiDraftParser.parseRecipes(text))
            assertEquals("for <$text>", badOutput, AiDraftParser.parseRecipe(text))
        }
    }

    @Test
    fun `no recipe is bad output for photos`() {
        assertEquals(emptyList<AiRecipeDraft>(), AiDraftParser.parseRecipes("""{"recipes": []}""").value())
        assertEquals(badOutput, AiDraftParser.parseRecipe("""{"recipes": []}"""))
    }

    @Test
    fun `seasoning options mix library references and new recipes, with reasons and hours`() {
        val text = """
            ```json
            {"options": [
              {"library": "L3", "reason": "Bright with roast chicken."},
              {"recipe": {"name": "Smoky marinade", "type": "marinade", "ingredients": ["1 tbsp paprika"], "steps": ["Mix."]},
               "reason": "Uses your paprika.", "marinate_hours": "4"},
              {"recipe": {"name": "No hours", "ingredients": ["1 tsp salt"]}, "marinate_hours": -2},
              {"reason": "Neither a reference nor a recipe"}
            ]}
            ```
        """.trimIndent()
        val options = (AiDraftParser.parseSeasoningOptions(text) as AiResult.Success).value
        assertEquals(3, options.size)
        assertEquals(AiSeasoningOption.Library("L3", "Bright with roast chicken."), options[0])
        val smoky = options[1] as AiSeasoningOption.New
        assertEquals("Smoky marinade", smoky.draft.name)
        assertEquals(RecipeType.MARINADE, smoky.draft.type)
        assertEquals("Uses your paprika.", smoky.reason)
        assertEquals(4.0, smoky.marinateHours)
        val noHours = options[2] as AiSeasoningOption.New
        assertNull(noHours.reason)
        assertNull(noHours.marinateHours)
    }

    @Test
    fun `no seasoning options is an answer, and garbage is bad output`() {
        assertEquals(AiResult.Success(emptyList<AiSeasoningOption>()), AiDraftParser.parseSeasoningOptions("""{"options": []}"""))
        assertEquals(AiResult.Failed(AiFailure.BadOutput), AiDraftParser.parseSeasoningOptions("""{"options": [{"reason": "nothing"}]}"""))
        assertEquals(AiResult.Failed(AiFailure.BadOutput), AiDraftParser.parseSeasoningOptions("not json"))
    }

    @Test
    fun `a sauce is read as a sauce, in recipes and chat cards`() {
        val recipes = (AiDraftParser.parseRecipes("""{"recipes": [{"name": "Salsa verde", "type": "sauce", "ingredients": ["1 bunch parsley"]}]}""") as AiResult.Success).value
        assertEquals(RecipeType.SAUCE, recipes.single().type)
        val reply = (
            AiDraftParser.parseChatReply(
                """{"text": "Try this.", "cards": [{"kind": "seasoning", "recipe": {"name": "Salsa verde", "type": "sauce", "ingredients": ["1 bunch parsley"]}}]}""",
            ) as AiResult.Success
            ).value
        val card = reply.cards.single() as ChatCard.Seasoning
        assertEquals(SeasoningKind.SAUCE, card.kind)
        assertEquals(RecipeType.SAUCE, card.draft.type)
    }

    @Test
    fun `a sauced dish asks for a sauce, and a sauce recipe is one`() {
        assertEquals(SeasoningKind.SAUCE, SeasoningKind.of(Seasoning.SAUCED))
        assertEquals(SeasoningKind.SAUCE, SeasoningKind.of(RecipeType.SAUCE))
        assertEquals(SeasoningKind.SAUCE, SeasoningKind.fromWord("Sauces"))
        assertEquals(RecipeType.SAUCE, SeasoningKind.SAUCE.type)
        assertEquals(false, SeasoningKind.SAUCE.forSide)
        assertNull(SeasoningKind.of(Seasoning.NONE))
    }

    // ---- A recipe's own seasoning (#391) ----

    @Test
    fun `a recipe keeps its own seasoning, named after the dish when unnamed`() {
        val recipe = AiDraftParser.parseRecipe(
            """{"recipes": [{"name": "Tandoori chicken", "type": "main", "ingredients": ["1 kg chicken"],
               "component": {"kind": "marinade", "ingredients": ["200 g yoghurt", " ", "1 lemon"], "steps": ["Mix."], "marinate_hours": 4}}]}""",
        ).value()
        assertEquals(
            ImportedComponent(RecipeType.MARINADE, "Tandoori chicken marinade", listOf("200 g yoghurt", "1 lemon"), listOf("Mix."), 4.0),
            recipe.component,
        )
        val named = AiDraftParser.parseRecipe(
            """{"recipes": [{"name": "Wings", "ingredients": ["1 kg wings"],
               "component": {"kind": "sauce", "name": "Honey garlic sauce", "ingredients": ["3 tbsp honey"], "marinate_hours": 0}}]}""",
        ).value().component
        assertEquals(ImportedComponent(RecipeType.SAUCE, "Honey garlic sauce", listOf("3 tbsp honey")), named)
    }

    @Test
    fun `an own seasoning of an unknown kind or without ingredients is dropped, the recipe kept`() {
        listOf(
            """{"kind": "salsa", "ingredients": ["1 tomato"]}""",
            """{"kind": "rub", "ingredients": []}""",
            """"a rub"""",
        ).forEach { component ->
            val recipe = AiDraftParser.parseRecipe(
                """{"recipes": [{"name": "Steak", "ingredients": ["2 steaks"], "component": $component}]}""",
            ).value()
            assertEquals("Steak", recipe.name)
            assertNull(recipe.component)
        }
    }

    // ---- Meal ideas (#398) ----

    @Test
    fun `meal ideas read a main with its seasoning and hours, and sides of mine or new`() {
        val meals = AiDraftParser.parseMealIdeas(
            """```json
            {"meals": [{"why": "Classic Korean.",
              "main": {"name": "Dak galbi", "type": "main", "prep_minutes": 15, "cook_minutes": 20, "portions": 4,
                       "ingredients": ["600 g chicken thighs"], "steps": ["Stir-fry."], "cuisine": "Korean",
                       "seasoning": {"kind": "marinade", "recipe": {"name": "Gochujang marinade", "ingredients": ["2 tbsp gochujang"], "steps": ["Mix."]}},
                       "marinate_hours": "2"},
              "sides": [{"existing": "S1", "reason": "Kimchi goes with everything."},
                        {"recipe": {"name": "Sigeumchi namul", "type": "side", "ingredients": ["300 g spinach"],
                                    "seasoning": {"kind": "dressing", "library": "L2"}}, "reason": "Fresh and light."}]}]}
            ```""",
        ).value()
        val meal = meals.single()
        assertEquals("Classic Korean.", meal.why)
        assertEquals("Dak galbi", meal.main.name)
        assertEquals(listOf("600 g chicken thighs"), meal.main.ingredientLines)
        assertEquals(2.0, meal.marinateHours)
        val seasoning = meal.mainSeasoning as AiDishSeasoningDraft.New
        assertEquals(SeasoningKind.MARINADE, seasoning.kind)
        assertEquals("Gochujang marinade", seasoning.draft.name)
        assertEquals(RecipeType.MARINADE, seasoning.draft.type)
        assertEquals(AiSideDraft.Existing("S1", "Kimchi goes with everything."), meal.sides[0])
        val side = meal.sides[1] as AiSideDraft.New
        assertEquals("Sigeumchi namul", side.draft.name)
        assertEquals("Fresh and light.", side.reason)
        assertEquals(AiDishSeasoningDraft.Library(SeasoningKind.DRESSING, "L2"), side.seasoning)
    }

    @Test
    fun `meal hours may come on the seasoning, and none or zero is none`() {
        val meals = AiDraftParser.parseMealIdeas(
            """{"meals": [
              {"main": {"name": "A", "ingredients": ["1 egg"], "seasoning": {"kind": "marinade", "library": "L1", "marinate_hours": 4}}},
              {"main": {"name": "B", "ingredients": ["1 egg"], "marinate_hours": 0}},
              {"main": {"name": "C", "ingredients": ["1 egg"]}, "sides": []}]}""",
        ).value()
        assertEquals(listOf(4.0, null, null), meals.map { it.marinateHours })
        assertEquals(AiDishSeasoningDraft.Library(SeasoningKind.MARINADE, "L1"), meals[0].mainSeasoning)
        assertEquals(listOf(emptyList<AiSideDraft>(), emptyList(), emptyList()), meals.map { it.sides })
    }

    @Test
    fun `a meal without a readable main is dropped, and so are unreadable sides and seasonings`() {
        val meals = AiDraftParser.parseMealIdeas(
            """{"meals": [
              {"main": {"name": "No lines"}, "sides": [{"existing": "S1"}]},
              {"why": "Kept.", "main": {"name": "Bibimbap", "ingredients": ["200 g rice"], "seasoning": {"kind": "frosting", "library": "L1"}},
               "sides": [{"reason": "Nothing to read"}, {"recipe": {"name": "No lines"}}, {"name": "Bare side", "ingredients": ["1 cucumber"]},
                         {"recipe": {"name": "Dressed", "ingredients": ["1 radish"], "seasoning": {"kind": "dressing"}}}]}]}""",
        ).value()
        val meal = meals.single()
        assertEquals("Bibimbap", meal.main.name)
        assertNull(meal.mainSeasoning)
        assertEquals(listOf("Bare side", "Dressed"), meal.sides.map { (it as AiSideDraft.New).draft.name })
        assertNull((meal.sides[1] as AiSideDraft.New).seasoning)
    }

    @Test
    fun `no meals is an answer, and garbage is bad output`() {
        assertEquals(emptyList<AiMealDraft>(), AiDraftParser.parseMealIdeas("""{"meals": []}""").value())
        assertEquals(badOutput, AiDraftParser.parseMealIdeas("Sorry, I can't."))
        assertEquals(badOutput, AiDraftParser.parseMealIdeas("""{"meals": [{"main": {"name": "No lines"}}]}"""))
    }

    @Test
    fun `an idea's why is read on a recipe`() {
        val drafts = AiDraftParser.parseRecipes("""{"recipes": [{"name": "Hotteok", "ingredients": ["200 g flour"], "why": "Street food."}]}""").value()
        assertEquals("Street food.", drafts.single().why)
    }

    @Test
    fun `a cooking plan reads its lines, in a wrapper or bare, with numbers as text`() {
        val text = """Here you go:
            ```json
            {"lines": [{"minutes_before": "45 min", "dish": "D1", "text": "Preheat the oven."},
              {"minutes": 20, "text": " Start the rice. "}, {"minutes_before": 0, "dish": " ", "text": "Serve."}]}
            ```"""

        assertEquals(
            AiResult.Success(
                listOf(
                    AiCookPlanLine(45, "D1", "Preheat the oven."),
                    AiCookPlanLine(20, null, "Start the rice."),
                    AiCookPlanLine(0, null, "Serve."),
                ),
            ),
            AiDraftParser.parseCookPlan(text),
        )
        assertEquals(
            AiResult.Success(listOf(AiCookPlanLine(-5, null, "Rest."))),
            AiDraftParser.parseCookPlan("""[{"minutes_before": -5, "text": "Rest."}]"""),
        )
    }

    @Test
    fun `a cooking plan drops lines without text or a time, and nothing readable is bad output`() {
        assertEquals(
            AiResult.Success(listOf(AiCookPlanLine(10, null, "Toss the salad."))),
            AiDraftParser.parseCookPlan(
                """{"lines": [{"text": "No time."}, {"minutes_before": 5}, {"minutes_before": 99999, "text": "Far off."}, {"minutes_before": 10, "text": "Toss the salad."}]}""",
            ),
        )
        assertEquals(AiResult.Success(emptyList<AiCookPlanLine>()), AiDraftParser.parseCookPlan("""{"lines": []}"""))
        assertEquals(AiResult.Failed(AiFailure.BadOutput), AiDraftParser.parseCookPlan("""{"lines": [{"text": "No time."}]}"""))
        assertEquals(AiResult.Failed(AiFailure.BadOutput), AiDraftParser.parseCookPlan("no plan today"))
    }
}
