package com.asmahood.sous.ai

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType

/*
 * What a feature sends to AI. Minimal data: ingredient names and amounts, recipe text and the
 * user's constraints only; no ids, history, ratings or anything else about the user.
 */

/** An ingredient by name, with an amount when it matters. */
data class IngredientAmount(
    val name: String,
    /** Null for "to taste" or unknown. */
    val amount: Double? = null,
    val unit: String? = null,
)

/** Substitutes for [missing] in [recipeName], chosen from [inStock] only (#50). */
data class SubstituteRequest(
    val missing: IngredientAmount,
    val recipeName: String,
    val dishRole: DishRole,
    /** Names of the catalog ingredients in stock. */
    val inStock: List<String>,
    /** At most this many suggestions. */
    val maxSuggestions: Int = 3,
)

/** Rub or marinade ideas for a base recipe (#51). */
data class RubRequest(
    val protein: Protein?,
    val baseCuisine: String?,
    /** A cuisine the user chose for the ideas, if any. */
    val chosenCuisine: String?,
    /** Names of the spices and staples in stock. */
    val inStock: List<String>,
    /** Rubs and marinades the user already has, so ideas don't repeat them. */
    val avoidNames: List<String>,
    /** Which kind to suggest: [RecipeType.SPICE_RUB] or [RecipeType.MARINADE]. */
    val type: RecipeType = RecipeType.SPICE_RUB,
    /** The portions the amounts are for; null when not said. */
    val portions: Int? = null,
) {
    init {
        require(type == RecipeType.SPICE_RUB || type == RecipeType.MARINADE) { "type must be a rub or marinade, was $type" }
    }
}

/** Of [drafts], the kind asked for only (untyped counts as it), without the ones the user already has. */
internal fun RubRequest.keepAsked(drafts: List<AiRecipeDraft>): List<AiRecipeDraft> {
    val avoid = avoidNames.map { it.trim().lowercase() }.toSet()
    return drafts
        .map { if (it.type == null) it.copy(type = type) else it }
        .filter { it.type == type }
        .filterNot { it.name.trim().lowercase() in avoid }
}

/** A kitchen item by name, flagged when it should be used soon. */
data class InventoryLine(
    val name: String,
    val amount: Double? = null,
    val unit: String? = null,
    val useSoon: Boolean = false,
)

/** New recipe ideas from the kitchen and the user's constraints (#49). */
data class RecipeIdeasRequest(
    val type: RecipeType,
    val cuisine: String?,
    val maxMinutes: Int?,
    val portions: Int,
    val mustUse: List<String>,
    val inventory: List<InventoryLine>,
    /** Recipes the user already has, so ideas don't repeat them. */
    val avoidNames: List<String>,
)

/** A recipe read from photos of its pages (#17). */
class PhotoExtractRequest(
    /** JPEG bytes of each page, in order, already downscaled. */
    val pages: List<ByteArray>,
)
