package com.asmahood.sous.ui.recipes

import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiSubstituteDraft
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.IngredientAmount
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.substitution.SubstitutionAmount
import com.asmahood.sous.data.substitution.SubstitutionDraft
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.search.CatalogEntry
import com.asmahood.sous.engine.search.IngredientMatcher
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.UnitConverter
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** One amount of a catalog ingredient in an [AiSuggestion]. */
data class SuggestedAmount(val ingredient: Ingredient, val amount: Double, val unit: String)

/**
 * A substitute AI suggested, checked against the catalog and the stock (#50 AC2, AC4): all of
 * [parts] together replace [original] of the missing ingredient.
 */
data class AiSuggestion(
    val original: SuggestedAmount,
    val parts: List<SuggestedAmount>,
    val note: String?,
) {
    /** What to save, as the user's own substitutions are saved. */
    fun toDraft(): SubstitutionDraft = SubstitutionDraft(
        original = SubstitutionAmount(original.ingredient.id, original.amount, original.unit),
        parts = parts.map { SubstitutionAmount(it.ingredient.id, it.amount, it.unit) },
        note = note,
    )
}

/**
 * Asks AI for substitutes for a missing recipe line, from what's in stock (#50 AC1, AC2, AC4).
 *
 * The request carries only the missing ingredient (name and the line's amount), the recipe's name
 * and role, and the names of the catalog ingredients in stock. Every part of a suggestion must name
 * one of those, matched as a confident catalog match (name or alias, [IngredientMatcher] tiers 0 and
 * 1) among the in-stock ingredients only, other than the missing one; and its amount's unit must
 * convert for its ingredient, as matching will need. A suggestion with any part that fails is
 * dropped. Suggestions with the same ingredients are offered once, and at most [MAX_SUGGESTIONS].
 */
class AiSubstitutes @Inject constructor(
    private val router: AiRouter,
    private val catalog: CatalogRepository,
) {

    /** Whether substitutes can be asked for now. */
    fun availability(): Flow<AiAvailability> = router.availability(AiTask.SUBSTITUTES)

    /** The name of the model that answers ("Gemini Nano"); null when none can now. */
    fun answeringModel(): Flow<String?> = router.providers().map { statuses ->
        statuses.firstOrNull { AiTask.SUBSTITUTES in it.provider.tasks && it.availability == AiAvailability.Available }?.provider?.name
    }.distinctUntilChanged()

    /**
     * Substitutes for [missing], written on [recipe]'s line as [amount] [unit] (null amount: to
     * taste; null unit: a plain count), checked against [snapshot]. An empty list when none survive.
     */
    suspend fun suggest(
        snapshot: KitchenSnapshot,
        recipe: Recipe,
        missing: Ingredient,
        amount: Double?,
        unit: String?,
    ): AiResult<List<AiSuggestion>> {
        val inStock = inStock(snapshot).filter { it.id != missing.id }
        val request = SubstituteRequest(
            missing = IngredientAmount(missing.name, amount, unit?.takeIf { it.isNotBlank() }),
            recipeName = recipe.name,
            dishRole = recipe.type.role,
            inStock = inStock.take(MAX_IN_STOCK).map { it.name },
            maxSuggestions = MAX_SUGGESTIONS,
        )
        return when (val result = router.suggestSubstitutes(request)) {
            is AiResult.Success -> {
                val aliases = catalog.observeAliases().first()
                val entries = inStock.flatMap { ingredient ->
                    listOf(CatalogEntry(ingredient.id, ingredient.name, isAlias = false)) +
                        aliases[ingredient.id].orEmpty().map { CatalogEntry(ingredient.id, it, isAlias = true) }
                }
                val lineUnit = unit?.takeIf { it.isNotBlank() } ?: UnitConverter.PLAIN_COUNT_UNIT
                val checked = result.value
                    .mapNotNull { draft -> check(draft, snapshot, missing, amount, lineUnit, entries) }
                    .distinctBy { suggestion -> suggestion.parts.map { it.ingredient.id }.toSet() }
                    .take(MAX_SUGGESTIONS)
                AiResult.Success(checked)
            }
            is AiResult.Failed -> result
            is AiResult.Unavailable -> result
        }
    }

    private fun check(
        draft: AiSubstituteDraft,
        snapshot: KitchenSnapshot,
        missing: Ingredient,
        lineAmount: Double?,
        lineUnit: String,
        entries: List<CatalogEntry>,
    ): AiSuggestion? {
        // Without "for", a ratio is per 1 unit of the line's; parts with their own units are for the line's amount.
        val partsHaveUnits = draft.parts.any { it.unit != null }
        val original = SuggestedAmount(
            ingredient = missing,
            amount = draft.forAmount ?: lineAmount?.takeIf { partsHaveUnits } ?: 1.0,
            unit = draft.forUnit?.takeIf { draft.forAmount != null } ?: lineUnit,
        )
        if (!converts(snapshot, original)) return null
        val parts = draft.parts.map { part ->
            val match = IngredientMatcher.match(part.ingredientName, entries)
            val id = match.bestId?.takeIf { match.confident } ?: return null
            val ingredient = snapshot.ingredient(id)?.takeIf { it.id != missing.id } ?: return null
            SuggestedAmount(ingredient, part.amount, part.unit ?: original.unit).takeIf { converts(snapshot, it) } ?: return null
        }
        return AiSuggestion(original, parts, draft.note?.trim()?.takeIf { it.isNotEmpty() })
    }

    /** Whether [amount] converts to its ingredient's base unit; a level-tracked part is never measured. */
    private fun converts(snapshot: KitchenSnapshot, amount: SuggestedAmount): Boolean {
        if (amount.ingredient.trackingMode == TrackingMode.LEVEL) return amount.unit.isNotBlank()
        val units = snapshot.unitsOf(amount.ingredient.id)
        return UnitConverter.toBase(amount.amount, amount.unit, amount.ingredient, units) is ConversionResult.Converted
    }

    companion object {
        const val MAX_SUGGESTIONS = 3

        /** The most in-stock names sent, to keep the request within the on-device model's window. */
        const val MAX_IN_STOCK = 150

        /**
         * The catalog ingredients in stock, by name: an unexpired batch with some left, or a
         * level-tracked staple above out.
         */
        fun inStock(snapshot: KitchenSnapshot): List<Ingredient> =
            snapshot.ingredients.filter { ingredient ->
                snapshot.batchesOf(ingredient.id).any { batch ->
                    val fresh = batch.useBy?.isBefore(snapshot.today) != true
                    fresh && when (ingredient.trackingMode) {
                        TrackingMode.LEVEL -> batch.level != null && batch.level != Level.OUT
                        else -> (batch.amount ?: 0.0) > 0.0
                    }
                }
            }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }
}

private val RecipeType.role: DishRole
    get() = when (this) {
        RecipeType.MAIN -> DishRole.MAIN
        RecipeType.SIDE -> DishRole.SIDE
        RecipeType.SPICE_RUB, RecipeType.MARINADE -> DishRole.SEASONING
    }
