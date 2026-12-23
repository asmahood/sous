package com.asmahood.sous.ui.recipes

import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.grocery.GroceryNeed
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.recipes.IngredientLineParser
import com.asmahood.sous.engine.scaling.RecipeScaler
import com.asmahood.sous.engine.search.CatalogEntry
import com.asmahood.sous.engine.search.IngredientMatcher
import com.asmahood.sous.engine.snapshot.RecipeLine
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.engine.units.UnitNames
import java.time.Instant
import kotlinx.coroutines.flow.first

/** How one line of an AI draft stands against the stock, as the app's Matcher sees it (#49 AC5, #51 AC3). */
sealed interface DraftLineStatus {
    /** In stock (or close enough to cook, or a staple not out). */
    data object InStock : DraftLineStatus

    /** A staple running low, or a little short. */
    data object Low : DraftLineStatus

    /** Out or short, but an in-stock substitute covers it: use [names] instead. */
    data class Substitute(val names: String) : DraftLineStatus

    /** Some, but well short. */
    data object Short : DraftLineStatus

    /** None in stock. */
    data object Missing : DraftLineStatus

    /** The line names nothing in the catalog, so the stock can't be checked. */
    data object NotInCatalog : DraftLineStatus

    val countsAsMissing: Boolean get() = this == Short || this == Missing || this == NotInCatalog
}

/** One ingredient line of an AI draft as AI wrote it, with its stock status. */
data class DraftLine(val text: String, val status: DraftLineStatus)

/**
 * An AI draft's ingredient lines checked against the kitchen: [texts] (trimmed, repeats merged),
 * each one's [lines] status, the names of what's [missing] (required lines only, each once), and
 * whether any line [linked] to a catalog ingredient. [links] is each text's line as it would save,
 * parallel to [texts], null where it links to nothing (#390).
 */
data class DraftCheck(
    val texts: List<String>,
    val lines: List<DraftLine>,
    val missing: List<String>,
    val linked: Boolean,
    val links: List<RecipeIngredient?> = texts.map { null },
) {
    /** Whether every line that isn't optional links to a catalog ingredient, so it can save without the form. */
    val requiredLinked: Boolean
        get() = texts.indices.all { links[it] != null || IngredientLineParser.parse(texts[it]).optional }
}

/**
 * What to buy for an AI draft (#399): the [needs] of its linked lines, and the [unlinked] required
 * lines' ingredient words, for the grocery list as text items.
 */
data class DraftShopping(val needs: List<GroceryNeed>, val unlinked: List<String>)

/**
 * Checks AI drafts' ingredient lines against the kitchen [state] with the app's own matching, so
 * nothing about readiness comes from AI. Lines are read with [IngredientLineParser], linked to a
 * catalog ingredient when the match is confident (name or alias, as [AiSubstitutes] does), and
 * matched with [Matcher] like a saved recipe. A line that links to nothing is
 * [DraftLineStatus.NotInCatalog] and counts as missing; a linked optional line never does.
 */
