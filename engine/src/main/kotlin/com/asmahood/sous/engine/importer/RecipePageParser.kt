package com.asmahood.sous.engine.importer

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URISyntaxException
import java.time.Duration
import java.time.format.DateTimeParseException
import kotlin.math.roundToLong

/**
 * A recipe read from a web page's structured data, ready to pre-fill the recipe form.
 * Every text is plain: HTML tags stripped and entities decoded.
 */
data class ImportedRecipe(
    /**
     * The recipe's name; the page title when the data has none, or "" when neither exists.
     * A trailing site name and word "recipe" are trimmed (see [RecipePageParser.recipeName]).
     */
    val name: String,
    /** First positive whole number in `recipeYield` ("4 servings" → 4); null when there's none. */
    val servings: Int?,
    val prepMinutes: Int?,
    val cookMinutes: Int?,
    /** `totalTime`, or prep + cook when it's missing and both are known; otherwise null. */
    val totalMinutes: Int?,
    /** Ingredient lines as the page writes them ("2 cloves garlic, minced"), not yet linked. */
    val ingredientLines: List<String>,
    /** Instruction steps in order; section headings are not steps. */
    val steps: List<String>,
    /** Absolute http(s) URL of the recipe's photo; null when there's no usable one. */
    val imageUrl: String?,
    /** The page the recipe came from, as given to [RecipePageParser.parse]. */
    val sourceUrl: String,
    /**
     * The recipe's own rub, marinade, sauce, glaze or dressing (#391), taken out of
     * [ingredientLines] (and its steps out of [steps]); null when the source has none apart.
     */
    val component: ImportedComponent? = null,
)

/** What [RecipePageParser] found on a page. */
sealed interface ParsedPage {
    /** The page has a schema.org Recipe. */
    data class Found(val recipe: ImportedRecipe) : ParsedPage

    /** No readable schema.org Recipe in the page's JSON-LD or microdata. */
    data object NoRecipe : ParsedPage
}

/**
 * Reads a schema.org `Recipe` from a page's JSON-LD (`<script type="application/ld+json">`),
 * or from its microdata (`itemscope itemtype="https://schema.org/Recipe"`) when the JSON-LD has
 * no Recipe. JSON-LD wins when a page has both.
 *
 * Handles the shapes recipe sites publish: a Recipe at the top level, in an array or in a
 * `@graph`; `@type` as a string or an array; instructions as a string, a list of strings,
 * `HowToStep`s or `HowToSection`s; `recipeYield` as a number, a string or an array; ISO-8601
 * durations with a lenient fallback; and `image` as a string, an array or an `ImageObject`.
 * Microdata is read the same way from `itemprop`s: times and other values from a `content`
 * attribute (or a `<time>`'s `datetime`), images from `src` or `content`, and instructions as
 * nested `HowToStep`/`HowToSection` items or as plain HTML. `itemref` isn't followed.
 *
 * Pure and offline: works only on the HTML it's given, with no network or file access. Never
 * throws: a malformed or oversized JSON-LD block is skipped, the microdata walk is iterative
 * and capped, and a page without a readable Recipe is [ParsedPage.NoRecipe].
 */
object RecipePageParser {

    /** JSON-LD blocks longer than this (in chars, about 1 MB) are skipped unread. */
    const val MAX_BLOCK_CHARS = 1_000_000

    /** Most JSON-LD blocks read from one page; real pages have a handful. */
    private const val MAX_BLOCKS = 50

    /** How deep the walk goes into nested JSON; real Recipe data sits a few levels down. */
    private const val MAX_DEPTH = 12

    /** Most microdata Recipe items read from one page. */
    private const val MAX_SCOPES = 50

    /** Most elements walked inside one microdata item, so a huge page stays cheap. */
    private const val MAX_SCOPE_ELEMENTS = 20_000

