package com.asmahood.sous.ai

import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType

/*
 * What AI gives back: drafts, never saved as they are. The app checks each one with its own
 * matching (catalog linker, Matcher) and the user saves it, labelled source AI.
 *
 * Providers ask for these JSON shapes and read them with [AiDraftParser]:
 *
 * Recipes (ideas, rubs and marinades, a recipe from photos):
 * ```
 * {"recipes": [{
 *   "name": "Smoky black bean tacos", "description": "…", "type": "main",
 *   "minutes": 30, "portions": 2,
 *   "ingredients": ["400 g black beans", "1 tsp smoked paprika"],
 *   "steps": ["Warm the beans…", "…"],
 *   "suits": ["chicken", "pork"], "cuisine": "Mexican",
 *   "confidence": {"name": 0.9, "portions": 0.4, "ingredients": [0.9, 0.3]}
 * }]}
 * ```
 * `type` is one of main, side, rub, marinade. `confidence` is optional: 0..1 per field, and for
 * `ingredients` a list parallel to the lines.
 *
 * Substitutes:
 * ```
 * {"substitutes": [{"ingredient": "Greek yogurt", "ratio": 1.0, "note": "less tangy"}]}
 * ```
 * `ratio` is substitute per unit of the original.
 */

/** A recipe drafted by AI. Ingredient lines are text; the app's linker matches them to the catalog. */
data class AiRecipeDraft(
    val name: String,
    val description: String? = null,
    val type: RecipeType? = null,
    /** Total time in minutes. */
    val minutes: Int? = null,
    val portions: Int? = null,
    val ingredientLines: List<String>,
    val steps: List<String> = emptyList(),
    /** For a rub or marinade: the proteins it suits. */
    val suits: Set<Protein> = emptySet(),
    /** A cuisine name; the caller maps it to a catalog cuisine. */
    val cuisine: String? = null,
    /** How sure the model is of each field, 0..1; a field it didn't rate is absent. */
    val confidence: Map<DraftField, Double> = emptyMap(),
    /** How sure the model is of each ingredient line, parallel to [ingredientLines]; null where not rated. */
    val lineConfidence: List<Double?> = ingredientLines.map { null },
)

/** A field of an [AiRecipeDraft] the model can rate its confidence in. */
enum class DraftField(val key: String) {
    NAME("name"),
    DESCRIPTION("description"),
    MINUTES("minutes"),
    PORTIONS("portions"),
    INGREDIENTS("ingredients"),
    STEPS("steps"),
    SUITS("suits"),
    CUISINE("cuisine"),
}

/** A substitute drafted by AI: use [ratio] of [ingredientName] per unit of the missing ingredient. */
data class AiSubstituteDraft(
    val ingredientName: String,
    val ratio: Double,
    /** How it changes the dish ("less tangy"). */
    val note: String? = null,
)
