package com.asmahood.sous.ai

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning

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

/**
 * What seasons a dish, as AI is asked for it and names it (#51, #367): a main's [RUB] or [MARINADE],
 * or a side's [SEASONING], [GLAZE] or [DRESSING]. [type] is what it saves as: a side's seasoning
 * reuses Spice rub recipes (#364). [word] is how prompts and AI write it.
 */
enum class SeasoningKind(val type: RecipeType, val word: String, val plural: String) {
    RUB(RecipeType.SPICE_RUB, "rub", "spice rubs"),
    MARINADE(RecipeType.MARINADE, "marinade", "marinades"),
    SEASONING(RecipeType.SPICE_RUB, "seasoning", "seasonings"),
    GLAZE(RecipeType.GLAZE, "glaze", "glazes"),
    DRESSING(RecipeType.DRESSING, "dressing", "dressings"),
    ;

    /** Whether this seasons a side (a seasoning, glaze or dressing) rather than a main. */
    val forSide: Boolean get() = this == SEASONING || this == GLAZE || this == DRESSING

    companion object {
        /** The kind a dish seasoned as [seasoning] asks for; null for [Seasoning.NONE] and [Seasoning.SAUCED]. */
        fun of(seasoning: Seasoning): SeasoningKind? = when (seasoning) {
            Seasoning.NONE -> null
            Seasoning.RUBBED -> RUB
            Seasoning.MARINATED -> MARINADE
            Seasoning.SEASONED -> SEASONING
            Seasoning.GLAZED -> GLAZE
            Seasoning.DRESSED -> DRESSING
            // Asking AI for a sauce comes with the new AI flow.
            Seasoning.SAUCED -> null
        }

        /** The kind for a recipe of [type] (a rub is a [RUB]); null for a main, side, snack, dessert or sauce. */
        fun of(type: RecipeType): SeasoningKind? = when (type) {
            RecipeType.SPICE_RUB -> RUB
            RecipeType.MARINADE -> MARINADE
            RecipeType.GLAZE -> GLAZE
            RecipeType.DRESSING -> DRESSING
            RecipeType.MAIN, RecipeType.SIDE, RecipeType.SNACK, RecipeType.DESSERT, RecipeType.SAUCE -> null
        }

        /** The kind AI wrote as [word] ("glaze", "dry rub", "Dressings"); null if it names none. */
        fun fromWord(word: String): SeasoningKind? = when (word.lowercase().replace('_', ' ').trim().removeSuffix("s")) {
            "rub", "spice rub", "dry rub" -> RUB
            "marinade" -> MARINADE
            "seasoning" -> SEASONING
            "glaze" -> GLAZE
            "dressing" -> DRESSING
            else -> null
        }
    }
}

/** Rub, marinade, seasoning, glaze or dressing ideas for a base recipe (#51, #367). */
data class RubRequest(
    val protein: Protein?,
    val baseCuisine: String?,
    /** A cuisine the user chose for the ideas, if any. */
    val chosenCuisine: String?,
    /** Names of the spices and staples in stock. */
    val inStock: List<String>,
    /** The user's recipes of [type] already, so ideas don't repeat them. */
    val avoidNames: List<String>,
    /** Which kind to suggest. */
    val kind: SeasoningKind = SeasoningKind.RUB,
    /** The portions the amounts are for; null when not said. */
    val portions: Int? = null,
) {
    /** The recipe type the ideas save as. */
    val type: RecipeType get() = kind.type
}

/** Of [drafts], the type asked for only (untyped counts as it), without the ones the user already has. */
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