    /** Times above 30 days are treated as unreadable. */
    private const val MAX_MINUTES = 30L * 24 * 60

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        isLenient = true
        allowTrailingComma = true
        allowComments = true
    }

    /**
     * Parses [html] and returns the first schema.org Recipe in its JSON-LD, else in its
     * microdata (preferring, in each, one with ingredients or steps). Relative image URLs
     * resolve against [pageUrl], which also becomes [ImportedRecipe.sourceUrl].
     */
    fun parse(html: String, pageUrl: String): ParsedPage {
        val doc = Jsoup.parse(html, pageUrl)
        val recipes = mutableListOf<Pair<JsonObject, Map<String, JsonObject>>>()
        doc.select("script")
            .asSequence()
            .filter { it.attr("type").trim().lowercase().startsWith("application/ld+json") }
            .take(MAX_BLOCKS)
            .mapNotNull { readBlock(it.data()) }
            .forEach { root ->
                val ids = mutableMapOf<String, JsonObject>()
                val found = mutableListOf<JsonObject>()
                walk(root, found, ids, 0)
                found.forEach { recipes += it to ids }
            }
        val jsonLd = recipes.firstOrNull { (r, _) -> r.hasContent() } ?: recipes.firstOrNull()
        val recipe = if (jsonLd != null) {
            toImported(jsonLd.first, jsonLd.second, doc.title(), pageUrl)
        } else {
            fromMicrodata(doc, pageUrl) ?: return ParsedPage.NoRecipe
        }
        val sections = jsonLd?.first?.get("recipeInstructions")?.let { mutableListOf<Pair<String, List<String>>>().also { out -> sections(it, out, 0) } }
        return ParsedPage.Found(withComponent(recipe, doc, sections.orEmpty()))
    }

    // --- The recipe's own seasoning (#391) ---

    /** Most lists looked at for an ingredient group. */
    private const val MAX_LISTS = 200

    /** Share of a list's items that must be ingredient lines for it to be an ingredient group. */
    private const val GROUP_MATCH_SHARE = 0.6

    /** How far up from a list its group heading is looked for. */
    private const val MAX_HEADING_LEVELS = 3

    private val nonLetter = Regex("[^\\p{L}]")

    /**
     * [recipe] with its own seasoning taken out ([SeasoningComponents]): from a heading line among
     * its ingredients ("For the marinade:"), else from the page's HTML ingredient groups (JSON-LD
     * flattens them), its steps from a matching instruction section of [sections].
     */
    private fun withComponent(recipe: ImportedRecipe, doc: Document, sections: List<Pair<String, List<String>>>): ImportedRecipe {
        val inline = SeasoningComponents.fromLines(recipe.name, recipe.ingredientLines)
        val split = if (inline.component != null) inline else htmlGroup(recipe, doc) ?: return recipe
        val component = split.component ?: return recipe
        val (withSteps, steps) = SeasoningComponents.withSteps(component, recipe.steps, sections)
        return recipe.copy(ingredientLines = split.dishLines, steps = steps, component = withSteps)
    }

    /**
     * The first HTML list of the recipe's ingredient lines (by letters, so amounts written as
     * "½" or "1/2" and checkbox marks don't matter) whose group heading names a kind.
     */
    private fun htmlGroup(recipe: ImportedRecipe, doc: Document): ComponentSplit? {
        val keys = recipe.ingredientLines.map(::letters)
        if (keys.size < 2) return null
        for (list in doc.select("ul, ol").take(MAX_LISTS)) {
            val items = list.children().filter { it.tagName() == "li" }.map { letters(it.text()) }.filter { it.isNotEmpty() }
            if (items.isEmpty()) continue
            val matched = bestRun(items, keys)
            if (matched.isEmpty() || matched.size < items.size * GROUP_MATCH_SHARE) continue
            val heading = groupHeading(list) ?: continue
            val type = SeasoningComponents.typeOf(heading, trusted = true) ?: continue
            val split = SeasoningComponents.fromIndexes(recipe.name, recipe.ingredientLines, matched, heading, type)
            if (split.component != null) return split
        }
        return null
    }

    /** The indexes of [keys] that [items] match in order, from the start that matches most. */
    private fun bestRun(items: List<String>, keys: List<String>): Set<Int> {
        var best = emptySet<Int>()
        keys.indices.filter { keys[it] == items[0] }.forEach { start ->
            val run = mutableSetOf(start)
            var next = start + 1
            items.drop(1).forEach { item ->
                val at = (next until keys.size).firstOrNull { keys[it] == item }
                if (at != null) {
                    run += at
                    next = at + 1
                }
            }
            if (run.size > best.size) best = run
        }
        return best
    }

    /**
     * The short text heading [list]'s group: its nearest earlier sibling with text (WP Recipe
     * Maker's group name, a Tasty Recipes `h4`), looked for up to [MAX_HEADING_LEVELS] parents
     * up while the list is its parent's first child. Null when another list comes first.
     */
    private fun groupHeading(list: Element): String? {
        var e: Element = list
        repeat(MAX_HEADING_LEVELS) {
            var sibling = e.previousElementSibling()
            while (sibling != null) {
                if (sibling.tagName() in setOf("ul", "ol") || sibling.select("li").isNotEmpty()) return null
                val text = clean(sibling.text())
                if (text.isNotEmpty()) return text
                sibling = sibling.previousElementSibling()
            }
            e = e.parent() ?: return null
        }
        return null
    }

    private fun letters(text: String): String = clean(text).lowercase().replace(nonLetter, "")

    /** The named `HowToSection`s in instructions, with their steps. */
    private fun sections(e: JsonElement, out: MutableList<Pair<String, List<String>>>, depth: Int) {
        if (depth > MAX_DEPTH) return
        when (e) {
            is JsonArray -> e.forEach { sections(it, out, depth + 1) }
            is JsonObject -> {
                val items = e["itemListElement"] ?: return
                val name = e["name"]?.texts()?.map(::clean)?.firstOrNull { it.isNotEmpty() }
                if (name != null) out += name to mutableListOf<String>().also { steps(items, it, depth + 1) }
            }
            else -> Unit
        }
    }

    private fun readBlock(raw: String): JsonElement? {
        if (raw.length > MAX_BLOCK_CHARS) return null
        val body = raw.trim()
            .removePrefix("<!--").removeSuffix("-->").trim()
            .replace(cdataStart, "").replace(cdataEnd, "").trim()
        if (body.isEmpty()) return null
        return try {
            json.parseToJsonElement(body)
        } catch (e: IllegalArgumentException) {
            // SerializationException is an IllegalArgumentException: broken JSON is skipped.
            null
        }
    }

    private val cdataStart = Regex("""^(//)?\s*<!\[CDATA\[""")
    private val cdataEnd = Regex("""(//)?\s*]]>$""")

    /** Collects Recipe objects (in document order) and every object with an `@id`. */
    private fun walk(
        e: JsonElement,
        recipes: MutableList<JsonObject>,
        ids: MutableMap<String, JsonObject>,
        depth: Int,
    ) {
        if (depth > MAX_DEPTH) return
        when (e) {
            is JsonArray -> e.forEach { walk(it, recipes, ids, depth + 1) }
            is JsonObject -> {
                e["@id"]?.text()?.let { id -> ids.putIfAbsent(id, e) }
                if (e.isRecipe()) recipes += e
                e.values.forEach { walk(it, recipes, ids, depth + 1) }
            }
            else -> Unit
        }
    }

    private fun JsonObject.isRecipe(): Boolean = this["@type"]?.texts()?.any { type ->
        type.substringAfterLast('/').substringAfterLast(':').trim().equals("Recipe", ignoreCase = true)
    } == true

    private fun JsonObject.hasContent(): Boolean =
        (this["recipeIngredient"] ?: this["ingredients"]) != null || this["recipeInstructions"] != null

    private fun toImported(
        r: JsonObject,
        ids: Map<String, JsonObject>,
        pageTitle: String,
        pageUrl: String,
    ): ImportedRecipe = build(
        names = r["name"]?.texts().orEmpty(),
        yields = r["recipeYield"]?.texts().orEmpty(),
        prepTime = r["prepTime"]?.texts()?.firstOrNull(),
        cookTime = r["cookTime"]?.texts()?.firstOrNull(),
        totalTime = r["totalTime"]?.texts()?.firstOrNull(),
        ingredients = (r["recipeIngredient"] ?: r["ingredients"])?.texts().orEmpty(),
        steps = mutableListOf<String>().also { steps(r["recipeInstructions"], it, 0) },
        imageUrl = image(r["image"], ids, pageUrl, 0),
        pageTitle = pageTitle,
        pageUrl = pageUrl,
    )

    /** The recipe from raw values, read the same way whichever format they came from. */
    private fun build(
        names: List<String>,
        yields: List<String>,
        prepTime: String?,
        cookTime: String?,
        totalTime: String?,
        ingredients: List<String>,
        steps: List<String>,
        imageUrl: String?,
        pageTitle: String,
        pageUrl: String,
    ): ImportedRecipe {
        val prep = minutes(prepTime)
        val cook = minutes(cookTime)
        val total = minutes(totalTime) ?: if (prep != null && cook != null) prep + cook else null
        return ImportedRecipe(
            name = recipeName(names.map(::clean).firstOrNull { it.isNotEmpty() } ?: clean(pageTitle), pageUrl),
            servings = servingsIn(yields),
            prepMinutes = prep,
            cookMinutes = cook,
            totalMinutes = total,
            ingredientLines = ingredients.map(::clean).filter { it.isNotEmpty() },
            steps = steps,
            imageUrl = imageUrl,
            sourceUrl = pageUrl,
        )
    }

    // --- Microdata ---

    private val ingredientProps = listOf("recipeIngredient", "ingredients")

    private fun fromMicrodata(doc: Document, pageUrl: String): ImportedRecipe? {
        val items = doc.select("[itemscope][itemtype]")
            .asSequence()
            .filter { it.isRecipeItem() }
            .take(MAX_SCOPES)
            .map { it.properties() }
            .toList()
        val props = items.firstOrNull { p -> (ingredientProps + "recipeInstructions").any(p::containsKey) }
            ?: items.firstOrNull()
            ?: return null
        fun values(name: String) = props[name].orEmpty().map { it.value() }
        fun time(name: String) = props[name]?.firstOrNull()?.let { e ->
            listOf("content", "datetime").map(e::attr).firstOrNull { it.isNotBlank() } ?: e.text()
        }
        return build(
            names = values("name"),
            yields = values("recipeYield"),
            prepTime = time("prepTime"),
            cookTime = time("cookTime"),
            totalTime = time("totalTime"),
            ingredients = ingredientProps.firstNotNullOfOrNull { props[it] }.orEmpty().map { it.value() },
            steps = mutableListOf<String>().also { out ->
                props["recipeInstructions"].orEmpty().forEach { microSteps(it, out, 0) }
            },
            imageUrl = props["image"].orEmpty().firstNotNullOfOrNull { microImage(it, pageUrl, 0) },
            pageTitle = doc.title(),
            pageUrl = pageUrl,
        )
    }

    private fun Element.isRecipeItem(): Boolean = attr("itemtype").split(whitespace).any { type ->
        type.trimEnd('/').lowercase().let { it == "schema.org/recipe" || it.endsWith("//schema.org/recipe") }
    }

    /**
     * This item's properties by `itemprop` name, in document order. A nested item's own
     * properties belong to it, so the walk doesn't go into a nested `itemscope`; a property
     * inside another property of the same name (a `<li>` inside an `<ol>`, both
     * `recipeInstructions`) is left out so it isn't read twice. Iterative and capped.
     */
    private fun Element.properties(): Map<String, List<Element>> {
        val props = LinkedHashMap<String, MutableList<Element>>()
        val stack = ArrayDeque<Pair<Element, Set<String>>>()
        fun pushChildren(e: Element, outer: Set<String>) {
            for (i in e.childrenSize() - 1 downTo 0) stack.addLast(e.child(i) to outer)
        }
        pushChildren(this, emptySet())
        var visited = 0
        while (visited < MAX_SCOPE_ELEMENTS) {
            val (e, outer) = stack.removeLastOrNull() ?: break
            visited++
            val names = e.attr("itemprop").split(whitespace).filter { it.isNotEmpty() && it !in outer }
            names.forEach { props.getOrPut(it) { mutableListOf() }.add(e) }
            if (!e.hasAttr("itemscope")) pushChildren(e, if (names.isEmpty()) outer else outer + names)
        }
        return props
    }

    /** A text property's raw value: its `content` attribute, else its text. */
    private fun Element.value(): String = if (hasAttr("content")) attr("content") else text()

    private fun microSteps(e: Element, out: MutableList<String>, depth: Int) {
        if (depth > MAX_DEPTH) return
        if (e.hasAttr("itemscope")) {
            val props = e.properties()
            val items = props["itemListElement"] ?: props["step"]
            if (items != null) {
                // HowToSection: its steps, in order; the heading isn't a step.
                items.forEach { microSteps(it, out, depth + 1) }
            } else {
                val text = listOf("text", "name", "description")
                    .firstNotNullOfOrNull { key -> props[key]?.map { clean(it.value()) }?.firstOrNull { it.isNotEmpty() } }
                    ?: clean(e.text()).takeIf { it.isNotEmpty() }
                if (text != null) out += text
            }
        } else if (e.hasAttr("content")) {
            out += splitSteps(e.attr("content"))
        } else {
            out += htmlSteps(e)
        }
    }

    /**
     * Steps in an HTML block: one per `<li>` (else `<p>`), else one per `<br>`-separated line.
     * Source line breaks are only whitespace in HTML, so they don't split steps.
     */
    private fun htmlSteps(e: Element): List<String> {
        val items = e.select("li").ifEmpty { e.select("p") }
        val lines = if (items.isNotEmpty()) {
            items.map { it.text() }
        } else {
            e.html().split(lineBreak).map { Jsoup.parseBodyFragment(it).text() }
        }
        return lines.map(::clean).filter { it.isNotEmpty() }
    }

    private fun microImage(e: Element, base: String, depth: Int): String? {
        if (depth > MAX_DEPTH) return null
        if (e.hasAttr("itemscope")) {
            // An ImageObject item: its url (or contentUrl) property.
            val props = e.properties()
            return listOf("url", "contentUrl").flatMap { props[it].orEmpty() }
                .firstNotNullOfOrNull { microImage(it, base, depth + 1) }
        }
        return listOf("src", "content", "href").map(e::attr).firstNotNullOfOrNull { resolve(base, it) }
    }

    // --- Name ---

    private val siteSuffix = Regex("""^(.*\S)\s+[|\-–—]\s+(.+)$""")
    private val trailingRecipe = Regex("""\s+recipe$""", RegexOption.IGNORE_CASE)
    private val nonAlphanumeric = Regex("[^a-z0-9]")

    /**
     * [name] without the SEO suffixes sites add: first a trailing ` | Site`, ` - Site`,
     * ` – Site` or ` — Site` whose letters and digits match a label of [pageUrl]'s host (or
     * the whole host), then a trailing word "recipe" in any case. "Recipe" mid-name, "Recipes"
     * and a suffix naming another site are kept, and a name that would end up empty is
     * returned unchanged.
     */
    internal fun recipeName(name: String, pageUrl: String): String {
        val host = hostOf(pageUrl)
        val withoutSite = siteSuffix.find(name)
            ?.takeIf { host != null && matchesHost(it.groupValues[2], host) }
            ?.groupValues?.get(1)
            ?: name
        return withoutSite.replace(trailingRecipe, "").trim().ifEmpty { name }
    }

    private fun hostOf(url: String): String? = try {
        URI(url.trim()).host?.lowercase()?.takeIf { it.isNotEmpty() }
    } catch (e: URISyntaxException) {
        null
    }

    private fun matchesHost(site: String, host: String): Boolean {
        val key = site.lowercase().replace(nonAlphanumeric, "")
        if (key.isEmpty()) return false
        val labels = host.split('.').dropLast(1).filter { it != "www" } + host
        return labels.any { it.replace(nonAlphanumeric, "") == key }
    }

    // --- Text ---

    private val entity = Regex("&(#\\d+|#x[0-9a-f]+|[a-z][a-z0-9]*);", RegexOption.IGNORE_CASE)
    private val whitespace = Regex("\\s+")

    /** Strips tags and decodes entities (twice, for double-encoded text); collapses whitespace. */
    internal fun clean(raw: String): String {
        var text = raw
        repeat(2) {
            if ('<' in text || entity.containsMatchIn(text)) text = Jsoup.parseBodyFragment(text).text()
        }
        return text.replace(' ', ' ').replace(whitespace, " ").trim()
    }

    private fun JsonElement.text(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

    /** The strings in a value: itself, or the strings of an array (nested arrays flattened). */
    private fun JsonElement.texts(depth: Int = 0): List<String> = when {
        depth > MAX_DEPTH -> emptyList()
        this is JsonArray -> flatMap { it.texts(depth + 1) }
        else -> listOfNotNull(text())
    }

    // --- Yield ---

    private val wholeNumber = Regex("\\d+")

    internal fun servings(e: JsonElement?): Int? = servingsIn(e?.texts().orEmpty())

    /** First positive whole number in [values] ("4 servings" → 4); null when there's none. */
    internal fun servingsIn(values: List<String>): Int? = values.firstNotNullOfOrNull { s ->
        wholeNumber.find(s)?.value?.toIntOrNull()?.takeIf { it > 0 }
    }

    // --- Durations ---

    /** Minutes in an ISO-8601 duration ("PT1H30M"), read leniently when it isn't strict ISO. */
    internal fun minutes(raw: String?): Int? {
        val s = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val strict = try {
            val d = Duration.parse(s)
            (d.seconds + 30) / 60
        } catch (e: DateTimeParseException) {
            null
        } catch (e: ArithmeticException) {
            null
        }
        val m = strict ?: lenientMinutes(s) ?: return null
        return m.takeIf { it in 1..MAX_MINUTES }?.toInt()
    }

    private val isoDatePart = Regex("""(\d+(?:[.,]\d+)?)([YMWD])""")
    private val isoTimePart = Regex("""(\d+(?:[.,]\d+)?)([HMS]?)""")
    private val textPart = Regex(
        """(\d+(?:[.,]\d+)?)\s*(days?|d|hours?|hrs?|h|minutes?|mins?|m|seconds?|secs?|s)\b""",
        RegexOption.IGNORE_CASE,
    )

    private fun number(s: String): Double = s.replace(',', '.').toDouble()

    /**
     * "P0Y0M0DT0H35M" (years and months, which [Duration] rejects), "PT1H30" (bare trailing
     * minutes), "PT20.5M", or text such as "1 hr 15 mins". Null when nothing is readable.
     */
    private fun lenientMinutes(s: String): Long? {
        val upper = s.uppercase().replace(" ", "")
        var minutes = 0.0
        var read = false
        if (upper.startsWith("P")) {
            val t = upper.indexOf('T')
            val datePart = if (t >= 0) upper.substring(1, t) else upper.substring(1)
            val timePart = if (t >= 0) upper.substring(t + 1) else ""
            isoDatePart.findAll(datePart).forEach { m ->
                val n = number(m.groupValues[1])
                when (m.groupValues[2]) {
                    "W" -> minutes += n * 7 * 24 * 60
                    "D" -> minutes += n * 24 * 60
                    // Years and months have no fixed length; recipes only ever write them as 0.
                    else -> if (n != 0.0) return null
                }
                read = true
            }
            isoTimePart.findAll(timePart).forEach { m ->
                val n = number(m.groupValues[1])
                minutes += when (m.groupValues[2]) {
                    "H" -> n * 60
                    "S" -> n / 60
                    else -> n // "M", or a bare trailing number
                }
                read = true
            }
        } else {
            textPart.findAll(s).forEach { m ->
                val n = number(m.groupValues[1])
                minutes += when (m.groupValues[2].lowercase().first()) {
                    'd' -> n * 24 * 60
                    'h' -> n * 60
                    's' -> n / 60
                    else -> n
                }
                read = true
            }
        }
        return if (read) minutes.roundToLong() else null
    }

    // --- Instructions ---

    private fun steps(e: JsonElement?, out: MutableList<String>, depth: Int) {
        if (e == null || depth > MAX_DEPTH) return
        when (e) {
            is JsonArray -> e.forEach { steps(it, out, depth + 1) }
            is JsonObject -> {
                val items = e["itemListElement"]
                if (items != null) {
                    // HowToSection or ItemList: its steps, in order; the heading isn't a step.
                    steps(items, out, depth + 1)
                } else {
                    val text = listOf("text", "name", "description")
                        .firstNotNullOfOrNull { key -> e[key]?.texts()?.map(::clean)?.firstOrNull { it.isNotEmpty() } }
                    if (text != null) out += text
                }
            }
            is JsonPrimitive -> e.text()?.let { out += splitSteps(it) }
        }
    }

    private val lineBreak = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)

    /** One instruction string: one step per `<li>` (else `<p>`), else per line. */
    internal fun splitSteps(raw: String): List<String> {
        val lines = if ('<' in raw) {
            val fragment = Jsoup.parseBodyFragment(raw.replace(lineBreak, "\n"))
            val items = fragment.select("li").ifEmpty { fragment.select("p") }
            if (items.isNotEmpty()) items.map { it.text() } else fragment.wholeText().lines()
        } else {
            raw.lines()
        }
        return lines.map(::clean).filter { it.isNotEmpty() }
    }

    // --- Image ---

    private fun image(e: JsonElement?, ids: Map<String, JsonObject>, base: String, depth: Int): String? {
        if (e == null || depth > MAX_DEPTH) return null
        return when (e) {
            is JsonArray -> e.firstNotNullOfOrNull { image(it, ids, base, depth + 1) }
            is JsonObject -> {
                val url = e["url"] ?: e["contentUrl"]
                if (url != null) {
                    image(url, ids, base, depth + 1)
                } else {
                    // A reference ({"@id": …}) to an ImageObject elsewhere in the same block.
                    val target = e["@id"]?.text()?.let(ids::get)?.takeIf { it !== e }
                    image(target, ids, base, depth + 1)
                }
            }
            is JsonPrimitive -> e.text()?.let { resolve(base, it) }
        }
    }

    /** [raw] resolved against [base]; null unless the result is an absolute http(s) URL. */
    internal fun resolve(base: String, raw: String): String? {
        val ref = raw.trim().replace(" ", "%20").ifEmpty { return null }
        return try {
            val refUri = URI(ref)
            val baseUri = try {
                URI(base.trim()).takeIf { it.isAbsolute && !it.isOpaque }
            } catch (e: URISyntaxException) {
                null
            }
            // URI.resolve drops the slash between a path-less base ("https://a.com") and a relative ref.
            val root = baseUri?.let { if (it.rawPath.isNullOrEmpty()) it.resolve("/") else it }
            val uri = if (root != null) root.resolve(refUri) else refUri
            uri.takeIf { it.scheme?.lowercase() in httpSchemes && !it.host.isNullOrEmpty() }?.toString()
        } catch (e: URISyntaxException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private val httpSchemes = setOf("http", "https")
}
