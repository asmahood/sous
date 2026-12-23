package com.asmahood.sous.engine.importer

/** A pasted recipe split into its parts, each line cleaned and stripped of list markers. */
data class PastedSections(
    /** Ingredient lines as written ("2 cloves garlic, minced"), not yet linked. */
    val ingredientLines: List<String>,
    /** Instruction steps in order. */
    val steps: List<String>,
)

/**
 * Reads a recipe pasted as plain text, line by line: for a page without structured data, or
 * a recipe copied from anywhere else.
 *
 * Each line is cleaned like page text (tags stripped, entities decoded, whitespace collapsed)
 * and loses a leading list marker: a bullet (`•`, `-`, `*`, `–`, `·`, `▪`), numbering (`1.`,
 * `1)`) or `Step 1:`. Numbering needs a space after it, so `1.5 cups flour` and `1 egg` keep
 * their amounts. Blank lines, heading lines and short sub-headings ending in a colon
 * (`For the sauce:`) are dropped; in [toRecipe], one naming a rub, marinade, sauce, glaze or
 * dressing starts the recipe's own seasoning ([ImportedRecipe.component]). Windows (`\r\n`) and
 * old Mac (`\r`) line breaks are read like `\n`.
 *
 * Pure and offline, and never throws. Ingredient lines are returned as written; the recipe
 * form reads them with [com.asmahood.sous.engine.recipes.IngredientLineParser].
 */
object PastedRecipeText {

    /** Most words in a line ending in a colon that's still read as a sub-heading. */
    private const val MAX_SUB_HEADING_WORDS = 5

    /** A line with more words than this reads as a step in a paste without headings. */
    private const val MAX_INGREDIENT_WORDS = 12

    private val marker = Regex(
        """^(?:[•·▪]\s*|[-*–](?:\s+|$)|\d{1,3}[.)](?:\s+|$)|step\s*\d+\s*[:.)\-–]?\s*)""",
        RegexOption.IGNORE_CASE,
    )
    private val numbered = Regex("""^(?:\d{1,3}[.)]\s+|step\s*\d+\b)""", RegexOption.IGNORE_CASE)
    private val ingredientsHeading = Regex("""^#*\s*ingredients\s*:?$""", RegexOption.IGNORE_CASE)
    private val stepsHeading = Regex(
        """^#*\s*(?:method|directions|instructions|steps|preparation)\s*:?$""",
        RegexOption.IGNORE_CASE,
    )
    private val servingsLine = Regex("""^(?:serves|servings|yields?|makes)\b\s*:?\s*(.*\d.*)$""", RegexOption.IGNORE_CASE)
    private val timeLine = Regex(
        """^(prep|preparation|cook|cooking|total)(?:\s+time)?\s*:\s*(.+)$""",
        RegexOption.IGNORE_CASE,
    )
    private val whitespace = Regex("\\s+")

    /**
     * The ingredient lines in [text]: one per non-blank line, cleaned and without list
     * markers. For a paste that holds only ingredients.
     */
    fun ingredientLines(text: String): List<String> = items(lines(text))

    /** The steps in [text]: one per non-blank line, cleaned and without numbering. */
    fun steps(text: String): List<String> = items(lines(text))

    /**
     * Splits one paste into ingredients and steps at its `Ingredients` and
     * `Method`/`Directions`/`Instructions`/`Steps`/`Preparation` heading lines (any case, with
     * an optional trailing colon or leading `#`s). Text above the first heading is the title
     * and details, read by [toRecipe], not ingredients.
     *
     * - Only a steps heading: the lines above it are the ingredients.
     * - No ingredients heading, or none at all: the ingredients are the lines before the first
     *   numbered line (`1.`, `1)`, `Step 1`), and the steps start there. With no numbered line,
     *   the steps start at the first line that ends in `.` or `!` or has more than 12 words.
     *
     * "Serves 4", "Prep time: 15 mins" and the like are details, never ingredients.
     */
    fun split(text: String): PastedSections {
        val parts = parts(text)
        return PastedSections(items(parts.ingredients), items(parts.steps))
    }

