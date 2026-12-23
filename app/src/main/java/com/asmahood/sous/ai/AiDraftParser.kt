package com.asmahood.sous.ai

import com.asmahood.sous.engine.importer.ImportedComponent
import com.asmahood.sous.engine.importer.SeasoningComponents
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reads model output as drafts (shapes in AiDrafts.kt). Models wrap JSON in code fences or prose,
 * use strings for numbers and leave fields out, so this is tolerant, and it never throws: output
 * with nothing usable is [AiFailure.BadOutput].
 *
 * - The JSON is taken from the first `{` or `[` to the last `}` or `]`, so fences and prose around
 *   it don't matter. The wrapper object is optional: a bare list or a single item works too.
 * - Unknown keys are ignored. Numbers may be strings ("30", "30 min", "1/2").
 * - An item without its essentials is dropped and the others kept: a recipe needs a name and an
 *   ingredient line; a substitute needs a part, each a name with a positive amount (1 when not
 *   given), and drops whole if one of its parts can't be read. A field that can't be read is left
 *   empty. Confidences are clamped to 0..1.
 * - Amounts may carry their unit ("1 cup", "1 1/2 tbsp", "0.5"), or give it as a separate `unit`.
 * - An empty list is a valid answer (no ideas); a list whose every item was dropped is not.
 */
object AiDraftParser {

    private val json = Json { isLenient = true }

    fun parseSubstitutes(text: String): AiResult<List<AiSubstituteDraft>> =
        parseList(text, listKey = "substitutes", itemKey = "ingredient", ::readSubstitute)

    fun parseRecipes(text: String): AiResult<List<AiRecipeDraft>> =
        parseList(text, listKey = "recipes", itemKey = "name", ::readRecipe)

    /** One recipe, as from photos: the first usable recipe in the output. */
    fun parseRecipe(text: String): AiResult<AiRecipeDraft> = when (val result = parseRecipes(text)) {
        is AiResult.Success -> result.value.firstOrNull()?.let { AiResult.Success(it) } ?: BAD_OUTPUT
        is AiResult.Failed -> result
        is AiResult.Unavailable -> result
    }

    /**
     * Seasoning options for a dish (#390): each `{"library": "L3"}` or `{"recipe": {…}}`, with an
     * optional `reason` and, for a new one, `marinate_hours` (dropped unless above zero). An option
     * with neither, or a recipe without its essentials, is dropped; a library reference is kept as
     * written, for the caller to check against what it sent.
     */
    fun parseSeasoningOptions(text: String): AiResult<List<AiSeasoningOption>> =
        parseList(text, listKey = "options", itemKey = "reason", ::readSeasoningOption)

    private fun readSeasoningOption(item: JsonObject): AiSeasoningOption? {
        val reason = item.string("reason") ?: item.string("why")
        val ref = item.string("library") ?: item.string("ref")
        val recipe = item["recipe"] as? JsonObject
        return when {
            ref != null -> AiSeasoningOption.Library(ref, reason)
            recipe != null -> readRecipe(recipe)?.let { draft ->
                val hours = (item["marinate_hours"] ?: recipe["marinate_hours"])?.number()?.takeIf { it > 0 && it.isFinite() }
                AiSeasoningOption.New(draft, reason, hours)
            }
            else -> null
        }
    }

    /**
     * Meal ideas (#398): each a `main` recipe with an optional `seasoning` and `marinate_hours` (on
     * the main or its seasoning, dropped unless above zero), `sides` and a `why`. A meal without a
     * readable main is dropped; so is a side with neither `existing` nor a readable `recipe`, and a
     * seasoning with no known kind or with neither `library` nor a readable `recipe` (the dish is
     * kept). References are kept as written, for the caller to check against what it sent.
     */
    fun parseMealIdeas(text: String): AiResult<List<AiMealDraft>> =
        parseList(text, listKey = "meals", itemKey = "main", ::readMeal)

    private fun readMeal(item: JsonObject): AiMealDraft? {
        val main = item["main"] as? JsonObject ?: return null
        val draft = readRecipe(main) ?: return null
        val seasoning = (main["seasoning"] ?: item["seasoning"]) as? JsonObject
        val hours = (main["marinate_hours"] ?: item["marinate_hours"] ?: seasoning?.get("marinate_hours"))
            ?.number()?.takeIf { it > 0 && it.isFinite() }
        return AiMealDraft(
            main = draft,
            mainSeasoning = seasoning?.let(::readDishSeasoning),
            marinateHours = hours,
            sides = item["sides"].list().mapNotNull { (it as? JsonObject)?.let(::readSide) },
            why = item.string("why") ?: item.string("reason") ?: draft.why,
        )
    }

