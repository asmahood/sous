package com.asmahood.sous.ai.chatgpt

import com.asmahood.sous.ai.ChatTurn
import com.asmahood.sous.ai.CookPlanRequest
import com.asmahood.sous.ai.IdeaKind
import com.asmahood.sous.ai.InventoryLine
import com.asmahood.sous.ai.PhotoExtractRequest
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.ai.RubRequest
import com.asmahood.sous.ai.SeasoningIdeasRequest
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.ai.SidesWanted
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.ai.nano.NanoPrompts
import com.asmahood.sous.engine.model.Protein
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
            appendLine("Suggest a $kind for one dish: give $MAX_SEASONING_OPTIONS options, from my $kinds or new ones.")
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
                    "roast chicken. Give $MAX_SEASONING_OPTIONS clearly different options. Prefer my $kinds when " +
                    "they fit; when fewer than $MAX_SEASONING_OPTIONS of mine fit, make up the rest with new ones " +
                    "from what is in stock. Give fewer than $MAX_SEASONING_OPTIONS only when neither my $kinds nor " +
                    "the stock can make a good one: a poor option is worse than a missing one.",
            )
            appendLine(
                "A new $kind is made mostly from what is in stock. Write each ingredient with its common name " +
                    "(as in the stock list when it is there), one amount and one ingredient per line " +
                    "(\"1 tsp smoked paprika\"), at most $MAX_SEASONING_LINES lines, amounts for the portions above. " +
                    "\"steps\" are 1 to 3 short steps. \"type\" is $kind.",
            )
            appendLine(
                "A new $kind's name describes what is in it: only name a flavour or ingredient (citrus, lemon, " +
                    "lime, honey, ginger, ...) that is in its ingredients.",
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
                "Every dish must be cooked. Give each dish at least one line of its own, with its reference as \"dish\": " +
                    "when to start it and its main cooking (such as searing, baking or simmering), timed so it's done " +
                    "when we eat. The last line is at 0 or just before.",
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

    /**
     * New ideas (#49, #398), for Gemini and ChatGPT alike: [MAX_IDEAS] whole meals (a new main plus
     * sides, each side one of the user's by reference or a new one), snacks or desserts. True to the
     * cuisine and the other picks first, the kitchen only a tie-breaker; deliberately spread from
     * cookable now to worth a shop; clearly different from the user's own recipes.
     */
    fun recipes(request: RecipeIdeasRequest): ChatGptPrompt =
        ChatGptPrompt(INSTRUCTIONS, if (request.kind == IdeaKind.MEAL) meals(request) else singles(request))

    private fun singles(request: RecipeIdeasRequest): String {
        val type = if (request.kind == IdeaKind.SNACK) "snack" else "dessert"
        return buildString {
            appendLine("Suggest $MAX_IDEAS new $type recipes, true to the cuisine and the choices below.")
            appendLine(
                "A $type is made on its own, not as part of a meal: each portion is one snack-sized serving" +
                    (if (request.kind == IdeaKind.SNACK) "; smoothies and shakes count as snacks, and a scoop of protein powder is a fine amount." else "."),
            )
            if (request.kind == IdeaKind.DESSERT) appendLine(DESSERT)
            appendLine()
            choices(request, "Every idea")
            existing(request, "${type}s")
            kitchen(request)
            appendLine()
            appendLine(PRIORITY)
            cuisineRule(request.cuisine, "Every idea")
            appendLine(SPREAD)
            appendLine(
                "\"type\" is $type. \"prep_minutes\" and \"cook_minutes\" are the prep and cook times; together they " +
                    "are the total time. $TIMES $FIELDS \"why\" says in one short sentence why it fits what I asked for. $WHY",
            )
            appendLine()
            appendLine("Answer with JSON only, in this shape, the $MAX_IDEAS ideas in the order above:")
            append(
                """{"recipes": [{"name": "Name", "description": "One sentence.", "type": "$type", "prep_minutes": 10, "cook_minutes": 20, """ +
                    """"portions": ${request.portions}, "ingredients": ["200 g A", "1 tsp B"], "steps": ["Step."], """ +
                    """"cuisine": "Cuisine", "why": "Why it fits."}]}""",
            )
        }
    }

    private fun meals(request: RecipeIdeasRequest): String = buildString {
        val sides = when (request.sides) {
            SidesWanted.ONE -> "one side dish"
            SidesWanted.TWO -> "two side dishes"
            SidesWanted.ANY -> "one or two side dishes"
        }
        appendLine("Suggest $MAX_IDEAS whole meals, each a new main dish with $sides, true to the cuisine and the choices below.")
        appendLine()
        choices(request, "Every meal")
        request.maxMinutes?.let { appendLine("The whole meal is ready in at most $it minutes, its dishes cooked side by side.") }
        if (request.librarySides.isNotEmpty()) {
            appendLine("My side dishes (reference: name; cuisine; key ingredients):")
            request.librarySides.forEach { side ->
                val parts = listOfNotNull(side.name, side.cuisine, side.ingredients.takeIf { it.isNotEmpty() }?.joinToString(", "))
                appendLine("- ${side.ref}: ${parts.joinToString("; ")}")
            }
        } else {
            appendLine("I have no side dishes saved.")
        }
        if (request.librarySeasonings.isNotEmpty()) {
            appendLine("My rubs, marinades, glazes, dressings and sauces (reference: kind: name; cuisine; key ingredients):")
            request.librarySeasonings.forEach { item ->
                val parts = listOfNotNull(item.name, item.cuisine, item.ingredients.takeIf { it.isNotEmpty() }?.joinToString(", "))
                val kind = item.kind?.word?.let { "$it: " }.orEmpty()
                appendLine("- ${item.ref}: $kind${parts.joinToString("; ")}")
            }
        }
        existing(request, "mains and sides")
        kitchen(request)
        appendLine()
        appendLine(PRIORITY)
        cuisineRule(request.cuisine, "Every dish (the main and every new side)")
        appendLine(SPREAD)
        appendLine(
            "The main is always a new dish. Each side is either one of my side dishes, by its reference, or a new side " +
                "recipe. Use one of mine only when a cook from the cuisine would serve it with this main: its cuisine " +
                "is listed, and one with no cuisine only when it is a usual side in this cuisine, like plain steamed " +
                "rice. Otherwise write a new side of the cuisine. \"reason\" says in one short sentence why the side " +
                "goes with this main. $WHY",
        )
        appendLine(
            "A dish may be seasoned the way it would be in this cuisine: a main with a rub, marinade or sauce; a new side " +
                "with a seasoning, glaze, dressing or sauce (a rub can season a side too). Give it as \"seasoning\": " +
                "{\"kind\": \"marinade\", \"library\": \"L1\"} for one of mine, or {\"kind\": \"marinade\", " +
                "\"recipe\": {…}} for a new one, at most $MAX_SEASONING_LINES ingredient lines. Leave \"seasoning\" out " +
                "when the dish has none. The dish's own \"ingredients\" never repeat its seasoning's lines: a marinated " +
                "bulgogi lists the beef and vegetables, not the marinade's soy sauce and ginger again.",
        )
        appendLine(
            "A marinated main gives \"marinate_hours\", how long to marinate it, as a number of hours. " +
                marinadeLimit(request.minutesToNextMeal),
        )
        appendLine(
            "\"type\" is main or side. \"prep_minutes\" and \"cook_minutes\" are each dish's prep and cook times. " +
                "$TIMES $FIELDS \"why\" says in one short sentence why the meal fits what I asked for. $WHY",
        )
        appendLine()
        appendLine(
            "Answer with JSON only, in this shape, the $MAX_IDEAS meals in the order above, where S1 and L1 stand for " +
                "references from my lists:",
        )
        append(
            """{"meals": [{"why": "Why it fits.", "main": {"name": "Name", "description": "One sentence.", "type": "main", """ +
                """"prep_minutes": 10, "cook_minutes": 20, "portions": ${request.portions}, "ingredients": ["200 g A", "1 tsp B"], """ +
                """"steps": ["Step."], "cuisine": "Cuisine", "seasoning": {"kind": "marinade", "recipe": {"name": "Name", """ +
                """"type": "marinade", "ingredients": ["1 tbsp C"], "steps": ["Step."]}}, "marinate_hours": 2}, """ +
                """"sides": [{"existing": "S1", "reason": "Why it goes with the main."}, {"recipe": {"name": "Name", "type": "side", """ +
                """"prep_minutes": 5, "cook_minutes": 10, "portions": ${request.portions}, "ingredients": ["100 g D"], "steps": ["Step."], """ +
                """"cuisine": "Cuisine", "seasoning": {"kind": "dressing", "library": "L1"}}, "reason": "Why it goes with the main."}]}]}""",
        )
    }

    /** The user's picks: cuisine, time (for a single recipe), portions and what [every] idea must use. */
    private fun StringBuilder.choices(request: RecipeIdeasRequest, every: String) {
        request.cuisine?.let { appendLine("Cuisine: $it") }
        if (request.kind != IdeaKind.MEAL) request.maxMinutes?.let { appendLine("Ready in at most $it minutes") }
        appendLine("Portions: ${request.portions}")
        if (request.mustUse.isNotEmpty()) appendLine("$every must use: ${request.mustUse.joinToString(", ")}")
    }

    /** The user's own recipes, by name and cuisine, that new dishes must be clearly different from. */
    private fun StringBuilder.existing(request: RecipeIdeasRequest, what: String) {
        if (request.existing.isEmpty()) return
        val names = request.existing.joinToString(", ") { recipe -> recipe.cuisine?.let { "${recipe.name} ($it)" } ?: recipe.name }
        appendLine("My $what already: $names")
        appendLine(
            "Every new dish must be clearly different from these: not the same dish under another name, and not a minor " +
                "variation of one.",
        )
    }

    private fun StringBuilder.kitchen(request: RecipeIdeasRequest) {
        appendLine("In my kitchen (items marked \"use soon\" are best used first):")
        request.inventory.forEach { appendLine("- ${line(it)}") }
    }

    /** The cookable-now idea's marinade limit (#398, AC7), from the minutes until the next meal. */
    private fun marinadeLimit(minutes: Int?): String = when {
        minutes == null -> "The first idea, cookable now, avoids long marinades."
        minutes < MINUTES_PER_HOUR -> "The first idea, cookable now, has no marinade: we eat too soon."
        else -> {
            val hours = minutes / MINUTES_PER_HOUR
            "The first idea, cookable now, marinates for at most $hours ${if (hours == 1) "hour" else "hours"}: that's when we eat next."
        }
    }

    private const val MINUTES_PER_HOUR = 60

    /**
     * When a [cuisine] is picked (#406): [every] dish is of that cuisine, and says so in "cuisine" so
     * Sous can drop one that isn't.
     */
    private fun StringBuilder.cuisineRule(cuisine: String?, every: String) {
        if (cuisine == null) return
        appendLine(
            "$every is a $cuisine dish that a $cuisine cook would recognise: no fusion, and nothing from another " +
                "cuisine. Give \"cuisine\" for every dish: \"$cuisine\" when it is one.",
        )
    }

    /** What comes first (#398, AC2): the cuisine and the picks, then the kitchen. */
    internal const val PRIORITY =
        "Be true to the cuisine and my other choices first: dishes a cook from that cuisine would recognise. What is in " +
            "my kitchen is only a tie-breaker between equally good dishes; buying ingredients is fine. Basic staples " +
            "(flour, sugar, oil, salt and the like) may be missing too: list them like any other ingredient."

    /** The spread of the ideas (#398, AC3). */
    internal const val SPREAD =
        "Make the $MAX_IDEAS ideas deliberately different in how much I'd need to buy: the first cookable with what is " +
            "in my kitchen, or as close to it as the cuisine allows; the second needing a few items; the third the best " +
            "fit for what I asked even if it needs a shop. The spread never bends the cuisine: when no dish true to it " +
            "is cookable now, the first idea is the true one that needs the fewest items bought."

    /** Realistic times (#406): every step counts, marinating apart. */
    internal const val TIMES =
        "The times are honest for a home cook doing every step: cooking rice, soaking, resting, chilling, frying, " +
            "soaking in syrup and cooling all count. Marinating counts only in \"marinate_hours\". Don't round down " +
            "to look quick. Give each step that takes time its duration (\"Fry for 4-5 minutes.\", \"Chill for 1 hour.\")."

    /** A dessert is sweet (#406). */
    internal const val DESSERT =
        "Every dessert is a sweet dish eaten as a dessert, never a savoury one (no savoury pancakes or fritters)."

    /** Specific reasons (#406). */
    internal const val WHY =
        "Name something about this dish (its flavour, technique, texture, or how it balances the meal), never a " +
            "generic phrase like \"uses ingredients from your kitchen\" or \"quick and easy\"."

    private const val FIELDS =
        "Each \"ingredients\" line is one amount and one ingredient (\"200 g rice\"), amounts for the portions asked. " +
            "\"steps\" are short. \"description\" is one sentence. Give every field: estimate rather than leave one out."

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
