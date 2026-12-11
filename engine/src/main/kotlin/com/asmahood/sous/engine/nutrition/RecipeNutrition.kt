package com.asmahood.sous.engine.nutrition

import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.snapshot.RecipeLine

/** Why a recipe line isn't counted in its nutrition. */
enum class UncountedReason {
    /** No amount: "to taste". */
    TO_TASTE,

    /** The ingredient has no nutrition values. */
    NO_NUTRITION,

    /** The amount can't be turned into grams (no gram factor for its unit or ingredient). */
    NO_GRAM_CONVERSION,
}

/** A non-optional [line] left out of a recipe's nutrition, and the [reason]. */
data class UncountedLine(val line: RecipeLine, val reason: UncountedReason)

/**
 * A recipe's nutrition per serving (of the recipe's own servings, never the
 * chosen portions); see [RecipeNutritionCalculator].
 *
 * [perServing] holds all 12 nutrients, summed over the counted lines only. A
 * nutrient's value is complete only when no line is [uncounted] and every
 * counted line's food reports it. A nutrient that no counted line reports has
 * amount 0 and is incomplete: show it as not reported, not as "0 g". A real 0
 * (every line counted and reporting 0) is complete.
 *
 * @property uncounted Non-optional lines not counted, in line order. Any makes the result Incomplete.
 * @property optional Optional lines, in line order: "Optional, not included". They don't make it Incomplete.
 * @property saltToTaste True if a "to taste" line is salt, so sodium leaves out the salt added to taste.
 * @property isMain True for a Main: cautions use the 30% DV rule.
 * @property proteinThresholdGrams The "High in protein" threshold, at least 1.
 */
data class RecipeNutrition(
    val perServing: NutritionFacts,
    val uncounted: List<UncountedLine>,
    val optional: List<RecipeLine>,
    val saltToTaste: Boolean,
    val isMain: Boolean,
    val proteinThresholdGrams: Int,
) {

    /** True if some lines aren't counted: "Incomplete — N ingredients not counted". */
    val isIncomplete: Boolean get() = uncounted.isNotEmpty()

    /**
     * Badges from the counted part only, High in first; uncounted lines can
     * only add nutrients, so a badge shown is always true.
     */
    val badges: List<NutritionBadge>
        get() = NutritionBadges.of(perServing, isMain, proteinThresholdGrams)

    /**
     * This recipe with a paired rub or marinade: its per-serving values added
     * nutrient by nutrient (complete only if both are), its uncounted and
     * optional lines after these, and its salt to taste. Keeps this recipe's
     * [isMain] and [proteinThresholdGrams].
     */
    operator fun plus(seasoning: RecipeNutrition): RecipeNutrition = copy(
        perServing = NutritionFacts(
            Nutrient.entries.associateWith { nutrient ->
                NutrientValue(
                    amount = (perServing.amount(nutrient) ?: 0.0) + (seasoning.perServing.amount(nutrient) ?: 0.0),
                    complete = perServing.isComplete(nutrient) && seasoning.perServing.isComplete(nutrient),
                )
            },
        ),
        uncounted = uncounted + seasoning.uncounted,
        optional = optional + seasoning.optional,
        saltToTaste = saltToTaste || seasoning.saltToTaste,
    )
}
