package com.asmahood.sous.ai.chatgpt

import com.asmahood.sous.ai.ChatTurn
import com.asmahood.sous.ai.InventoryLine
import com.asmahood.sous.ai.PhotoExtractRequest
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.ai.RubRequest
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.ai.nano.NanoPrompts
import com.asmahood.sous.engine.model.RecipeType
import java.util.Base64

/**
 * A request's text: [instructions] and the user [text], with any page [images] (JPEG). A chat also
 * sends the earlier turns as [history], oldest first, before [text].
 */
class ChatGptPrompt(
    val instructions: String,
    val text: String,
    val images: List<ByteArray> = emptyList(),
    val history: List<ChatTurn> = emptyList(),
)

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
            RecipeType.SNACK -> "snack"
            RecipeType.DESSERT -> "dessert"
            else -> "main"
        }
        val text = buildString {
            when (request.type) {
                RecipeType.SNACK, RecipeType.DESSERT -> {
                    appendLine("Suggest up to $MAX_IDEAS new $type recipes that use what is in this kitchen.")
                    appendLine(
                        "A $type is made on its own, not as part of a meal: each portion is one snack-sized serving" +
                            (if (request.type == RecipeType.SNACK) "; smoothies and shakes count as snacks, and a scoop of protein powder is a fine amount." else "."),
                    )
                }
                else -> appendLine("Suggest up to $MAX_IDEAS new $type dish recipes that use what is in this kitchen.")
            }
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
                    "\"prep_minutes\" and \"cook_minutes\" are the prep and cook times; together they are the total " +
                    "time. Each \"ingredients\" line is one amount and one ingredient (\"200 g rice\"), amounts for " +
                    "the portions asked. \"steps\" are short. \"description\" is one sentence. Give every field: " +
                    "estimate rather than leave one out.",
            )
            appendLine()
            appendLine("Answer with JSON only, in this shape:")
            append(
                """{"recipes": [{"name": "Name", "description": "One sentence.", "type": "$type", "prep_minutes": 10, "cook_minutes": 20, """ +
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
                    "\"prep_minutes\" and \"cook_minutes\" are the prep and cook times when the page gives them " +
                    "apart; give \"minutes\" only when it gives just a total time.",
            )
            appendLine(
                "When part of the page is hard to read (blurred, cut off, faded or handwritten), give your best guess " +
                    "for it and rate it low, rather than leaving it out. Leave a field out only when the page has " +
                    "nothing at all to go on for it. \"confidence\" rates how sure you are of each field you give, " +
                    "0 to 1 (\"times\" for the times), and of each ingredient line in the same order; rate every " +
                    "field you give.",
            )
            appendLine()
            appendLine("Answer with JSON only, in this shape:")
            append(
                """{"recipes": [{"name": "Name", "type": "main", "prep_minutes": 10, "cook_minutes": 20, "portions": 4, """ +
                    """"ingredients": ["200 g A"], "steps": ["Step."], "cuisine": "Cuisine", """ +
                    """"confidence": {"name": 0.9, "times": 0.5, "portions": 0.8, "steps": 0.4, "ingredients": [0.9]}}]}""",
            )
        }
        return ChatGptPrompt(INSTRUCTIONS, text, request.pages)
    }

    /** A page as a data URL for `input_image`. */
    fun dataUrl(jpeg: ByteArray): String = "data:image/jpeg;base64,${Base64.getEncoder().encodeToString(jpeg)}"

    /** A kitchen line: "Spinach (200 g), use soon". */
    internal fun line(item: InventoryLine): String {
        val amount = item.amount?.let { value ->
            val number = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
            listOfNotNull(number, item.unit).joinToString(" ")
        }
        val name = if (amount == null) item.name else "${item.name} ($amount)"
        return if (item.useSoon) "$name, use soon" else name
    }
}
