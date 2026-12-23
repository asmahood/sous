package com.asmahood.sous.ai

import com.asmahood.sous.ai.ChatTurn.Role
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The chat prompt (#354): cooking-only rules, a compact kitchen and turns trimmed oldest first. */
@RunWith(SousJUnitRunner::class)
class AiChatPromptsTest {

    private val kitchen = KitchenContext(
        inStock = listOf(InventoryLine("Spinach", 200.0, "g", useSoon = true), InventoryLine("Rice", 1.5, "kg"), InventoryLine("Salt")),
        recipes = listOf(
            KitchenRecipe("Stew", RecipeType.MAIN, "Irish", missing = 2),
            KitchenRecipe("Fried rice", RecipeType.MAIN, "Chinese", missing = 0),
            KitchenRecipe("Slaw", RecipeType.SIDE),
        ),
        seasonings = listOf(KitchenRecipe("Smoky rub", RecipeType.SPICE_RUB), KitchenRecipe("Lime marinade", RecipeType.MARINADE), KitchenRecipe("Honey glaze", RecipeType.GLAZE)),
        cuisines = listOf("Chinese", "Irish"),
    )

    private fun request(vararg turns: ChatTurn) = ChatRequest(turns.toList(), kitchen)

    @Test
    fun `the kitchen block lists stock use-soon first, recipes ready first with readiness, seasonings and cuisines`() {
        assertEquals(
            """
            The kitchen:
            In stock (items marked "use soon" first):
            - Spinach (200 g), use soon
            - Rice (1.5 kg)
            - Salt
            My recipes:
            - Fried rice (main, Chinese, ready)
            - Stew (main, Irish, missing 2)
            - Slaw (side)
            My rubs, marinades, glazes, dressings and sauces:
            - Smoky rub (rub)
            - Lime marinade (marinade)
            - Honey glaze (glaze)
            Cuisines: Chinese, Irish
            """.trimIndent(),
            AiChatPrompts.kitchen(kitchen),
        )
    }

    @Test
    fun `an empty kitchen says so and leaves the empty lists out`() {
        assertEquals(
            "The kitchen:\nIn stock (items marked \"use soon\" first):\n- nothing recorded",
            AiChatPrompts.kitchen(KitchenContext(emptyList(), emptyList(), emptyList(), emptyList())),
        )
    }

    @Test
    fun `long lists are capped`() {
        val big = KitchenContext(
            inStock = List(200) { InventoryLine("Item $it") },
            recipes = List(150) { KitchenRecipe("Recipe $it", RecipeType.MAIN) },
            seasonings = List(80) { KitchenRecipe("Rub $it", RecipeType.SPICE_RUB) },
            cuisines = List(90) { "Cuisine $it" },
        )
        val text = AiChatPrompts.kitchen(big)
        assertEquals(KitchenInventory.MAX_LINES, Regex("- Item ").findAll(text).count())
        assertEquals(AiChatPrompts.MAX_RECIPES, Regex("- Recipe ").findAll(text).count())
        assertEquals(AiChatPrompts.MAX_SEASONINGS, Regex("- Rub ").findAll(text).count())
        assertEquals(AiChatPrompts.MAX_CUISINES, Regex("Cuisine \\d+").findAll(text).count())
    }

    @Test
    fun `the prompt puts the rules and kitchen in the instructions, earlier turns in history and the new message last`() {
        val prompt = AiChatPrompts.prompt(
            request(ChatTurn.user("Something Chinese?"), ChatTurn.assistant("Try fried rice."), ChatTurn.user("Make it spicier")),
        )
        assertEquals(AiChatPrompts.RULES + "\n\n" + AiChatPrompts.kitchen(kitchen), prompt.instructions)
        assertEquals("Make it spicier", prompt.text)
        assertEquals(listOf(ChatTurn.user("Something Chinese?"), ChatTurn.assistant("Try fried rice.")), prompt.history)
        assertTrue(prompt.images.isEmpty())
    }

    @Test
    fun `the rules keep to cooking, decline the rest politely and use placeholder names`() {
        val rules = AiChatPrompts.RULES
        assertTrue(rules.contains("anything about food and cooking"))
        assertTrue(rules.contains("politely decline"))
        assertTrue(rules.contains("use soon"))
        assertTrue(rules.contains("up to ${ChatReply.MAX_CARDS} cards"))
        listOf("my_recipe", "new_recipe", "seasoning", "compose").forEach { assertTrue(it, rules.contains("\"kind\": \"$it\"")) }
        // Placeholders only: no real dish or ingredient names in the examples.
        listOf("Recipe Name", "Ingredient A", "Cuisine").forEach { assertTrue(it, rules.contains(it)) }
        listOf("Spinach", "Chicken", "Tacos", "Italian").forEach { assertFalse(it, rules.contains(it)) }
    }

    @Test
    fun `meal planning, menus, shopping, techniques, timing, leftovers and storage are in scope`() {
        val scope = AiChatPrompts.RULES.lines().first()
        listOf("meal planning", "weekly menus", "shopping", "techniques", "timing", "leftovers", "food storage", "seasoning")
            .forEach { assertTrue(it, scope.contains(it)) }
        assertFalse(AiChatPrompts.RULES.contains("only with cooking"))
    }

    @Test
    fun `only clearly unrelated messages are declined, each judged on its own`() {
        val rules = AiChatPrompts.RULES
        assertTrue(rules.contains("Decline only a message clearly unrelated to food or cooking"))
        assertTrue(rules.contains("When in doubt, help."))
        assertTrue(rules.contains("an earlier declined message never makes a later one off-topic"))
    }

    @Test
    fun `seasoning questions come with a seasoning card, and menus with cards for some dishes`() {
        val rules = AiChatPrompts.RULES
        assertTrue(rules.contains("When asked how to season, spice, glaze, dress or sauce something, or for a rub, marinade, seasoning, glaze, dressing or sauce, always add at least one \"seasoning\" card"))
        assertTrue(rules.contains("For a menu or a plan, list the dishes in the text and add cards for up to ${ChatReply.MAX_CARDS} of them."))
    }

    @Test
    fun `sides get seasonings, glazes, dressings or sauces, not rubs or marinades (#367, #390)`() {
        val rules = AiChatPrompts.RULES
        assertTrue(rules.contains("a new seasoning, glaze or dressing for a side, or a new sauce for either (\"type\" is rub, marinade, seasoning, glaze, dressing or sauce)"))
        assertTrue(rules.contains("Sides get seasonings, glazes, dressings or sauces, never rubs or marinades."))
    }

    @Test
    fun `new recipes can be snacks or desserts, asked for as snacks, smoothies or something sweet (#371)`() {
        val rules = AiChatPrompts.RULES
        assertTrue(rules.contains("- \"new_recipe\": a new main, side, snack or dessert recipe (\"type\" is main, side, snack or dessert)."))
        assertTrue(rules.contains("Snacks and desserts are made on their own, not as part of a meal; smoothies and shakes are snacks."))
        assertTrue(rules.contains("When asked for a snack, a smoothie or something sweet, suggest snacks or desserts"))
        assertTrue(rules.contains("preferring the user's own snacks and desserts that are ready"))
        assertTrue(rules.contains("For a goal such as \"high-protein\""))
    }

    @Test
    fun `the user's snacks and desserts are listed with their readiness (#371)`() {
        val withSnacks = kitchen.copy(
            recipes = listOf(KitchenRecipe("Protein shake", RecipeType.SNACK, missing = 0), KitchenRecipe("Brownies", RecipeType.DESSERT, missing = 1)),
        )
        val block = AiChatPrompts.kitchen(withSnacks)
        assertTrue(block.contains("My recipes:\n- Protein shake (snack, ready)\n- Brownies (dessert, missing 1)\n"))
    }

    @Test
    fun `the rules go in every prompt, after an earlier decline too`() {
        val request = ChatRequest(
            listOf(
                ChatTurn.user("Who won the game?"),
                ChatTurn.assistant("I can only help with cooking. What would you like to cook?"),
                ChatTurn.user("Plan a weekly dinner menu"),
            ),
            KitchenContext(emptyList(), emptyList(), emptyList(), emptyList()),
        )
        val prompt = AiChatPrompts.prompt(request)
        assertTrue(prompt.instructions.startsWith(AiChatPrompts.RULES))
        assertEquals("Plan a weekly dinner menu", prompt.text)
    }

    @Test
    fun `turns within the budget are kept whole, trimmed of spaces`() {
        val turns = listOf(ChatTurn.user(" Hi "), ChatTurn.assistant("Hello"), ChatTurn.user("Rice?"))
        assertEquals(listOf(ChatTurn.user("Hi"), ChatTurn.assistant("Hello"), ChatTurn.user("Rice?")), AiChatPrompts.trim(turns))
    }

    @Test
    fun `each turn is cut to its cap`() {
        val trimmed = AiChatPrompts.trim(listOf(ChatTurn.user("a".repeat(5_000))))
        assertEquals(AiChatPrompts.MAX_TURN_CHARS, trimmed.single().text.length)
    }

    @Test
    fun `over the budget the oldest turns go first, the new message stays and history starts with the user`() {
        val long = "x".repeat(AiChatPrompts.MAX_TURN_CHARS)
        // 16 turns of 2,000 chars = 32,000 > the 24,000 budget: 12 fit.
        val turns = (0 until 16).map { i -> ChatTurn(if (i % 2 == 0) Role.USER else Role.ASSISTANT, "$i$long") }
        val trimmed = AiChatPrompts.trim(turns)

        assertEquals(Role.USER, trimmed.first().role)
        assertEquals(turns.last().text.take(AiChatPrompts.MAX_TURN_CHARS), trimmed.last().text)
        assertTrue(trimmed.sumOf { it.text.length } <= AiChatPrompts.TURN_BUDGET_TOKENS * AiChatPrompts.CHARS_PER_TOKEN)
        // The 12 newest are turns 4..15.
        assertEquals(listOf("4", "5"), trimmed.take(2).map { it.text.take(1) })
        assertEquals(12, trimmed.size)
    }

    @Test
    fun `an assistant turn left at the front after trimming is dropped`() {
        val long = "x".repeat(AiChatPrompts.MAX_TURN_CHARS)
        // 13 turns: user, assistant, … , user. 12 fit: indexes 1..12, starting with an assistant turn.
        val turns = (0 until 13).map { i -> ChatTurn(if (i % 2 == 0) Role.USER else Role.ASSISTANT, long) }
        val trimmed = AiChatPrompts.trim(turns)

        assertEquals(11, trimmed.size)
        assertEquals(Role.USER, trimmed.first().role)
    }

    @Test
    fun `the new message is always kept, even alone over the budget`() {
        val trimmed = AiChatPrompts.trim(listOf(ChatTurn.assistant("Hello"), ChatTurn.user("y".repeat(30_000))))
        assertEquals(listOf(ChatTurn.user("y".repeat(AiChatPrompts.MAX_TURN_CHARS))), trimmed)
    }
}
