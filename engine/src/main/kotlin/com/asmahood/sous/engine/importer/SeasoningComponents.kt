package com.asmahood.sous.engine.importer

import com.asmahood.sous.engine.model.RecipeType

/**
 * A recipe's own rub, marinade, sauce, glaze or dressing, listed apart from the dish's
 * ingredients in its source (#391): saved as its own seasoning recipe and linked as the dish's
 * Comes with.
 */
data class ImportedComponent(
    /** [RecipeType.SPICE_RUB], [RecipeType.MARINADE], [RecipeType.SAUCE], [RecipeType.GLAZE] or [RecipeType.DRESSING]. */
    val type: RecipeType,
    /** The name to save it under ("Tandoori chicken marinade"). */
    val name: String,
    /** Its ingredient lines as written, not yet linked; never empty. */
    val ingredientLines: List<String>,
    /** Its own steps, when the source had them apart; otherwise empty. */
    val steps: List<String> = emptyList(),
    /** Hours to marinate the dish, when the source says (AI drafts only); null otherwise. */
    val marinateHours: Double? = null,
)

/** A recipe's ingredients and its own seasoning, taken out of them; see [SeasoningComponents]. */
data class ComponentSplit(val dishLines: List<String>, val component: ImportedComponent?)

/**
 * Finds a recipe's own seasoning in its ingredient groups: the first group whose heading names
 * a kind ("For the marinade:", "Honey garlic sauce", "Spice rub"). Only one is taken (a dish has
 * one seasoning slot); a later one stays with the dish. Nothing is taken when it would leave the
 * dish no ingredients: then the recipe is the seasoning itself.
 *
 * Pure and offline; never throws.
 */
object SeasoningComponents {

    /** Most words in a heading. */
    private const val MAX_HEADING_WORDS = 6

    private const val MAX_HEADING_CHARS = 60

    private val prefix = Regex(
        """^(?:#+\s*)?(?:(?:to\s+)?(?:make|prepare)\s+(?:the\s+)?|for\s+(?:the\s+)?)?""",
        RegexOption.IGNORE_CASE,
    )

    /** The kind words a heading ends in, longest first, and the type each names. */
    private val kinds: List<Pair<String, RecipeType>> = listOf(
        "spice rub" to RecipeType.SPICE_RUB,
        "dry rub" to RecipeType.SPICE_RUB,
        "spice mix" to RecipeType.SPICE_RUB,
        "spice blend" to RecipeType.SPICE_RUB,
        "rub" to RecipeType.SPICE_RUB,
        "marinade" to RecipeType.MARINADE,
        "sauce" to RecipeType.SAUCE,
        "glaze" to RecipeType.GLAZE,
        "dressing" to RecipeType.DRESSING,
        "vinaigrette" to RecipeType.DRESSING,
    )

    /** Bottled sauces that are ingredients, not a recipe's own sauce. */
    private val condiments = setOf("soy", "fish", "hot", "oyster", "hoisin", "worcestershire", "sriracha", "chili", "chilli")

    private val whitespace = Regex("\\s+")
    private val digit = Regex("\\d")
    private val forPrefix = Regex("""^(?:#+\s*)?for\b""", RegexOption.IGNORE_CASE)