    private fun readSide(item: JsonObject): AiSideDraft? {
        val reason = item.string("reason") ?: item.string("why")
        val ref = item.string("existing") ?: item.string("library") ?: item.string("ref")
        if (ref != null) return AiSideDraft.Existing(ref, reason)
        // A new side comes as {"recipe": {…}}, or as the recipe itself.
        val recipe = item["recipe"] as? JsonObject ?: item.takeIf { "name" in it }
        return recipe?.let { r ->
            readRecipe(r)?.let { draft ->
                val seasoning = (r["seasoning"] ?: item["seasoning"]) as? JsonObject
                AiSideDraft.New(draft, seasoning?.let(::readDishSeasoning), reason ?: draft.why)
            }
        }
    }

    private fun readDishSeasoning(item: JsonObject): AiDishSeasoningDraft? {
        val recipe = item["recipe"] as? JsonObject
        val word = item.string("kind") ?: item.string("type") ?: recipe?.string("type") ?: return null
        val kind = SeasoningKind.fromWord(word) ?: return null
        val ref = item.string("library") ?: item.string("ref")
        return when {
            ref != null -> AiDishSeasoningDraft.Library(kind, ref)
            recipe != null -> readRecipe(recipe)?.let { AiDishSeasoningDraft.New(kind, it.copy(type = kind.type)) }
            else -> null
        }
    }

    /**
     * A cooking plan (#396): lines of `minutes_before` (or `minutes`), `text` and an optional `dish`
     * reference, kept as written for the caller to check. A line without text or a time is dropped;
     * times are rounded to the minute.
     */
    fun parseCookPlan(text: String): AiResult<List<AiCookPlanLine>> =
        parseList(text, listKey = "lines", itemKey = "text", ::readCookPlanLine)

    private fun readCookPlanLine(item: JsonObject): AiCookPlanLine? {
        val line = item.string("text") ?: item.string("instruction") ?: return null
        val minutes = (item["minutes_before"] ?: item["minutes"])?.number()?.takeIf { it in -MAX_PLAN_MINUTES..MAX_PLAN_MINUTES } ?: return null
        return AiCookPlanLine(Math.round(minutes).toInt(), item.string("dish"), line)
    }

    /**
     * A chat reply (#354): `text` and up to [ChatReply.MAX_CARDS] cards. A card of an unknown kind or
     * without its essentials is dropped (a seasoning that isn't a rub, marinade, seasoning, glaze,
     * dressing or sauce too; an untyped one is a rub). A seasoning card keeps the kind AI wrote (#367). Prose with no JSON at all is the text with no cards. Blank output, or JSON with
     * no readable `text` and no cards, is [AiFailure.BadOutput].
     */
    fun parseChatReply(text: String): AiResult<ChatReply> = try {
        val trimmed = text.trim()
        val hasJson = trimmed.any { it == '{' }
        val root = parse(trimmed) as? JsonObject
        when {
            trimmed.isEmpty() -> BAD_OUTPUT
            root == null && !hasJson -> AiResult.Success(ChatReply(trimmed))
            root == null -> BAD_OUTPUT
            else -> {
                val cards = root["cards"].list().mapNotNull { (it as? JsonObject)?.let(::readCard) }.take(ChatReply.MAX_CARDS)
                val reply = root.string("text") ?: root.string("message") ?: root.string("answer")
                if (reply == null && cards.isEmpty()) BAD_OUTPUT else AiResult.Success(ChatReply(reply.orEmpty(), cards))
            }
        }
    } catch (e: Exception) {
        // Parsing must never throw: whatever went wrong, the output wasn't usable.
        BAD_OUTPUT
    }

    private fun readCard(card: JsonObject): ChatCard? {
        val kind = card.string("kind") ?: card.string("type") ?: return null
        val recipe = { (card["recipe"] as? JsonObject)?.let(::readRecipe) }
        return when (kind.lowercase().replace('-', '_').replace(' ', '_')) {
            "my_recipe" -> card.string("name")?.let { ChatCard.MyRecipe(it) }
            "new_recipe" -> recipe()?.let { ChatCard.NewRecipe(it) }
            "seasoning" -> recipe()?.let { draft ->
                val word = ((card["recipe"] as? JsonObject)?.string("type"))
                val kind = if (word == null) SeasoningKind.RUB else SeasoningKind.fromWord(word)
                kind?.let { ChatCard.Seasoning(draft.copy(type = it.type), it) }
            }
            "compose" -> card.string("cuisine")?.let { ChatCard.Compose(it) }
            else -> null
        }
    }

