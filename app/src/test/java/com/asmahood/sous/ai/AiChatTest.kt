package com.asmahood.sous.ai

import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Chat replies (#354): the tolerant parser, the cards checked against the kitchen, and a reply as a turn. */
@RunWith(SousJUnitRunner::class)
class AiChatTest {

    private val badOutput = AiResult.Failed(AiFailure.BadOutput)

    private fun reply(text: String): ChatReply = (AiDraftParser.parseChatReply(text) as AiResult.Success).value

    private val recipeJson = """{"name": "Recipe Name", "type": "main", "prep_minutes": 10, "cook_minutes": 20, "portions": 2,
        "ingredients": ["200 g Ingredient A", "1 tsp Ingredient B"], "steps": ["Step."], "cuisine": "Cuisine"}"""

    // ---- Parser ----

    @Test
    fun `reads text and every kind of card`() {
        val parsed = reply(
            """{"text": "Two ideas.", "cards": [
                {"kind": "my_recipe", "name": "Fried rice"},
                {"kind": "new_recipe", "recipe": $recipeJson},
                {"kind": "seasoning", "recipe": {"name": "Rub Name", "type": "rub", "ingredients": ["1 tsp Spice A"], "suits": ["chicken"]}}
            ]}""",
        )
        assertEquals("Two ideas.", parsed.text)
        assertEquals(ChatCard.MyRecipe("Fried rice"), parsed.cards[0])
        val draft = (parsed.cards[1] as ChatCard.NewRecipe).draft
        assertEquals("Recipe Name", draft.name)
        assertEquals(RecipeType.MAIN, draft.type)
        assertEquals(10, draft.prepMinutes)
        assertEquals(20, draft.cookMinutes)
        assertEquals(listOf("200 g Ingredient A", "1 tsp Ingredient B"), draft.ingredientLines)
        val rub = (parsed.cards[2] as ChatCard.Seasoning).draft
        assertEquals(RecipeType.SPICE_RUB, rub.type)
        assertEquals(setOf(Protein.CHICKEN), rub.suits)
    }

    @Test
    fun `reads snack and dessert new recipe cards with their type (#371)`() {
        val parsed = reply(
            """{"text": "Two ideas.", "cards": [
                {"kind": "new_recipe", "recipe": {"name": "Protein shake", "type": "snack", "ingredients": ["1 scoop protein powder"]}},
                {"kind": "new_recipe", "recipe": {"name": "Brownies", "type": "dessert", "ingredients": ["100 g chocolate"]}}
            ]}""",
        )
        assertEquals(listOf(RecipeType.SNACK, RecipeType.DESSERT), parsed.cards.map { (it as ChatCard.NewRecipe).draft.type })
    }

    @Test
    fun `reads a compose card, and a reply in a code fence after prose`() {
        val parsed = reply("Sure!\n```json\n{\"text\": \"Compose one.\", \"cards\": [{\"kind\": \"compose\", \"cuisine\": \"Chinese\"}]}\n```")
        assertEquals(ChatReply("Compose one.", listOf(ChatCard.Compose("Chinese"))), parsed)
    }

    @Test
    fun `partial cards are dropped and the rest kept`() {
        val parsed = reply(
            """{"text": "Ideas.", "cards": [
                {"kind": "my_recipe"},
                {"kind": "new_recipe", "recipe": {"name": "No lines"}},
                {"kind": "new_recipe"},
                {"kind": "compose"},
                {"kind": "seasoning", "recipe": {"name": "Side", "type": "side", "ingredients": ["1 A"]}},
                "not a card",
                {"kind": "my_recipe", "name": "Stew"}
            ]}""",
        )
        assertEquals(ChatReply("Ideas.", listOf(ChatCard.MyRecipe("Stew"))), parsed)
    }

    @Test
    fun `unknown kinds are dropped`() {
        val parsed = reply("""{"text": "Hi.", "cards": [{"kind": "shopping_list", "items": ["A"]}, {"kind": "Compose", "cuisine": "Irish"}]}""")
        assertEquals(ChatReply("Hi.", listOf(ChatCard.Compose("Irish"))), parsed)
    }

    @Test
    fun `at most three cards are kept`() {
        val cards = (1..5).joinToString { """{"kind": "my_recipe", "name": "R$it"}""" }
        assertEquals(listOf("R1", "R2", "R3"), reply("""{"text": "Lots.", "cards": [$cards]}""").cards.map { (it as ChatCard.MyRecipe).name })
    }

    @Test
    fun `an untyped seasoning is a rub and a marinade stays one`() {
        val parsed = reply(
            """{"text": "Two.", "cards": [
                {"kind": "seasoning", "recipe": {"name": "A", "ingredients": ["1 tsp X"]}},
                {"kind": "seasoning", "recipe": {"name": "B", "type": "marinade", "ingredients": ["2 tbsp Y"]}}
            ]}""",
        )
        assertEquals(listOf(RecipeType.SPICE_RUB, RecipeType.MARINADE), parsed.cards.map { (it as ChatCard.Seasoning).draft.type })
    }

    @Test
    fun `a side's seasoning, glaze or dressing card keeps its kind and saves as its type (#367)`() {
        val parsed = reply(
            """{"text": "Three.", "cards": [
                {"kind": "seasoning", "recipe": {"name": "A", "type": "seasoning", "ingredients": ["1 tsp X"], "suits": ["vegetables"]}},
                {"kind": "seasoning", "recipe": {"name": "B", "type": "Glaze", "ingredients": ["2 tbsp Y"]}},
                {"kind": "seasoning", "recipe": {"name": "C", "type": "dressings", "ingredients": ["2 tbsp Z"]}}
            ]}""",
        )
        val cards = parsed.cards.map { it as ChatCard.Seasoning }
        assertEquals(listOf(SeasoningKind.SEASONING, SeasoningKind.GLAZE, SeasoningKind.DRESSING), cards.map { it.kind })
        assertEquals(listOf(RecipeType.SPICE_RUB, RecipeType.GLAZE, RecipeType.DRESSING), cards.map { it.draft.type })
        assertEquals(setOf(Protein.VEGETABLES), cards.first().draft.suits)
    }

    @Test
    fun `a seasoning card typed as a main or an unknown kind is dropped`() {
        val parsed = reply(
            """{"text": "x", "cards": [
                {"kind": "seasoning", "recipe": {"name": "A", "type": "main", "ingredients": ["1 tsp X"]}},
                {"kind": "seasoning", "recipe": {"name": "B", "type": "chutney", "ingredients": ["1 tsp X"]}}
            ]}""",
        )
        assertEquals(emptyList<ChatCard>(), parsed.cards)
    }

    @Test
    fun `a decline is text with no cards`() {
        assertEquals(
            ChatReply("Sorry, I can only help with cooking. Want an idea for tonight?"),
            reply("""{"text": "Sorry, I can only help with cooking. Want an idea for tonight?", "cards": []}"""),
        )
    }

    @Test
    fun `prose without JSON is the text`() {
        assertEquals(ChatReply("Roast the carrots with cumin."), reply("  Roast the carrots with cumin.\n"))
    }

    @Test
    fun `cards without text are kept with empty text`() {
        assertEquals(ChatReply("", listOf(ChatCard.Compose("Irish"))), reply("""{"cards": [{"kind": "compose", "cuisine": "Irish"}]}"""))
    }

    @Test
    fun `garbage, blank, cut off or empty JSON is bad output`() {
        listOf(
            "",
            "   ",
            """{"text": "Cut o""",
            """{"cards": []}""",
            """{"text": "", "cards": [{"kind": "nope"}]}""",
            "[1, 2, 3] and {",
            "{}",
        ).forEach { assertEquals(it, badOutput, AiDraftParser.parseChatReply(it)) }
    }

    @Test
    fun `odd shapes never throw`() {
        listOf(
            """{"text": 5, "cards": "x"}""",
            """{"text": "Hi", "cards": [null, 1, [], {"kind": null}]}""",
            """{"text": {"a": 1}}""",
            """{"text": "Hi", "cards": {"kind": "compose", "cuisine": "Irish"}}""",
            "}{",
        ).forEach { AiDraftParser.parseChatReply(it) }
        assertEquals(ChatReply("Hi", listOf(ChatCard.Compose("Irish"))), reply("""{"text": "Hi", "cards": {"kind": "compose", "cuisine": "Irish"}}"""))
    }

    // ---- Checked against the kitchen ----

    private val kitchen = KitchenContext(
        inStock = emptyList(),
        recipes = listOf(KitchenRecipe("Fried Rice", RecipeType.MAIN)),
        seasonings = listOf(KitchenRecipe("Smoky rub", RecipeType.SPICE_RUB)),
        cuisines = listOf("Chinese", "Irish"),
    )

    private fun draft(type: RecipeType?) = AiRecipeDraft(name = "Idea", type = type, ingredientLines = listOf("1 A"))

    @Test
    fun `my recipe cards must be the user's and take their spelling`() {
        val fitted = ChatReply(
            "x",
            listOf(ChatCard.MyRecipe(" fried rice "), ChatCard.MyRecipe("Lasagne"), ChatCard.MyRecipe("SMOKY RUB")),
        ).fitTo(kitchen)
        assertEquals(listOf(ChatCard.MyRecipe("Fried Rice"), ChatCard.MyRecipe("Smoky rub")), fitted.cards)
    }

    @Test
    fun `a my recipe card may name a recipe confidently, ignoring plurals, accents and punctuation`() {
        val kitchen = kitchen.copy(
            recipes = listOf(
                KitchenRecipe("Chicken stir-fry", RecipeType.MAIN),
                KitchenRecipe("Crème brûlée", RecipeType.SIDE),
                KitchenRecipe("Taco", RecipeType.MAIN),
                KitchenRecipe("Tacos!", RecipeType.MAIN),
            ),
        )
        val fitted = ChatReply(
            "x",
            listOf(
                ChatCard.MyRecipe("chicken stir fries"),
                ChatCard.MyRecipe("creme brulee"),
                // Two recipes match as well: neither is picked.
                ChatCard.MyRecipe("TACOS"),
                // Fuzzier than the same words: dropped.
                ChatCard.MyRecipe("Spicy chicken stir-fry"),
            ),
        ).fitTo(kitchen)
        assertEquals(listOf(ChatCard.MyRecipe("Chicken stir-fry"), ChatCard.MyRecipe("Crème brûlée")), fitted.cards)
    }

    @Test
    fun `compose cards must name a catalog cuisine and take its spelling`() {
        val fitted = ChatReply("x", listOf(ChatCard.Compose("chinese"), ChatCard.Compose("Martian"))).fitTo(kitchen)
        assertEquals(listOf(ChatCard.Compose("Chinese")), fitted.cards)
    }

    @Test
    fun `an untyped new recipe is a main and a rub sent as a new recipe is a seasoning`() {
        val fitted = ChatReply(
            "x",
            listOf(ChatCard.NewRecipe(draft(null)), ChatCard.NewRecipe(draft(RecipeType.SIDE)), ChatCard.NewRecipe(draft(RecipeType.MARINADE))),
        ).fitTo(kitchen)
        assertEquals(
            listOf(ChatCard.NewRecipe(draft(RecipeType.MAIN)), ChatCard.NewRecipe(draft(RecipeType.SIDE)), ChatCard.Seasoning(draft(RecipeType.MARINADE))),
            fitted.cards,
        )
    }

    @Test
    fun `a snack or dessert stays a new recipe of its type (#371)`() {
        val cards = listOf(ChatCard.NewRecipe(draft(RecipeType.SNACK)), ChatCard.NewRecipe(draft(RecipeType.DESSERT)))
        assertEquals(cards, ChatReply("x", cards).fitTo(kitchen).cards)
    }

    @Test
    fun `a glaze or dressing sent as a new recipe is a seasoning card of that kind (#367)`() {
        val fitted = ChatReply("x", listOf(ChatCard.NewRecipe(draft(RecipeType.GLAZE)), ChatCard.NewRecipe(draft(RecipeType.DRESSING)))).fitTo(kitchen)
        assertEquals(
            listOf(ChatCard.Seasoning(draft(RecipeType.GLAZE), SeasoningKind.GLAZE), ChatCard.Seasoning(draft(RecipeType.DRESSING), SeasoningKind.DRESSING)),
            fitted.cards,
        )
    }

    @Test
    fun `a seasoning card that isn't a rub or marinade is dropped, and at most three cards stay`() {
        val fitted = ChatReply("x", listOf(ChatCard.Seasoning(draft(RecipeType.MAIN))) + List(4) { ChatCard.Compose("Irish") }).fitTo(kitchen)
        assertEquals(List(3) { ChatCard.Compose("Irish") }, fitted.cards)
    }

    // ---- As a turn ----

    @Test
    fun `a reply as a turn carries its text and a line per card`() {
        val turn = ChatReply(
            "Here you go.",
            listOf(
                ChatCard.MyRecipe("Fried Rice"),
                ChatCard.NewRecipe(draft(RecipeType.MAIN).copy(steps = listOf("Cook it."))),
                ChatCard.Seasoning(draft(RecipeType.MARINADE)),
                ChatCard.Seasoning(draft(RecipeType.SPICE_RUB), SeasoningKind.SEASONING),
                ChatCard.Compose("Irish"),
            ),
        ).asTurn()
        assertEquals(ChatTurn.Role.ASSISTANT, turn.role)
        assertEquals(
            "Here you go.\n[Card: my recipe Fried Rice]\n[Card: new recipe Idea: 1 A. Steps: Cook it.]\n" +
                "[Card: marinade Idea: 1 A]\n[Card: seasoning Idea: 1 A]\n[Card: compose a meal: Irish]",
            turn.text,
        )
    }

    @Test
    fun `a request must end with the user's message`() {
        assertThrows(IllegalArgumentException::class.java) { ChatRequest(listOf(ChatTurn.assistant("Hi")), kitchen) }
        assertThrows(IllegalArgumentException::class.java) { ChatRequest(emptyList(), kitchen) }
        assertTrue(ChatRequest(listOf(ChatTurn.user("Hi")), kitchen).turns.isNotEmpty())
    }
}
