package com.asmahood.sous.ai

import com.asmahood.sous.ai.chatgpt.ChatGptPrompt
import com.asmahood.sous.ai.chatgpt.ChatGptPrompts
import com.asmahood.sous.engine.model.RecipeType

/**
 * The chat prompt both cloud providers send (#354): cooking-only instructions with the kitchen in
 * them, the earlier turns as history, and the user's new message.
 *
 * - **Kitchen:** in the instructions, sent once per request. Capped ([MAX_RECIPES],
 *   [MAX_SEASONINGS], [MAX_CUISINES]; stock at [KitchenInventory.MAX_LINES]), ready and nearly
 *   ready recipes first when the cap cuts.
 * - **Budget:** about [CHARS_PER_TOKEN] characters a token. Each turn is cut to [MAX_TURN_CHARS],
 *   then the oldest turns are dropped until the rest fit in [TURN_BUDGET_TOKENS]. The new message
 *   is always kept, and the history always starts with a user turn.
 */
object AiChatPrompts {

    const val MAX_RECIPES = 100
    const val MAX_SEASONINGS = 50
    const val MAX_CUISINES = 60

    const val CHARS_PER_TOKEN = 4
    const val MAX_TURN_CHARS = 2_000
    const val TURN_BUDGET_TOKENS = 6_000

    /** The cooking-only rules, before the kitchen. Example names are placeholders only. */
    val RULES: String =
        """
        You are Sous, the cooking assistant inside a kitchen app. You help with anything about food and cooking: what to cook, meal planning and weekly menus, recipes, ingredients and shopping for them, seasoning, techniques, timing, leftovers, food storage, and the kitchen below.
        Decline only a message clearly unrelated to food or cooking: then politely decline in one short sentence and suggest a cooking question instead, with no cards. When in doubt, help.
        Judge each new message on its own: an earlier declined message never makes a later one off-topic.
        Base ideas on this kitchen: use the items marked "use soon" first, then what is in stock; a few common staples are fine. Prefer the user's own recipes when they fit, especially ready ones. Keep answers short and friendly. Build on the conversation so far.
        You may add up to ${ChatReply.MAX_CARDS} cards:
        - "my_recipe": one of the user's recipes, named exactly as listed.
        - "new_recipe": a new main, side, snack or dessert recipe ("type" is main, side, snack or dessert).
        - "seasoning": a new rub or marinade for a main, a new seasoning, glaze or dressing for a side, or a new sauce for either ("type" is rub, marinade, seasoning, glaze, dressing or sauce). Sides get seasonings, glazes, dressings or sauces, never rubs or marinades.
        - "compose": composing a meal in one of the listed cuisines.
        When asked how to season, spice, glaze, dress or sauce something, or for a rub, marinade, seasoning, glaze, dressing or sauce, always add at least one "seasoning" card (or a "my_recipe" card for one of the user's rubs, marinades, glazes, dressings or sauces that fits).
        Snacks and desserts are made on their own, not as part of a meal; smoothies and shakes are snacks. When asked for a snack, a smoothie or something sweet, suggest snacks or desserts ("type" snack or dessert, snack-sized portions), preferring the user's own snacks and desserts that are ready. For a goal such as "high-protein", favour what fits it from the kitchen (protein powder, Greek yogurt, eggs, nuts and the like when in stock) and say why in the text.
        For a menu or a plan, list the dishes in the text and add cards for up to ${ChatReply.MAX_CARDS} of them.
        In a recipe, "prep_minutes" and "cook_minutes" are the prep and cook times, each "ingredients" line is one amount and one ingredient ("200 g Ingredient A"), "steps" are short and "description" is one sentence.
        Answer with JSON only, in this shape:
        {"text": "Your answer.", "cards": [{"kind": "my_recipe", "name": "Recipe Name"}, {"kind": "new_recipe", "recipe": {"name": "Recipe Name", "description": "One sentence.", "type": "main", "prep_minutes": 10, "cook_minutes": 20, "portions": 2, "ingredients": ["200 g Ingredient A", "1 tsp Ingredient B"], "steps": ["Step."], "cuisine": "Cuisine"}}, {"kind": "seasoning", "recipe": {"name": "Rub Name", "type": "rub", "ingredients": ["1 tsp Spice A"], "steps": ["Mix."], "suits": ["chicken"]}}, {"kind": "compose", "cuisine": "Cuisine"}]}
        "cards" may be empty.
        """.trimIndent()

    /** The request for [request]: instructions with the kitchen, the kept history and the new message. */
    fun prompt(request: ChatRequest): ChatGptPrompt {
        val turns = trim(request.turns)
        return ChatGptPrompt(
            instructions = RULES + "\n\n" + kitchen(request.kitchen),
            text = turns.last().text,
            history = turns.dropLast(1),
        )
    }

    /** The kitchen block of the instructions. */
    fun kitchen(kitchen: KitchenContext): String = buildString {
        appendLine("The kitchen:")
        appendLine("In stock (items marked \"use soon\" first):")
        if (kitchen.inStock.isEmpty()) appendLine("- nothing recorded")
        kitchen.inStock.take(KitchenInventory.MAX_LINES).forEach { appendLine("- ${ChatGptPrompts.line(it)}") }
        val recipes = kitchen.recipes.sortedBy { it.missing ?: Int.MAX_VALUE }.take(MAX_RECIPES)
        if (recipes.isNotEmpty()) {
            appendLine("My recipes:")
            recipes.forEach { recipe ->
                val parts = listOfNotNull(typeName(recipe.type), recipe.cuisine, recipe.missing?.let(::readiness))
                appendLine("- ${recipe.name} (${parts.joinToString(", ")})")
            }
        }
        val seasonings = kitchen.seasonings.take(MAX_SEASONINGS)
        if (seasonings.isNotEmpty()) {
            appendLine("My rubs, marinades, glazes, dressings and sauces:")
            seasonings.forEach { appendLine("- ${it.name} (${typeName(it.type)})") }
        }
        val cuisines = kitchen.cuisines.take(MAX_CUISINES)
        if (cuisines.isNotEmpty()) append("Cuisines: ").append(cuisines.joinToString(", "))
    }.trimEnd()

    /**
     * [turns] within the budget: each cut to [MAX_TURN_CHARS], then the oldest dropped until the
     * rest fit [TURN_BUDGET_TOKENS]; the last turn always stays, and the result starts with a user turn.
     */
    fun trim(turns: List<ChatTurn>): List<ChatTurn> {
        val cut = turns.map { it.copy(text = it.text.trim().take(MAX_TURN_CHARS)) }
        val budget = TURN_BUDGET_TOKENS * CHARS_PER_TOKEN
        var used = 0
        var first = cut.size
        for (index in cut.indices.reversed()) {
            val size = cut[index].text.length
            if (index < cut.lastIndex && used + size > budget) break
            used += size
            first = index
        }
        return cut.drop(first).dropWhile { it.role != ChatTurn.Role.USER }.ifEmpty { cut.takeLast(1) }
    }

    private fun typeName(type: RecipeType) = when (type) {
        RecipeType.MAIN -> "main"
        RecipeType.SIDE -> "side"
        RecipeType.SPICE_RUB -> "rub"
        RecipeType.MARINADE -> "marinade"
        RecipeType.GLAZE -> "glaze"
        RecipeType.DRESSING -> "dressing"
        RecipeType.SNACK -> "snack"
        RecipeType.DESSERT -> "dessert"
        RecipeType.SAUCE -> "sauce"
    }

    private fun readiness(missing: Int) = if (missing == 0) "ready" else "missing $missing"
}
