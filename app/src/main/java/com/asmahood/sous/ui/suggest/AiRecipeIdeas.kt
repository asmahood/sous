package com.asmahood.sous.ui.suggest

import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.InventoryLine
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.ui.recipes.AiDraftLines
import com.asmahood.sous.ui.recipes.AiSubstitutes
import com.asmahood.sous.ui.recipes.DraftLine
import javax.inject.Inject
import kotlin.math.round
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * What new recipe ideas are asked for (#49 AC2): a main or side ([type]), an optional [cuisine]
 * and [maxMinutes], the [portions] and the ingredients each idea [mustUse].
 */
data class IdeaAsk(
    val type: RecipeType,
    val cuisine: String?,
    val maxMinutes: Int?,
    val portions: Int,
    val mustUse: List<String>,
) {
    init {
        require(type == RecipeType.MAIN || type == RecipeType.SIDE) { "type must be a main or side, was $type" }
    }
}

/**
 * A recipe AI suggested (#49 AC4, AC5), checked against the stock by the app: [draft] as AI wrote it
 * (typed as asked), its [lines] with their status, the names of what's [missing], and its [bucket].
 */
data class RecipeIdea(
    val draft: AiRecipeDraft,
    val lines: List<DraftLine>,
    val missing: List<String>,
    val bucket: Bucket,
)

/**
 * Asks AI for new recipe ideas from what's in the kitchen (#49 AC2-AC5).
 *
 * The request carries the [IdeaAsk], the kitchen's unreserved stock ([inventory]: use-soon items
 * flagged and first) and the names of the saved mains and sides (at most [MAX_AVOID]), so ideas
 * don't repeat them.
 *
 * Readiness is the app's own, never AI's: each idea's lines are checked with [AiDraftLines], and its
 * bucket is [Matcher.bucketOf] the ingredients that count as missing, lines outside the catalog
 * included. Ideas with a blank name or named like a saved recipe or an earlier idea are dropped; at
 * most [MAX_IDEAS] are kept.
 */
class AiRecipeIdeas @Inject constructor(
    private val router: AiRouter,
    private val catalog: CatalogRepository,
    private val kitchen: KitchenStateRepository,
) {

    /** Whether recipe ideas can be asked for now, and if not, why. */
    fun availability(): Flow<AiAvailability> = router.availability(AiTask.RECIPES)

    /** The name of the model that answers ("Gemini"); null when none can now. */
    fun answeringModel(): Flow<String?> = router.providers().map { statuses ->
        statuses.firstOrNull { AiTask.RECIPES in it.provider.tasks && it.availability == AiAvailability.Available }?.provider?.name
    }.distinctUntilChanged()

    /** Names of the in-stock catalog ingredients, use-soon ones first, for picking what an idea must use. */
    suspend fun inStockNames(): List<String> = inventory(kitchen.computeNow()).map { it.name }

    /** Ideas for [ask], checked against the kitchen now. An empty list when none survive. */
    suspend fun suggest(ask: IdeaAsk): AiResult<List<RecipeIdea>> {
        val state = kitchen.computeNow()
        val recipes = state.snapshot.recipes
        val request = RecipeIdeasRequest(
            type = ask.type,
            cuisine = ask.cuisine,
            maxMinutes = ask.maxMinutes,
            portions = ask.portions,
            mustUse = ask.mustUse,
            inventory = inventory(state),
            avoidNames = recipes
                .filter { it.type == RecipeType.MAIN || it.type == RecipeType.SIDE }
                .map { it.name }
                .sortedWith(String.CASE_INSENSITIVE_ORDER)
                .take(MAX_AVOID),
        )
        return when (val result = router.generateRecipes(request)) {
            is AiResult.Success -> {
                val checker = AiDraftLines.of(state, catalog)
                val taken = recipes.map { it.name.trim().lowercase() }.toMutableSet()
                val ideas = result.value
                    .filter { it.name.isNotBlank() && taken.add(it.name.trim().lowercase()) }
                    .take(MAX_IDEAS)
                    .map { draft ->
                        val portions = draft.portions?.takeIf { it > 0 } ?: ask.portions
                        val check = checker.check(draft.name, ask.type, draft.ingredientLines, portions)
                        RecipeIdea(
                            draft = draft.copy(name = draft.name.trim(), type = ask.type, portions = portions, ingredientLines = check.texts),
                            lines = check.lines,
                            missing = check.missing,
                            bucket = Matcher.bucketOf(check.missing.size),
                        )
                    }
                AiResult.Success(ideas)
            }
            is AiResult.Failed -> result
            is AiResult.Unavailable -> result
        }
    }

    companion object {
        /** At most this many ideas are shown (#49 AC4). */
        const val MAX_IDEAS = 3

        /** The most kitchen lines sent. */
        const val MAX_INVENTORY = 120

        /** The most saved recipe names sent. */
        const val MAX_AVOID = 100

        /**
         * The in-stock catalog ingredients with their unreserved amount now, in the base unit; a
         * level-tracked staple has no amount, and an ingredient the plan has wholly reserved is left
         * out. One with a batch to use soon is flagged. Use-soon first, then the rest, each by name,
         * at most [MAX_INVENTORY].
         */
        fun inventory(state: KitchenState): List<InventoryLine> {
            val snapshot = state.snapshot
            return AiSubstitutes.inStock(snapshot).mapNotNull { ingredient ->
                val useSoon = snapshot.batchesOf(ingredient.id).any { snapshot.useByStatus(it) == UseByStatus.USE_SOON }
                if (ingredient.trackingMode == TrackingMode.LEVEL) {
                    InventoryLine(ingredient.name, useSoon = useSoon)
                } else {
                    val amount = state.simulation.availableNow(ingredient.id).amount
                    if (amount <= 0.0) return@mapNotNull null
                    val (value, unit) = when (ingredient.baseUnit) {
                        BaseUnit.GRAM -> roundAmount(amount) to "g"
                        BaseUnit.MILLILITRE -> roundAmount(amount) to "ml"
                        BaseUnit.EACH -> roundAmount(amount) to ingredient.eachUnitName
                    }
                    InventoryLine(ingredient.name, value, unit, useSoon)
                }
            }
                .sortedWith(compareBy<InventoryLine> { if (it.useSoon) 0 else 1 }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                .take(MAX_INVENTORY)
        }

        /** Whole numbers from 10 up, one decimal below. */
        private fun roundAmount(amount: Double): Double =
            if (amount >= 10) round(amount) else round(amount * 10) / 10
    }
}
