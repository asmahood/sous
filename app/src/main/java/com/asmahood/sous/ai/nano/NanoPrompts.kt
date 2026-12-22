package com.asmahood.sous.ai.nano

import com.asmahood.sous.ai.IngredientAmount
import com.asmahood.sous.ai.RubRequest
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Protein

/** A prompt for the on-device model, with how freely and how much it may answer. */
data class NanoPrompt(val text: String, val temperature: Float, val maxOutputTokens: Int)

/**
 * The prompts [GeminiNanoProvider] sends. Each states the JSON shape from AiDrafts.kt (read back by
 * the tolerant AiDraftParser) and carries only the request's minimal data. Kept short: the model's
 * window is about 4,000 tokens, answer included.
 */
object NanoPrompts {

    fun substitutes(request: SubstituteRequest): NanoPrompt {
        val missing = describe(request.missing)
        val text = buildString {
            appendLine("You are a cooking assistant. Suggest substitutes for a missing ingredient.")
            appendLine()
            appendLine("Recipe: ${request.recipeName} (${role(request.dishRole)})")
            appendLine("Missing ingredient: $missing")
            appendLine("In stock: ${request.inStock.joinToString(", ")}")
            appendLine()
            appendLine(
                "Choose up to ${request.maxSuggestions} substitutes for ${request.missing.name}, only from the " +
                    "in-stock list, spelled exactly as listed. A substitute is one ingredient, or two or three used " +
                    "together. Leave out anything that would not work in this recipe. " +
                    "\"for\" is an amount of ${request.missing.name}; each part's \"amount\" is how much of it " +
                    "replaces that amount. Write amounts as a number and a unit (g, kg, ml, l, tsp, tbsp, cup) or " +
                    "just a number for whole items. " +
                    "\"note\" says in a few words how it changes the dish, for example \"less tangy\".",
            )
            appendLine("If nothing in stock works, answer {\"substitutes\": []}.")
            appendLine()
            appendLine("Answer with JSON only, in this shape, where A and B stand for names from the in-stock list:")
            append(
                """{"substitutes": [{"for": "1 cup", "parts": [{"ingredient": "A", "amount": "1 cup"}, """ +
                    """{"ingredient": "B", "amount": "1 tbsp"}], "note": "a little thinner"}, """ +
                    """{"for": "1 cup", "parts": [{"ingredient": "A", "amount": "1 cup"}], "note": "thicker"}]}""",
            )
        }
        return NanoPrompt(text, temperature = 0.2f, maxOutputTokens = 400)
    }

    fun rubs(request: RubRequest): NanoPrompt {
        val kind = request.kind.word
        val kinds = request.kind.plural
        val text = buildString {
            appendLine("You are a cooking assistant. Suggest $kinds${if (request.kind.forSide) " for a side dish" else ""}.")
            appendLine()
            request.protein?.takeIf { it != Protein.NONE }?.let { appendLine("For: ${protein(it)}") }
            request.baseCuisine?.let { appendLine("The dish's cuisine: $it") }
            request.chosenCuisine?.let { appendLine("Cuisine for the ideas: $it") }
            request.portions?.let { appendLine("Amounts for: $it portions") }
            appendLine("Spices and staples in stock: ${request.inStock.joinToString(", ")}")
            if (request.avoidNames.isNotEmpty()) {
                appendLine("Already have, do not repeat: ${request.avoidNames.joinToString(", ")}")
            }
            appendLine()
            appendLine(
                "Suggest up to $MAX_RUB_IDEAS different $kinds made mostly from what is in stock. " +
                    "\"type\" is $kind. \"ingredients\" are at most $MAX_RUB_LINES lines, each one amount and one ingredient: " +
                    "never two ingredients on a line (not \"1 tsp A and B\"), and no ingredient twice. " +
                    "\"steps\" are 1 or 2 short steps. " +
                    "\"suits\" lists proteins from: ${Protein.entries.filter { it != Protein.NONE }.joinToString(", ") { protein(it) }}.",
            )
            appendLine()
            appendLine("Answer with JSON only, in this shape, where A and B stand for ingredients and P for a protein from the list:")
            append(
                """{"recipes": [{"name": "Name", "type": "$kind", "ingredients": ["1 tbsp A", "1 tsp B"], """ +
                    """"steps": ["Step."], "suits": ["P"], "cuisine": "Cuisine"}]}""",
            )
        }
        return NanoPrompt(text, temperature = 0.6f, maxOutputTokens = RUBS_MAX_OUTPUT_TOKENS)
    }

    /** At most this many rub, marinade, seasoning, glaze or dressing ideas are asked for. */
    const val MAX_RUB_IDEAS = 3

    /** At most this many ingredient lines per idea, to keep the answer short. */
    const val MAX_RUB_LINES = 6

    /** Enough for [MAX_RUB_IDEAS] short ideas; each token is time on the phone (~20 s for 3). */
    const val RUBS_MAX_OUTPUT_TOKENS = 600

    private fun describe(ingredient: IngredientAmount): String {
        val amount = ingredient.amount?.let { value ->
            val number = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
            listOfNotNull(number, ingredient.unit).joinToString(" ")
        }
        return if (amount == null) ingredient.name else "${ingredient.name} ($amount)"
    }

    private fun role(role: DishRole): String = when (role) {
        DishRole.MAIN -> "main dish"
        DishRole.SIDE -> "side dish"
        DishRole.SEASONING -> "rub or marinade"
        DishRole.SNACK -> "snack"
        DishRole.DESSERT -> "dessert"
    }

    private fun protein(protein: Protein): String = protein.name.lowercase()
}