    /**
     * The kind [heading] names, or null. A [trusted] heading is known to head a list (an HTML
     * heading, a step section's name), so any short text ending in a kind word counts. Otherwise
     * (a line among the ingredients) it must also end in a colon, start with "For", or be only
     * the kind ("Marinade"), so "2 tbsp soy sauce" and "Hot sauce" stay ingredients.
     */
    fun typeOf(heading: String, trusted: Boolean = false): RecipeType? {
        val raw = heading.trim()
        if (raw.isEmpty() || raw.length > MAX_HEADING_CHARS || digit.containsMatchIn(raw)) return null
        val text = core(raw)
        val words = text.split(whitespace).filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > MAX_HEADING_WORDS) return null
        val lower = words.joinToString(" ").lowercase()
        val (word, type) = kinds.firstOrNull { (w, _) -> lower == w || lower.endsWith(" $w") || lower == "${w}s" || lower.endsWith(" ${w}s") }
            ?: return null
        val before = lower.removeSuffix("s").removeSuffix(word).trim().split(' ').lastOrNull().orEmpty()
        if (before in condiments) return null
        if (trusted) return type
        val onlyKind = lower == word || lower == "${word}s"
        return if (raw.endsWith(':') || forPrefix.containsMatchIn(raw) || onlyKind) type else null
    }

    /** [heading] without "For the", "To make the" and the like, a leading `#` and a trailing colon. */
    private fun core(heading: String): String = heading.trim().trimEnd(':').trim().replaceFirst(prefix, "").trim()

    /**
     * The name to save a component headed [heading] under: the heading's own name ("Honey garlic
     * sauce"), or the dish's name and the kind when the heading is just the kind ("Marinade" in
     * "Tandoori chicken" → "Tandoori chicken marinade").
     */
    fun nameFor(dishName: String, heading: String): String {
        val text = core(heading)
        val lower = text.lowercase()
        val bare = kinds.any { (w, _) -> lower == w || lower == "${w}s" }
        val name = if (bare && dishName.isNotBlank()) "${dishName.trim()} $lower" else text
        return name.replaceFirstChar { it.uppercase() }
    }

    /**
     * Splits flat [lines] at their heading lines: a line [typeOf] reads as a kind starts the
     * component, which runs to the next heading-like line (a short line ending in a colon or
     * starting with "For") or the end. The kind's heading line is dropped; others stay.
     */
    fun fromLines(dishName: String, lines: List<String>): ComponentSplit {
        val start = lines.indexOfFirst { typeOf(it) != null }
        if (start < 0) return ComponentSplit(lines, null)
        val type = typeOf(lines[start])!!
        var end = start + 1
        while (end < lines.size && !isHeadingLike(lines[end])) end++
        val own = lines.subList(start + 1, end)
        val rest = lines.subList(0, start) + lines.subList(end, lines.size)
        if (own.isEmpty() || rest.none { !isHeadingLike(it) }) return ComponentSplit(lines, null)
        return ComponentSplit(rest, ImportedComponent(type, nameFor(dishName, lines[start]), own))
    }

    /**
     * The lines at [indexes] of [lines] as a component of [type] headed [heading], the rest staying
     * with the dish; no component when that would take no line or every line.
     */
    fun fromIndexes(dishName: String, lines: List<String>, indexes: Set<Int>, heading: String, type: RecipeType): ComponentSplit {
        val own = lines.filterIndexed { i, _ -> i in indexes }
        val rest = lines.filterIndexed { i, _ -> i !in indexes }
        if (own.isEmpty() || rest.isEmpty()) return ComponentSplit(lines, null)
        return ComponentSplit(rest, ImportedComponent(type, nameFor(dishName, heading), own))
    }

    /**
     * [component] with the steps of the first of [sections] (name to steps) named for its kind
     * ("Make the marinade"), and [steps] without them. Unchanged when no section matches.
     */
    fun withSteps(
        component: ImportedComponent,
        steps: List<String>,
        sections: List<Pair<String, List<String>>>,
    ): Pair<ImportedComponent, List<String>> {
        val own = sections.firstOrNull { (name, s) -> s.isNotEmpty() && typeOf(name, trusted = true) == component.type }?.second
            ?: return component to steps
        val left = steps.toMutableList()
        own.forEach { left.remove(it) }
        if (left.isEmpty()) return component to steps
        return component.copy(steps = own) to left
    }

    private fun isHeadingLike(line: String): Boolean {
        val t = line.trim()
        if (t.isEmpty() || digit.containsMatchIn(t)) return false
        val words = t.split(whitespace).size
        return words <= MAX_HEADING_WORDS && (t.endsWith(':') || forPrefix.containsMatchIn(t) || typeOf(t) != null)
    }
}
