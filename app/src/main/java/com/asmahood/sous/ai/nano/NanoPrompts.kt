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
            appendLine("Answer with JSON only, in this shape (these names only show the shape):")
            append(
                """{"substitutes": [{"for": "1 cup", "parts": [{"ingredient": "Milk", "amount": "1 cup"}, """ +
                    """{"ingredient": "Lemon juice", "amount": "1 tbsp"}], "note": "a little thinner"}, """ +
                    """{"for": "1 cup", "parts": [{"ingredient": "Plain yogurt", "amount": "1 cup"}], "note": "thicker"}]}""",
            )
        }
        return NanoPrompt(text, temperature = 0.2f, maxOutputTokens = 400)
    }

    fun rubs(request: RubRequest): NanoPrompt {
        val text = buildString {
            appendLine("You are a cooking assistant. Suggest spice rubs or marinades.")
            appendLine()
            request.protein?.takeIf { it != Protein.NONE }?.let { appendLine("For: ${protein(it)}") }
            request.baseCuisine?.let { appendLine("The dish's cuisine: $it") }
            request.chosenCuisine?.let { appendLine("Cuisine for the ideas: $it") }
            appendLine("Spices and staples in stock: ${request.inStock.joinToString(", ")}")
            if (request.avoidNames.isNotEmpty()) {
                appendLine("Already have, do not repeat: ${request.avoidNames.joinToString(", ")}")
            }
            appendLine()
            appendLine(
                "Suggest up to 3 short rubs or marinades made mostly from what is in stock. " +
                    "\"type\" is rub or marinade. \"ingredients\" are lines with amounts. Keep \"steps\" to 1 to 3 short steps. " +
                    "\"suits\" lists proteins from: ${Protein.entries.filter { it != Protein.NONE }.joinToString(", ") { protein(it) }}.",
            )
            appendLine()
            appendLine("Answer with JSON only, in this shape:")
            append(
                """{"recipes": [{"name": "Smoky paprika rub", "type": "rub", "ingredients": ["1 tbsp smoked paprika", """ +
                    """"1 tsp garlic powder"], "steps": ["Mix and rub over the meat."], "suits": ["chicken", "pork"], """ +
                    """"cuisine": "American"}]}""",
            )
        }
        return NanoPrompt(text, temperature = 0.6f, maxOutputTokens = 768)
    }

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
    }

    private fun protein(protein: Protein): String = protein.name.lowercase()
}
