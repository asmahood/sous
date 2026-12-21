package com.asmahood.sous.ui.recipes

import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.KitchenInventory
import com.asmahood.sous.ai.RubRequest
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.ai.nano.NanoPrompts
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * What a rub, marinade, seasoning, glaze or dressing is asked for (#51 AC2, #367): its [kind];
 * [protein] and [baseCuisine] come from the base recipe (or the protein the
 * user picked, from the library); [chosenCuisine] is the cuisine the user picked, if any; amounts
 * are for [portions].
 */
data class RubAsk(
    val kind: SeasoningKind,
    val protein: Protein?,
    val baseCuisine: String?,
    val chosenCuisine: String?,
    val portions: Int,
) {
    /** The recipe type the ideas save as. */
    val type: RecipeType get() = kind.type
}

/**
 * A rub, marinade, seasoning, glaze or dressing AI suggested (#51 AC3), checked against the stock: [draft] as AI wrote it
 * (typed as asked), its [lines] with their status, and the names of what's [missing].
 */
data class RubIdea(
    val draft: AiRecipeDraft,
    val lines: List<DraftLine>,
    val missing: List<String>,
)

/**
 * Asks AI for rub, marinade, seasoning, glaze or dressing ideas for a base recipe or the library
 * (#51 AC2, AC3, #367).
 *
 * The request carries the [RubAsk], the names of the in-stock catalog ingredients other than
 * proteins (level-tracked staples first, at most [MAX_IN_STOCK]) and the names of the user's
 * recipes of the type asked for (at most [MAX_AVOID]), so ideas don't repeat them.
 *
 * Each idea's stock status is the app's own ([AiDraftLines], at [RubAsk.portions]): a line that
 * links to nothing is [DraftLineStatus.NotInCatalog] and counts as missing. Ideas named like an
 * existing recipe of that type or an earlier idea, and ideas with no line that links, are dropped; at
 * most [MAX_IDEAS] are kept.
 */
class AiRubs @Inject constructor(
    private val router: AiRouter,
    private val catalog: CatalogRepository,
    private val kitchen: KitchenStateRepository,
) {

    /** Whether rubs, marinades, seasonings, glazes and dressings can be asked for now. */
    fun availability(): Flow<AiAvailability> = router.availability(AiTask.RUBS)

    /** The name of the model that answers ("Gemini Nano"); null when none can now. */
    fun answeringModel(): Flow<String?> = router.providers().map { statuses ->
        statuses.firstOrNull { AiTask.RUBS in it.provider.tasks && it.availability == AiAvailability.Available }?.provider?.name
    }.distinctUntilChanged()

    /** Ideas for [ask], checked against the kitchen now. An empty list when none survive. */
    suspend fun suggest(ask: RubAsk): AiResult<List<RubIdea>> {
        val state = kitchen.computeNow()
        val snapshot = state.snapshot
        val existing = snapshot.recipes.filter { it.type == ask.type }
        val request = RubRequest(
            protein = ask.protein?.takeIf { it != Protein.NONE },
            baseCuisine = ask.baseCuisine,
            chosenCuisine = ask.chosenCuisine?.takeUnless { it.equals(ask.baseCuisine, ignoreCase = true) },
            inStock = inStock(snapshot),
            avoidNames = existing.map { it.name }.sortedWith(String.CASE_INSENSITIVE_ORDER).take(MAX_AVOID),
            kind = ask.kind,
            portions = ask.portions,
        )
        return when (val result = router.suggestRubs(request)) {
            is AiResult.Success -> {
                val checker = AiDraftLines.of(state, catalog)
                val taken = existing.map { it.name.trim().lowercase() }.toMutableSet()
                val ideas = result.value
                    .map { it.copy(type = ask.type) }
                    .filter { taken.add(it.name.trim().lowercase()) && it.name.isNotBlank() }
                    .mapNotNull { draft ->
                        val check = checker.check(draft.name, ask.type, draft.ingredientLines, ask.portions)
                        RubIdea(draft.copy(ingredientLines = check.texts), check.lines, check.missing).takeIf { check.linked }
                    }
                    .take(MAX_IDEAS)
                AiResult.Success(ideas)
            }
            is AiResult.Failed -> result
            is AiResult.Unavailable -> result
        }
    }

    companion object {
        /** At most this many ideas are shown. */
        const val MAX_IDEAS = NanoPrompts.MAX_RUB_IDEAS

        /** The most in-stock names sent: spices and staples fit well within the on-device window. */
        const val MAX_IN_STOCK = 80

        /** The most existing names of the type asked for sent. */
        const val MAX_AVOID = 40

        /**
         * The in-stock catalog ingredients' names other than proteins, level-tracked staples (spices,
         * oils, condiments) first, then the rest, each by name.
         */
        fun inStock(snapshot: KitchenSnapshot): List<String> =
            KitchenInventory.inStock(snapshot)
                .filter { it.protein == null || it.protein == Protein.NONE }
                .sortedBy { if (it.trackingMode == TrackingMode.LEVEL) 0 else 1 }
                .take(MAX_IN_STOCK)
                .map { it.name }
    }
}