    /**
     * The paste as an [ImportedRecipe], ingredients and steps from [split]. From the lines
     * above the first heading come the name (the first line that isn't a detail, else ""),
     * and from those lines and the ingredients the servings ("Serves 4", "Makes: 12",
     * "Yield 6") and times ("Prep: 15 mins", "Cook time: 1 hr", "Total time: PT1H"). Total
     * time is prep + cook when it's missing and both are known. There's no image; [sourceUrl]
     * is passed through. The name is trimmed like a page's ([RecipePageParser.recipeName]).
     */
    fun toRecipe(text: String, sourceUrl: String = ""): ImportedRecipe {
        val parts = parts(text)
        val details = (parts.header + parts.detailLines).map(::stripMarker)
        val servings = RecipePageParser.servingsIn(details.mapNotNull { servingsLine.find(it)?.groupValues?.get(1) })
        fun time(vararg labels: String) = details.firstNotNullOfOrNull { line ->
            timeLine.find(line)?.takeIf { it.groupValues[1].lowercase() in labels }
                ?.let { RecipePageParser.minutes(it.groupValues[2]) }
        }
        val prep = time("prep", "preparation")
        val cook = time("cook", "cooking")
        val total = time("total") ?: if (prep != null && cook != null) prep + cook else null
        val name = RecipePageParser.recipeName(
            parts.header.map(::stripMarker).firstOrNull { it.isNotEmpty() && !isDetail(it) && !isSubHeading(it) }.orEmpty(),
            sourceUrl,
        )
        // A sub-heading naming a kind ("For the marinade:") starts the recipe's own seasoning (#391).
        val split = SeasoningComponents.fromLines(name, withHeadings(parts.ingredients))
        val component = split.component?.let { c -> c.copy(ingredientLines = c.ingredientLines.filterNot(::isSubHeading)) }
        return ImportedRecipe(
            name = name,
            servings = servings,
            prepMinutes = prep,
            cookMinutes = cook,
            totalMinutes = total,
            ingredientLines = split.dishLines.filterNot(::isSubHeading),
            steps = items(parts.steps),
            imageUrl = null,
            sourceUrl = sourceUrl,
            component = component?.takeIf { it.ingredientLines.isNotEmpty() },
        )
    }

    /** Raw (cleaned, marker still on) lines of each part of a paste. */
    private class Parts(
        val header: List<String>,
        val ingredients: List<String>,
        val steps: List<String>,
        /** Detail lines ("Serves 4") taken out of the ingredients. */
        val detailLines: List<String>,
    )

    private enum class Section { HEADER, INGREDIENTS, STEPS }

    private fun parts(text: String): Parts {
        val header = mutableListOf<String>()
        val ingredients = mutableListOf<String>()
        val steps = mutableListOf<String>()
        var section = Section.HEADER
        var sawIngredients = false
        var sawSteps = false
        for (line in lines(text)) {
            when {
                ingredientsHeading.matches(line) -> {
                    section = Section.INGREDIENTS
                    sawIngredients = true
                }
                stepsHeading.matches(line) -> {
                    section = Section.STEPS
                    sawSteps = true
                }
                else -> when (section) {
                    Section.HEADER -> header += line
                    Section.INGREDIENTS -> ingredients += line
                    Section.STEPS -> steps += line
                }
            }
        }
        val (ingredientPart, stepPart, headerPart) = when {
            sawIngredients && sawSteps -> Triple(ingredients, steps, header)
            sawSteps -> Triple(header, steps, emptyList<String>()) // Only a steps heading.
            sawIngredients -> byShape(ingredients).let { (i, s) -> Triple(i, s, header) }
            else -> byShape(header).let { (i, s) -> Triple(i, s, emptyList<String>()) }
        }
        val (details, rest) = ingredientPart.partition { isDetail(stripMarker(it)) }
        return Parts(headerPart, rest, stepPart, details)
    }

    /** Ingredients then steps in a run of lines without headings; see [split]. */
    private fun byShape(lines: List<String>): Pair<List<String>, List<String>> {
        var first = lines.indexOfFirst { numbered.containsMatchIn(it) }
        if (first < 0) {
            first = lines.indexOfFirst { line ->
                val s = stripMarker(line)
                !isDetail(s) && (s.endsWith('.') || s.endsWith('!') || words(s) > MAX_INGREDIENT_WORDS)
            }
        }
        if (first < 0) return lines to emptyList()
        return lines.subList(0, first) to lines.subList(first, lines.size)
    }

    /** Non-blank cleaned lines. */
    private fun lines(text: String): List<String> =
        text.lines().map(RecipePageParser::clean).filter { it.isNotEmpty() }

    /** Lines as items: markers off; empty lines, headings and sub-headings dropped. */
    private fun items(lines: List<String>): List<String> = lines
        .filterNot { ingredientsHeading.matches(it) || stepsHeading.matches(it) }
        .map(::stripMarker)
        .filter { it.isNotEmpty() && !isSubHeading(it) }

    /** Lines as [items], sub-headings kept. */
    private fun withHeadings(lines: List<String>): List<String> = lines
        .filterNot { ingredientsHeading.matches(it) || stepsHeading.matches(it) }
        .map(::stripMarker)
        .filter { it.isNotEmpty() }

    private fun stripMarker(line: String): String = line.replaceFirst(marker, "").trim()

    private fun isSubHeading(line: String): Boolean = line.endsWith(':') && words(line) <= MAX_SUB_HEADING_WORDS

    private fun isDetail(line: String): Boolean =
        servingsLine.matches(line) || timeLine.find(line)?.let { RecipePageParser.minutes(it.groupValues[2]) } != null

    private fun words(line: String): Int = line.split(whitespace).count { it.isNotEmpty() }
}
