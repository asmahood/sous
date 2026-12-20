package com.asmahood.sous.ui.recipes

import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.RubRequest
import com.asmahood.sous.ai.nano.NanoPrompts
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.plan.PlanSimulation
import com.asmahood.sous.engine.recipes.IngredientLineParser
import com.asmahood.sous.engine.scaling.RecipeScaler
import com.asmahood.sous.engine.search.CatalogEntry
import com.asmahood.sous.engine.search.IngredientMatcher
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.RecipeLine
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.engine.units.UnitNames
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * What a rub or marinade is asked for (#51 AC2): [type] is [RecipeType.SPICE_RUB] or
 * [RecipeType.MARINADE]; [protein] and [baseCuisine] come from the base recipe (or the protein the
 * user picked, from the library); [chosenCuisine] is the cuisine the user picked, if any; amounts
 * are for [portions].
 */
data class RubAsk(
    val type: RecipeType,
    val protein: Protein?,
    val baseCuisine: String?,
    val chosenCuisine: String?,
    val portions: Int,
)

/** How one line of a [RubIdea] stands against the stock, as the app's Matcher sees it (#51 AC3). */
sealed interface RubLineStatus {
    /** In stock (or close enough to cook, or a staple not out). */
    data object InStock : RubLineStatus

    /** A staple running low, or a little short. */
    data object Low : RubLineStatus

    /** Out or short, but an in-stock substitute covers it: use [names] instead. */
    data class Substitute(val names: String) : RubLineStatus

    /** Some, but well short. */
    data object Short : RubLineStatus

    /** None in stock. */
    data object Missing : RubLineStatus

    /** The line names nothing in the catalog, so the stock can't be checked. */
    data object NotInCatalog : RubLineStatus

    val countsAsMissing: Boolean get() = this == Short || this == Missing || this == NotInCatalog
}

/** One ingredient line of a [RubIdea] as AI wrote it, with its stock status. */
data class RubIdeaLine(val text: String, val status: RubLineStatus)

/**
 * A rub or marinade AI suggested (#51 AC3), checked against the stock: [draft] as AI wrote it
 * (typed as asked), its [lines] with their status, and the names of what's [missing].
 */
data class RubIdea(
    val draft: AiRecipeDraft,
    val lines: List<RubIdeaLine>,
    val missing: List<String>,
)

/**
 * Asks AI for rub or marinade ideas for a base recipe or the library (#51 AC2, AC3).
 *
 * The request carries the [RubAsk], the names of the in-stock catalog ingredients other than
 * proteins (level-tracked staples first, at most [MAX_IN_STOCK]) and the names of the user's rubs
 * and marinades (at most [MAX_AVOID]), so ideas don't repeat them.
 *
 * Each idea's stock status is the app's own: its lines are read with [IngredientLineParser], linked
 * to a catalog ingredient when the match is confident (name or alias, as [AiSubstitutes] does), and
 * matched with [Matcher] like a saved recipe at [RubAsk.portions]. A line that links to nothing is
 * [RubLineStatus.NotInCatalog] and counts as missing. Ideas named like an existing rub or marinade
 * or an earlier idea, and ideas with no line that links, are dropped; at most [MAX_IDEAS] are kept.
 */
class AiRubs @Inject constructor(
    private val router: AiRouter,
    private val catalog: CatalogRepository,
    private val kitchen: KitchenStateRepository,
) {

    /** Whether rubs and marinades can be asked for now. */
    fun availability(): Flow<AiAvailability> = router.availability(AiTask.RUBS)

    /** The name of the model that answers ("Gemini Nano"); null when none can now. */
    fun answeringModel(): Flow<String?> = router.providers().map { statuses ->
        statuses.firstOrNull { AiTask.RUBS in it.provider.tasks && it.availability == AiAvailability.Available }?.provider?.name
    }.distinctUntilChanged()

    /** Ideas for [ask], checked against the kitchen now. An empty list when none survive. */
    suspend fun suggest(ask: RubAsk): AiResult<List<RubIdea>> {
        val state = kitchen.computeNow()
        val snapshot = state.snapshot
        val existing = snapshot.recipes.filter { it.type == RecipeType.SPICE_RUB || it.type == RecipeType.MARINADE }
        val request = RubRequest(
            protein = ask.protein?.takeIf { it != Protein.NONE },
            baseCuisine = ask.baseCuisine,
            chosenCuisine = ask.chosenCuisine?.takeUnless { it.equals(ask.baseCuisine, ignoreCase = true) },
            inStock = inStock(snapshot),
            avoidNames = existing.map { it.name }.sortedWith(String.CASE_INSENSITIVE_ORDER).take(MAX_AVOID),
            type = ask.type,
            portions = ask.portions,
        )
        return when (val result = router.suggestRubs(request)) {
            is AiResult.Success -> {
                val aliases = catalog.observeAliases().first()
                val entries = snapshot.ingredients.flatMap { ingredient ->
                    listOf(CatalogEntry(ingredient.id, ingredient.name, isAlias = false)) +
                        aliases[ingredient.id].orEmpty().map { CatalogEntry(ingredient.id, it, isAlias = true) }
                }
                val taken = existing.map { it.name.trim().lowercase() }.toMutableSet()
                val ideas = result.value
                    .map { it.copy(type = ask.type) }
                    .filter { taken.add(it.name.trim().lowercase()) && it.name.isNotBlank() }
                    .mapNotNull { draft -> check(draft, ask.portions, state.snapshot, state.simulation, entries) }
                    .take(MAX_IDEAS)
                AiResult.Success(ideas)
            }
            is AiResult.Failed -> result
            is AiResult.Unavailable -> result
        }
    }

    private fun check(
        draft: AiRecipeDraft,
        portions: Int,
        snapshot: KitchenSnapshot,
        simulation: PlanSimulation,
        entries: List<CatalogEntry>,
    ): RubIdea? {
        val texts = mergeDuplicates(draft.ingredientLines.map { it.trim() }.filter { it.isNotEmpty() }, snapshot, entries)
        val now = Instant.EPOCH
        val recipe = Recipe(
            id = DRAFT_ID,
            name = draft.name,
            type = draft.type ?: RecipeType.SPICE_RUB,
            servings = portions.coerceAtLeast(1),
            source = RecipeSource.AI,
            createdAt = now,
            updatedAt = now,
        )
        // Each text's line, when it links to a catalog ingredient.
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
        if (linked.none { it != null }) return null
        val scaled = RecipeScaler.scale(recipe, linked.filterNotNull(), recipe.servings)
        val match = Matcher.match(snapshot, simulation, scaled)
        val byLine = match.lines.associateBy { it.line.source.line.id }
        val lines = texts.mapIndexed { index, text ->
            val line = linked[index]
            val status = if (line == null) {
                RubLineStatus.NotInCatalog
            } else {
                val matched = byLine[line.line.id]
                if (matched == null) RubLineStatus.NotInCatalog else statusOf(matched.status)
            }
            RubIdeaLine(text, status)
        }
        val missing = texts.indices
            .filter { index -> lines[index].status.countsAsMissing && linked[index]?.optional != true }
            .map { index -> linked[index]?.ingredient?.name ?: IngredientLineParser.parse(texts[index]).ingredient.ifBlank { texts[index] } }
            .distinctBy { it.lowercase() }
        return RubIdea(draft.copy(ingredientLines = texts), lines, missing)
    }

    /**
     * [texts] with repeated ingredients merged into the first line that names them: lines that link to
     * the same catalog ingredient, or that name the same thing outside the catalog. Their amounts are
     * added up when every one has a single amount in the same unit ("1 tsp salt" and "1/2 tsp salt"
     * make "1½ tsp salt"); otherwise the first line stands for them all.
     */
    private fun mergeDuplicates(texts: List<String>, snapshot: KitchenSnapshot, entries: List<CatalogEntry>): List<String> {
        val parsed = texts.map { IngredientLineParser.parse(it) }
        val keys = texts.indices.map { index ->
            val name = parsed[index].ingredient.ifBlank { texts[index] }
            val match = IngredientMatcher.match(name, entries)
            match.bestId?.takeIf { match.confident && snapshot.ingredient(it) != null }?.let { "id:$it" }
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

    private fun statusOf(status: LineStatus): RubLineStatus = when (status) {
        is LineStatus.InStock, is LineStatus.Present, is LineStatus.MadeAhead -> RubLineStatus.InStock
        is LineStatus.SlightlyShort -> RubLineStatus.Low
        is LineStatus.Staple -> when (status.level) {
            Level.FULL -> RubLineStatus.InStock
            Level.LOW -> RubLineStatus.Low
            Level.OUT -> RubLineStatus.Missing
        }
        is LineStatus.Substitute -> RubLineStatus.Substitute(status.parts.joinToString(" + ") { it.ingredient.name.inSentence() })
        is LineStatus.Short -> RubLineStatus.Short
        LineStatus.Missing -> RubLineStatus.Missing
    }

    companion object {
        /** At most this many ideas are shown. */
        const val MAX_IDEAS = NanoPrompts.MAX_RUB_IDEAS

        /** The most in-stock names sent: spices and staples fit well within the on-device window. */
        const val MAX_IN_STOCK = 80

        /** The most existing rub and marinade names sent. */
        const val MAX_AVOID = 40

        /** The id of the unsaved recipe an idea is matched as. */
        private const val DRAFT_ID = -1L

        /**
         * The in-stock catalog ingredients' names other than proteins, level-tracked staples (spices,
         * oils, condiments) first, then the rest, each by name.
         */
        fun inStock(snapshot: KitchenSnapshot): List<String> =
            AiSubstitutes.inStock(snapshot)
                .filter { it.protein == null || it.protein == Protein.NONE }
                .sortedBy { if (it.trackingMode == TrackingMode.LEVEL) 0 else 1 }
                .take(MAX_IN_STOCK)
                .map { it.name }
    }
}
