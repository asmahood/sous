package com.asmahood.sous.engine.backup

import com.asmahood.sous.engine.model.CookNote
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeStep
import com.asmahood.sous.engine.model.RecipeType
import java.text.Normalizer
import java.time.ZoneId
import java.util.Locale

/** A recipe with everything its Markdown file shows. */
data class MarkdownRecipe(
    val recipe: Recipe,
    /** In any order; written by position. */
    val ingredients: List<RecipeIngredient>,
    /** In any order; written by position. */
    val steps: List<RecipeStep>,
    val cuisines: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    /** In any order; written oldest first. */
    val notes: List<CookNote> = emptyList(),
    /** The photo's zip entry (`photos/<file>`), or null for none. */
    val photoEntry: String? = null,
)

/**
 * A recipe as a readable Markdown file, for the `recipes/` folder of an export. People read these
 * files; nothing reads them back, so the layout can change freely.
 */
object RecipeMarkdown {

    /** [recipe] as Markdown, ending in one newline. Note dates are the day in [zone]. */
    fun format(recipe: MarkdownRecipe, zone: ZoneId): String {
        val r = recipe.recipe
        val blocks = mutableListOf<String>()
        blocks += "# ${r.name.oneLine()}"
        recipe.photoEntry?.let { blocks += "![${r.name.oneLine().escapeBrackets()}](../$it)" }
        blocks += details(recipe).joinToString("\n") { "- $it" }
        val ingredients = recipe.ingredients.sortedBy { it.position }
        if (ingredients.isNotEmpty()) {
            blocks += "## Ingredients"
            blocks += ingredients.joinToString("\n") { listItem("- ", ingredientLine(it)) }
        }
        val steps = recipe.steps.sortedBy { it.position }
        if (steps.isNotEmpty()) {
            blocks += "## Steps"
            blocks += steps.mapIndexed { i, step -> listItem("${i + 1}. ", step.text) }.joinToString("\n")
        }
        val notes = recipe.notes.sortedWith(compareBy<CookNote> { it.createdAt }.thenBy { it.id })
        if (notes.isNotEmpty()) {
            blocks += "## Notes"
            blocks += notes.joinToString("\n") { note ->
                val day = note.createdAt.atZone(zone).toLocalDate()
                listItem("- ", "**$day:** ${note.text}")
            }
        }
        return blocks.joinToString("\n\n") + "\n"
    }

    private fun details(recipe: MarkdownRecipe): List<String> {
        val r = recipe.recipe
        return buildList {
            add("**Type:** ${typeLabel(r.type)}")
            add("**Servings:** ${r.servings}")
            r.prepMinutes?.let { add("**Prep:** ${duration(it)}") }
            r.cookMinutes?.let { add("**Cook:** ${duration(it)}") }
            if (recipe.cuisines.isNotEmpty()) add("**Cuisines:** ${recipe.cuisines.joinToString(", ") { it.oneLine() }}")
            if (recipe.tags.isNotEmpty()) add("**Tags:** ${recipe.tags.joinToString(", ") { it.oneLine() }}")
            r.sourceUrl?.takeIf { it.isNotBlank() }?.let { add("**Source:** ${it.oneLine()}") }
        }
    }

    private fun typeLabel(type: RecipeType): String = when (type) {
        RecipeType.MAIN -> "Main"
        RecipeType.SIDE -> "Side"
        RecipeType.SPICE_RUB -> "Spice rub"
        RecipeType.MARINADE -> "Marinade"
        RecipeType.GLAZE -> "Glaze"
        RecipeType.DRESSING -> "Dressing"
        RecipeType.SNACK -> "Snack"
        RecipeType.DESSERT -> "Dessert"
        RecipeType.SAUCE -> "Sauce"
    }

    /** "45 min", "1 h", "1 h 10 min". */
    internal fun duration(minutes: Int): String {
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0 -> "$m min"
            m == 0 -> "$h h"
            else -> "$h h $m min"
        }
    }

    /** The line as written, marked "(optional)" unless it already says so. */
    private fun ingredientLine(line: RecipeIngredient): String {
        val text = line.originalText.trim()
        return if (line.optional && !text.contains("optional", ignoreCase = true)) "$text (optional)" else text
    }

    /**
     * A list item whose later lines are indented under its [marker], so multi-line text stays in
     * the item. Blank lines are kept (empty), trailing spaces dropped.
     */
    private fun listItem(marker: String, text: String): String {
        val indent = " ".repeat(marker.length)
        val lines = text.trim().lines().map { it.trimEnd() }
        return lines.mapIndexed { i, line ->
            when {
                i == 0 -> marker + line
                line.isEmpty() -> ""
                else -> indent + line
            }
        }.joinToString("\n")
    }

    private fun String.oneLine(): String = trim().replace(WHITESPACE, " ")

    private fun String.escapeBrackets(): String = replace("[", "\\[").replace("]", "\\]")

    private val WHITESPACE = Regex("\\s+")
}

/** Longest slug before any `-2` suffix, short enough for every filesystem. */
private const val MAX_SLUG_LENGTH = 60

/** Names Windows reserves for devices, whatever the extension. */
private val WINDOWS_RESERVED = setOf("con", "prn", "aux", "nul") +
    (1..9).flatMap { listOf("com$it", "lpt$it") }

/** Letters NFD doesn't split into a base letter and an accent. */
private val FOLDS = mapOf('ß' to "ss", 'æ' to "ae", 'œ' to "oe", 'ø' to "o", 'ł' to "l", 'đ' to "d", 'þ' to "th")

/**
 * A file name stem for each recipe, by id: lowercase ASCII letters, digits and single hyphens
 * ("Crème brûlée!" → `creme-brulee`), at most [MAX_SLUG_LENGTH] characters before any suffix, and
 * never empty ("recipe"). Slugs are unique: a repeat gets `-2`, `-3`, … in id order, so the same
 * recipes always get the same slugs.
 */
fun recipeSlugs(recipes: List<Pair<Long, String>>): Map<Long, String> {
    val used = mutableSetOf<String>()
    val slugs = linkedMapOf<Long, String>()
    for ((id, name) in recipes.sortedBy { it.first }) {
        val base = slugOf(name)
        var slug = base
        var n = 2
        while (!used.add(slug)) slug = "$base-${n++}"
        slugs[id] = slug
    }
    return slugs
}

internal fun slugOf(name: String): String {
    val folded = buildString {
        for (c in Normalizer.normalize(name.lowercase(Locale.ROOT), Normalizer.Form.NFD)) {
            append(FOLDS[c] ?: c.toString())
        }
    }
    val slug = folded
        .replace(Regex("\\p{M}+"), "")
        .replace(Regex("[^a-z0-9]+"), "-")
        .trim('-')
        .take(MAX_SLUG_LENGTH)
        .trimEnd('-')
    return when {
        slug.isEmpty() -> "recipe"
        slug in WINDOWS_RESERVED -> "$slug-recipe"
        else -> slug
    }
}
