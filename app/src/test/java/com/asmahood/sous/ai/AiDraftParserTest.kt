package com.asmahood.sous.ai

import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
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
}
