package com.asmahood.sous.ai.chatgpt

import com.asmahood.sous.ai.ChatTurn
import com.asmahood.sous.ai.CookPlanRequest
import com.asmahood.sous.ai.InventoryLine
import com.asmahood.sous.ai.PhotoExtractRequest
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.ai.RubRequest
import com.asmahood.sous.ai.SeasoningIdeasRequest
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.ai.nano.NanoPrompts
import com.asmahood.sous.engine.model.Protein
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

    /** At most this many seasoning options are asked for (#390, AC7). */
    const val MAX_SEASONING_OPTIONS = 3

    /** At most this many ingredient lines per new seasoning. */
    const val MAX_SEASONING_LINES = 8

    /**
     * Ask AI in the seasoning picker (#390, design section 6), for Gemini and ChatGPT alike: up to
     * [MAX_SEASONING_OPTIONS] options for the dish, each one of the user's library seasonings that
     * suits its cut, cuisine and cooking method, or a new one made mostly from the kitchen.
     */
    fun seasoningIdeas(request: SeasoningIdeasRequest): ChatGptPrompt {
        val dish = request.dish
        val kind = dish.kind.word
        val kinds = dish.kind.plural
        val marinade = dish.kind == SeasoningKind.MARINADE
        val text = buildString {
            appendLine("Suggest a $kind for one dish: up to $MAX_SEASONING_OPTIONS options, from my $kinds or new ones.")
            appendLine()
            appendLine("The dish: ${dish.name}")
            dish.protein?.takeIf { it != Protein.NONE }?.let { appendLine("Protein: ${it.name.lowercase()}") }
            dish.cuisine?.let { appendLine("Cuisine: $it") }
            appendLine("Portions: ${dish.portions}")
            if (dish.method.isNotEmpty()) {
                appendLine("How it's cooked:")
                dish.method.forEachIndexed { index, step -> appendLine("${index + 1}. $step") }
            }
            appendLine()
            if (request.library.isNotEmpty()) {
                appendLine("My $kinds (reference: name, cuisine, key ingredients):")
                request.library.forEach { item ->
                    val parts = listOfNotNull(item.name, item.cuisine, item.ingredients.takeIf { it.isNotEmpty() }?.joinToString(", "))
                    appendLine("- ${item.ref}: ${parts.joinToString("; ")}")
                }
            } else {
                appendLine("I have no $kinds yet.")
            }
            if (request.avoidNames.isNotEmpty()) {
                appendLine("Already used with this dish, do not suggest: ${request.avoidNames.joinToString(", ")}")
            }
            appendLine("Spices and staples in stock: ${request.inStock.joinToString(", ")}")
            appendLine()
            appendLine(
                "Each option is either one of my $kinds, by its reference, or a new $kind. Only suggest a $kind that " +
                    "suits this dish's cut, cuisine and cooking method: read the name and the steps for how it's cut " +
                    "and cooked. For example, a tandoori marinade is for pieces cooked hot and fast, not for a whole " +
                    "roast chicken. Prefer my $kinds when one fits; fewer than $MAX_SEASONING_OPTIONS good options " +
                    "is better than a poor one, and no options at all is a fine answer.",
            )
            appendLine(
                "A new $kind is made mostly from what is in stock. Write each ingredient with its common name " +
                    "(as in the stock list when it is there), one amount and one ingredient per line " +
                    "(\"1 tsp smoked paprika\"), at most $MAX_SEASONING_LINES lines, amounts for the portions above. " +
                    "\"steps\" are 1 to 3 short steps. \"type\" is $kind.",
            )
            appendLine("\"reason\" says in one short sentence why it suits this dish.")
            if (marinade && !dish.hasMarinateTime) {
                appendLine("For a new marinade, \"marinate_hours\" is how long to marinate this dish, as a number of hours.")
            }
            appendLine()
            appendLine("Answer with JSON only, in this shape, where L1 stands for a reference from my list:")
            val hours = if (marinade && !dish.hasMarinateTime) ", \"marinate_hours\": 4" else ""
            append(
                """{"options": [{"library": "L1", "reason": "Why it suits the dish."}, """ +
                    """{"recipe": {"name": "Name", "type": "$kind", "ingredients": ["1 tbsp A", "1 tsp B"], """ +
                    """"steps": ["Step."], "cuisine": "Cuisine"}, "reason": "Why it suits the dish."$hours}]}""",
            )
        }
        return ChatGptPrompt(INSTRUCTIONS, text)
    }

    /** The fewest lines a cooking plan asks for (#396). */
    const val MIN_PLAN_LINES = 5

    /** The most lines a cooking plan asks for, and keeps (#396). */
    const val MAX_PLAN_LINES = 12

    /**
     * An AI cooking plan for a meal cooked now (#396, design section 4), for Gemini and ChatGPT
     * alike: [MIN_PLAN_LINES] to [MAX_PLAN_LINES] timed lines, grouped by moment, so every dish is
     * ready when we eat. Times are minutes before eating; each line names its dish by reference.
     */
    fun cookPlan(request: CookPlanRequest): ChatGptPrompt {
        val text = buildString {
            appendLine(
                "Plan when to do what so a meal of several dishes is all ready together when we eat. " +
                    "We eat in ${request.minutesUntilEat} minutes.",
            )
            appendLine()
            appendLine("The dishes (reference: name):")
            request.dishes.forEach { dish ->
                appendLine()
                val role = dish.role.name.lowercase()
                appendLine("${dish.ref}: ${dish.name} ($role)")
                val times = listOfNotNull(
                    dish.prepMinutes?.let { "prep $it minutes" },
                    dish.cookMinutes?.let { "cook $it minutes" },
                )
                appendLine("Times: ${times.joinToString(", ").ifEmpty { "not given" }}")
                dish.enteredMinutes?.let { appendLine("I expect it to take $it minutes in all this time.") }
                if (dish.reheatOnly) appendLine("Made ahead: it only needs reheating.")
                if (dish.ingredients.isNotEmpty()) appendLine("Ingredients: ${dish.ingredients.joinToString("; ")}")
                dish.seasonings.forEach { seasoning ->
                    appendLine("Its ${seasoning.kind}, ${seasoning.name}, made first:")
                    seasoning.steps.forEachIndexed { index, step -> appendLine("  ${index + 1}. $step") }
                }
                if (dish.steps.isNotEmpty()) {
                    appendLine("Steps:")
                    dish.steps.forEachIndexed { index, step -> appendLine("  ${index + 1}. $step") }
                }
            }
            appendLine()
            appendLine(
                "Write $MIN_PLAN_LINES to $MAX_PLAN_LINES short lines, grouped by moment, not a minute-by-minute script: " +
                    "the moments that matter, such as preheating the oven once for every dish that needs it, starting " +
                    "a dish while another cooks, and finishing touches. One line may cover several dishes.",
            )
            appendLine(
                "\"minutes_before\" is a whole number of minutes before we eat: 0 is when we eat, and nothing comes " +
                    "after it. Everything is ready at 0. If there isn't enough time, plan as if there were; the app " +
                    "moves the plan later.",
            )
            appendLine(
                "\"dish\" is the reference of the dish the line is mainly about, or leave it out for a line about " +
                    "none or all of them. \"text\" is one short instruction.",
            )
            appendLine()
            appendLine("Answer with JSON only, in this shape, earliest line first, where D1 stands for a reference from the list:")
            append(
                """{"lines": [{"minutes_before": 45, "dish": "D1", "text": "Preheat the oven to 220°C."}, """ +
                    """{"minutes_before": 5, "text": "Warm the plates."}]}""",
            )
        }
        return ChatGptPrompt(INSTRUCTIONS, text)
    }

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
            if (request.type == RecipeType.MAIN || request.type == RecipeType.SIDE) appendLine(COMPONENT)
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
            appendLine(COMPONENT)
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

    /**
     * Asks for a recipe's own seasoning apart (#391), so the user can save it as its own recipe and
     * link it as the dish's Comes with.
     */
    private const val COMPONENT =
        "When the recipe has its own rub, marinade, sauce, glaze or dressing as a separate list of ingredients " +
            "(\"For the marinade\"), put it in \"component\": {\"kind\": \"marinade\", \"name\": \"Name\", " +
            "\"ingredients\": [\"1 tbsp A\"], \"steps\": [\"Step.\"], \"marinate_hours\": 2} and leave its lines out of " +
            "\"ingredients\". \"kind\" is one of rub, marinade, sauce, glaze, dressing; \"marinate_hours\" only for a " +
            "marinade. Only one; leave \"component\" out when there is none."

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
