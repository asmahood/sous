package com.asmahood.sous.ai.chatgpt

import com.asmahood.sous.ai.InventoryLine
import com.asmahood.sous.ai.PhotoExtractRequest
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.ai.RubRequest
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.ai.nano.NanoPrompts
import com.asmahood.sous.engine.model.RecipeType
import java.util.Base64

/** A Responses request's text: [instructions] and the user [text], with any page [images] (JPEG). */
class ChatGptPrompt(val instructions: String, val text: String, val images: List<ByteArray> = emptyList())

/**
 * The prompts [ChatGptProvider] sends. Each asks for the JSON shapes in AiDrafts.kt, read back by
 * the tolerant AiDraftParser, and carries only the request's minimal data. Substitutes and rubs say
 * what the on-device prompts say, so a draft reads the same whichever model wrote it.
 */
object ChatGptPrompts {

    const val INSTRUCTIONS =
        "You are a cooking assistant inside a kitchen app. Follow the request exactly and answer with JSON only, " +
            "in the shape asked for, with no other text."

    /** At most this many recipe ideas are asked for (#49 AC4). */
    const val MAX_IDEAS = 3

    fun substitutes(request: SubstituteRequest) = ChatGptPrompt(INSTRUCTIONS, NanoPrompts.substitutes(request).text)

    fun rubs(request: RubRequest) = ChatGptPrompt(INSTRUCTIONS, NanoPrompts.rubs(request).text)

    fun recipes(request: RecipeIdeasRequest): ChatGptPrompt {
        val type = when (request.type) {
            RecipeType.SIDE -> "side"
            else -> "main"
        }
        val text = buildString {
            appendLine("Suggest up to $MAX_IDEAS new $type dish recipes that use what is in this kitchen.")
            appendLine()
            appendLine("In the kitchen (items marked \"use soon\" should be used first):")
            request.inventory.forEach { appendLine("- ${line(it)}") }
            if (request.mustUse.isNotEmpty()) appendLine("Every idea must use: ${request.mustUse.joinToString(", ")}")
            request.cuisine?.let { appendLine("Cuisine: $it") }
            request.maxMinutes?.let { appendLine("Ready in at most $it minutes") }
            appendLine("Portions: ${request.portions}")
            if (request.avoidNames.isNotEmpty()) {
                appendLine("Already have these recipes, do not repeat them: ${request.avoidNames.joinToString(", ")}")
            }
            appendLine()
            appendLine(
                "Use mostly what is in the kitchen; a few common staples are fine. \"type\" is $type. " +
                    "\"minutes\" is the total time. Each \"ingredients\" line is one amount and one ingredient " +
                    "(\"200 g rice\"), amounts for the portions asked. \"steps\" are short. " +
                    "\"description\" is one sentence.",
            )
            appendLine()
            appendLine("Answer with JSON only, in this shape:")
            append(
                """{"recipes": [{"name": "Name", "description": "One sentence.", "type": "$type", "minutes": 30, """ +
                    """"portions": ${request.portions}, "ingredients": ["200 g A", "1 tsp B"], "steps": ["Step."], """ +
                    """"cuisine": "Cuisine"}]}""",
            )
        }
        return ChatGptPrompt(INSTRUCTIONS, text)
    }

    fun photos(request: PhotoExtractRequest): ChatGptPrompt {
        val text = buildString {
            appendLine(
                "These ${request.pages.size} photo(s) show one recipe, page by page, from a cookbook or a recipe card. " +
                    "Read it exactly as written: do not invent or change ingredients, amounts or steps.",
            )
            appendLine(
                "\"type\" is one of main, side, rub, marinade. Each \"ingredients\" line is as printed. " +
                    "\"confidence\" rates how clearly you could read each field, 0 to 1, and each ingredient line in " +
                    "the same order. Leave out a field you can't read.",
            )
            appendLine()
            appendLine("Answer with JSON only, in this shape:")
            append(
                """{"recipes": [{"name": "Name", "type": "main", "minutes": 30, "portions": 4, """ +
                    """"ingredients": ["200 g A"], "steps": ["Step."], "cuisine": "Cuisine", """ +
                    """"confidence": {"name": 0.9, "minutes": 0.5, "portions": 0.8, "steps": 0.9, "ingredients": [0.9]}}]}""",
            )
        }
        return ChatGptPrompt(INSTRUCTIONS, text, request.pages)
    }

    /** A page as a data URL for `input_image`. */
    fun dataUrl(jpeg: ByteArray): String = "data:image/jpeg;base64,${Base64.getEncoder().encodeToString(jpeg)}"

    private fun line(item: InventoryLine): String {
        val amount = item.amount?.let { value ->
            val number = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
            listOfNotNull(number, item.unit).joinToString(" ")
        }
        val name = if (amount == null) item.name else "${item.name} ($amount)"
        return if (item.useSoon) "$name, use soon" else name
    }
}