class AiDraftLines private constructor(
    private val state: KitchenState,
    private val entries: List<CatalogEntry>,
) {

    /** [lines] of a draft called [name], a [type], matched at [portions]. */
    fun check(name: String, type: RecipeType, lines: List<String>, portions: Int): DraftCheck {
        val texts = mergeDuplicates(lines.map { it.trim() }.filter { it.isNotEmpty() })
        val (linked, match) = matchLines(name, type, texts, portions)
        val byLine = match?.lines.orEmpty().associateBy { it.line.source.line.id }
        val statuses = texts.mapIndexed { index, text ->
            val status = linked[index]?.let { line -> byLine[line.line.id]?.let { statusOf(it.status) } } ?: DraftLineStatus.NotInCatalog
            DraftLine(text, status)
        }
        val missing = texts.indices
            .filter { index -> statuses[index].status.countsAsMissing && linked[index]?.optional != true }
            .map { index -> linked[index]?.ingredient?.name ?: ingredientWords(texts[index]) }
            .distinctBy { it.lowercase() }
        return DraftCheck(texts, statuses, missing, linked = linked.any { it != null }, links = linked.map { it?.line })
    }

    /**
     * What to buy to make [lines] of a draft called [name], a [type], at [portions] (#399): the
     * linked lines' shortfall ([GroceryShortfall]), and the required lines that link to nothing, by
     * their ingredient words.
     */
    fun shopping(name: String, type: RecipeType, lines: List<String>, portions: Int): DraftShopping {
        val texts = mergeDuplicates(lines.map { it.trim() }.filter { it.isNotEmpty() })
        val (linked, match) = matchLines(name, type, texts, portions)
        val unlinked = texts.indices
            .filter { linked[it] == null && !IngredientLineParser.parse(texts[it]).optional }
            .map { ingredientWords(texts[it]) }
            .distinctBy { it.lowercase() }
        return DraftShopping(match?.let(GroceryShortfall::of).orEmpty(), unlinked)
    }

    /** Each of [texts]' line when it links to a catalog ingredient, and the linked ones matched at [portions]. */
    private fun matchLines(name: String, type: RecipeType, texts: List<String>, portions: Int): Pair<List<RecipeLine?>, RecipeMatch?> {
        val snapshot = state.snapshot
        val now = Instant.EPOCH
        val recipe = Recipe(
            id = DRAFT_ID,
            name = name,
            type = type,
            servings = portions.coerceAtLeast(1),
            source = RecipeSource.AI,
            createdAt = now,
            updatedAt = now,
        )
        val linked = texts.mapIndexed { index, text ->
            val parsed = IngredientLineParser.parse(text)
            val match = IngredientMatcher.match(parsed.ingredient, entries)
            val ingredient = match.bestId?.takeIf { match.confident }?.let { snapshot.ingredient(it) } ?: return@mapIndexed null
            val line = RecipeIngredient(
                id = index + 1L,
                recipeId = DRAFT_ID,
                position = index,
                originalText = text,
                ingredientId = ingredient.id,
                amount = parsed.amount,
                unit = parsed.unit?.takeIf { parsed.amount != null },
                optional = parsed.optional,
            )
            RecipeLine.of(line, ingredient, snapshot.unitsOf(ingredient.id))
        }
        if (linked.none { it != null }) return linked to null
        val scaled = RecipeScaler.scale(recipe, linked.filterNotNull(), recipe.servings)
        return linked to Matcher.match(snapshot, state.simulation, scaled)
    }

    private fun ingredientWords(text: String): String = IngredientLineParser.parse(text).ingredient.ifBlank { text }

    /**
     * [texts] with repeated ingredients merged into the first line that names them: lines that link to
     * the same catalog ingredient, or that name the same thing outside the catalog. Their amounts are
     * added up when every one has a single amount in the same unit ("1 tsp salt" and "1/2 tsp salt"
     * make "1½ tsp salt"); otherwise the first line stands for them all.
     */
    private fun mergeDuplicates(texts: List<String>): List<String> {
        val parsed = texts.map { IngredientLineParser.parse(it) }
        val keys = texts.indices.map { index ->
            val name = parsed[index].ingredient.ifBlank { texts[index] }
            val match = IngredientMatcher.match(name, entries)
            match.bestId?.takeIf { match.confident && state.snapshot.ingredient(it) != null }?.let { "id:$it" }
                ?: "name:${name.trim().lowercase()}"
        }
        return texts.indices.groupBy { keys[it] }.values.map { group ->
            val first = parsed[group.first()]
            val unit = UnitNames.normalise(first.unit)
            val summable = group.size > 1 && group.all { index ->
                parsed[index].amount != null && parsed[index].amountMax == null && UnitNames.normalise(parsed[index].unit) == unit
            }
            if (summable && first.ingredient.isNotBlank()) {
                "${UnitFormatter.format(group.sumOf { parsed[it].amount!! }, first.unit)} ${first.ingredient}"
            } else {
                texts[group.first()]
            }
        }
    }

    private fun statusOf(status: LineStatus): DraftLineStatus = when (status) {
        is LineStatus.InStock, is LineStatus.Present, is LineStatus.MadeAhead, LineStatus.AlwaysOnHand -> DraftLineStatus.InStock
        is LineStatus.SlightlyShort -> DraftLineStatus.Low
        is LineStatus.Staple -> when (status.level) {
            Level.FULL -> DraftLineStatus.InStock
            Level.LOW -> DraftLineStatus.Low
            Level.OUT -> DraftLineStatus.Missing
        }
        is LineStatus.Substitute -> DraftLineStatus.Substitute(status.parts.joinToString(" + ") { it.ingredient.name.inSentence() })
        is LineStatus.Short -> DraftLineStatus.Short
        LineStatus.Missing -> DraftLineStatus.Missing
    }

    companion object {
        /** The id of the unsaved recipe a draft is matched as. */
        private const val DRAFT_ID = -1L

        /** A checker for [state], linking lines to its catalog ingredients by name and [catalog] alias. */
        suspend fun of(state: KitchenState, catalog: CatalogRepository): AiDraftLines {
            val aliases = catalog.observeAliases().first()
            val entries = state.snapshot.ingredients.flatMap { ingredient ->
                listOf(CatalogEntry(ingredient.id, ingredient.name, isAlias = false)) +
                    aliases[ingredient.id].orEmpty().map { CatalogEntry(ingredient.id, it, isAlias = true) }
            }
            return AiDraftLines(state, entries)
        }
    }
}