    private fun <T> parseList(
        text: String,
        listKey: String,
        itemKey: String,
        read: (JsonObject) -> T?,
    ): AiResult<List<T>> = try {
        val items = items(parse(text) ?: return BAD_OUTPUT, listKey, itemKey) ?: return BAD_OUTPUT
        val drafts = items.mapNotNull { (it as? JsonObject)?.let(read) }
        if (items.isNotEmpty() && drafts.isEmpty()) BAD_OUTPUT else AiResult.Success(drafts)
    } catch (e: Exception) {
        // Parsing must never throw: whatever went wrong, the output wasn't usable.
        BAD_OUTPUT
    }

    private fun parse(text: String): JsonElement? {
        val start = text.indexOfFirst { it == '{' || it == '[' }
        val end = text.indexOfLast { it == '}' || it == ']' }
        if (start < 0 || end <= start) return null
        return try {
            json.parseToJsonElement(text.substring(start, end + 1))
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /** The items: the wrapper's list, a bare list, or a single item; null when none of these. */
    private fun items(element: JsonElement, listKey: String, itemKey: String): List<JsonElement>? = when (element) {
        is JsonArray -> element
        is JsonObject -> when (val list = element[listKey]) {
            is JsonArray -> list
            is JsonObject -> listOf(list)
            else -> if (itemKey in element) listOf(element) else null
        }
        else -> null
    }

    private fun readSubstitute(item: JsonObject): AiSubstituteDraft? {
        val note = item.string("note")
        val rawParts = item["parts"]
        if (rawParts == null || rawParts == JsonNull) {
            val name = item.string("ingredient") ?: item.string("name") ?: return null
            val ratio = when (val raw = item["ratio"]) {
                null, JsonNull -> 1.0
                else -> raw.number()?.takeIf { it > 0 } ?: return null
            }
            return AiSubstituteDraft(ingredientName = name, ratio = ratio, note = note)
        }
        val parts = rawParts.list().map { (it as? JsonObject)?.let(::readPart) ?: return null }
        if (parts.isEmpty()) return null
        val forAmount = item["for"]?.takeUnless { it == JsonNull }?.let { amount(it, item.string("for_unit")) ?: return null }
        return AiSubstituteDraft(parts, forAmount?.first, forAmount?.second, note)
    }

    private fun readPart(part: JsonObject): AiSubstitutePart? {
        val name = part.string("ingredient") ?: part.string("name") ?: return null
        val (amount, unit) = when (val raw = part["amount"]) {
            null, JsonNull -> 1.0 to part.string("unit")
            else -> amount(raw, part.string("unit")) ?: return null
        }
        return AiSubstitutePart(name, amount, unit)
    }

    /** "1 cup", "1 1/2 tbsp", "0.5" or 2, with [unit] when the text has none; null without a positive number. */
    private fun amount(element: JsonElement, unit: String?): Pair<Double, String?>? {
        val text = element.text() ?: return null
        val match = AMOUNT.find(text) ?: return null
        val (whole, top, bottom, decimal) = match.destructured
        val value = when {
            top.isNotEmpty() -> {
                val denominator = bottom.toDouble()
                if (denominator == 0.0) return null
                (whole.toDoubleOrNull() ?: 0.0) + top.toDouble() / denominator
            }
            else -> decimal.toDoubleOrNull() ?: return null
        }
        if (!value.isFinite() || value <= 0) return null
        val written = text.substring(match.range.last + 1).trim().trimEnd('.').takeIf { it.isNotEmpty() }
        return value to (written ?: unit?.takeIf { it.isNotBlank() })
    }

    private fun readRecipe(item: JsonObject): AiRecipeDraft? {
        val name = item.string("name") ?: return null
        val rawLines = item["ingredients"].list()
        val kept = rawLines.indices.filter { rawLines[it].text() != null }
        if (kept.isEmpty()) return null
        val confidence = item["confidence"] as? JsonObject
        val lineConfidence = confidence?.get(DraftField.INGREDIENTS.key) as? JsonArray
        return AiRecipeDraft(
            name = name,
            description = item.string("description"),
            type = item.string("type")?.let(::recipeType),
            minutes = (item["minutes"] ?: item["total_minutes"]).positiveInt(),
            prepMinutes = (item["prep_minutes"] ?: item["prepMinutes"]).positiveInt(),
            cookMinutes = (item["cook_minutes"] ?: item["cookMinutes"]).positiveInt(),
            portions = item["portions"].positiveInt(),
            ingredientLines = kept.map { rawLines[it].text()!! },
            steps = item["steps"].list().mapNotNull { it.text() },
            suits = item["suits"].list().mapNotNullTo(mutableSetOf()) { it.text()?.let(::protein) },
            cuisine = item.string("cuisine"),
            confidence = confidence?.let { fieldConfidence(it) }.orEmpty(),
            lineConfidence = kept.map { lineConfidence?.getOrNull(it)?.number()?.let(::unitInterval) },
            component = (item["component"] as? JsonObject)?.let { readComponent(it, name) },
            why = item.string("why"),
        )
    }

    /**
     * A recipe's own seasoning (#391): its kind a seasoning word, its ingredients not empty, else
     * dropped (the recipe is kept). Unnamed, it's named after the dish ("Wings sauce").
     */
    private fun readComponent(item: JsonObject, dishName: String): ImportedComponent? {
        val kind = item.string("kind") ?: item.string("type") ?: return null
        val type = SeasoningKind.fromWord(kind)?.type ?: return null
        val lines = item["ingredients"].list().mapNotNull { it.text() }
        if (lines.isEmpty()) return null
        return ImportedComponent(
            type = type,
            name = item.string("name") ?: SeasoningComponents.nameFor(dishName, kind),
            ingredientLines = lines,
            steps = item["steps"].list().mapNotNull { it.text() },
            marinateHours = item["marinate_hours"]?.number()?.takeIf { it > 0 && it.isFinite() },
        )
    }

    /**
     * Each rated field's confidence; `ingredients` given as one number counts for the field. The
     * times are the lowest of whichever time keys were rated (`times`, `minutes`, `prep_minutes`,
     * `cook_minutes`), so a low one is never hidden behind a sure one.
     */
    private fun fieldConfidence(confidence: JsonObject): Map<DraftField, Double> =
        DraftField.entries.mapNotNull { field ->
            val keys = if (field == DraftField.MINUTES) TIME_KEYS else listOf(field.key)
            val rated = keys.mapNotNull { (confidence[it] as? JsonPrimitive)?.number() }
            rated.minOrNull()?.let { field to unitInterval(it) }
        }.toMap()

    private val TIME_KEYS = listOf("times", "minutes", "prep_minutes", "cook_minutes")

    private fun unitInterval(value: Double): Double = value.coerceIn(0.0, 1.0)

    private fun recipeType(name: String): RecipeType? = when (name.lowercase().replace('_', ' ').trim()) {
        "main", "main dish" -> RecipeType.MAIN
        "side", "side dish" -> RecipeType.SIDE
        "snack", "smoothie", "shake" -> RecipeType.SNACK
        "dessert", "sweet", "treat" -> RecipeType.DESSERT
        else -> SeasoningKind.fromWord(name)?.type
    }

    private fun protein(name: String): Protein? =
        Protein.entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    private fun JsonObject.string(key: String): String? = get(key)?.text()

    /** A primitive's content, trimmed; null for null, blank, or not a primitive. */
    private fun JsonElement.text(): String? =
        (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content?.trim()?.takeIf { it.isNotEmpty() }

    /** A list, or a single value as a list of one. */
    private fun JsonElement?.list(): List<JsonElement> = when (this) {
        null, JsonNull -> emptyList()
        is JsonArray -> this
        else -> listOf(this)
    }

    private fun JsonElement?.positiveInt(): Int? =
        this?.number()?.takeIf { it >= 1 && it <= Int.MAX_VALUE }?.let { Math.round(it).toInt() }

    /** A number, or the first number in a string ("30 min", "1/2"); null if there is none. */
    private fun JsonElement.number(): Double? {
        val text = text() ?: return null
        FRACTION.find(text)?.let { match ->
            val (top, bottom) = match.destructured
            val denominator = bottom.toDouble()
            return if (denominator == 0.0) null else top.toDouble() / denominator
        }
        return NUMBER.find(text)?.value?.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    private val FRACTION = Regex("""^\s*(\d+)\s*/\s*(\d+)""")
    private val NUMBER = Regex("""-?\d+(?:\.\d+)?""")

    /** A leading amount: "1 1/2", "1/2", "0.5" or "2". */
    private val AMOUNT = Regex("""^\s*(?:(?:(\d+)\s+)?(\d+)\s*/\s*(\d+)|(\d+(?:\.\d+)?))""")

    /** Beyond this many minutes either way a cooking plan's time is nonsense (a week). */
    private const val MAX_PLAN_MINUTES = 7.0 * 24 * 60

    private val BAD_OUTPUT = AiResult.Failed(AiFailure.BadOutput)
}
