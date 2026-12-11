package com.asmahood.sous.engine.nutrition

import com.asmahood.sous.engine.model.Nutrient

/**
 * The badge rules, per serving:
 * - High in fibre, iron or calcium at 15% DV or more (Health Canada's "a lot").
 * - High in protein at [of]'s protein threshold in grams or more. Canada has
 *   no Daily Value for protein.
 * - ⚠ High in sodium, sugars or saturated fat at 15% DV or more, or 30% DV or
 *   more for a Main (Canada's front-of-package rule). Ingredients always use
 *   15%.
 *
 * An incomplete amount still earns a badge: uncounted lines can only add
 * nutrients, so a badge shown is always true. A nutrient that isn't reported
 * earns none.
 */
object NutritionBadges {

    /** % DV for High in, and for cautions outside Mains. */
    const val HIGH_PERCENT_DV = 15.0

    /** % DV for cautions on a Main. */
    const val MAIN_CAUTION_PERCENT_DV = 30.0

    /** Slack for floating-point error, so an amount summed to exactly a threshold meets it. */
    private const val EPSILON = 1e-9

    /**
     * The badges [facts] earn, in [NutritionBadge] declaration order (High in
     * first), uncapped: cards show up to two, so they take the first two.
     * [isMain] is true for a Main recipe; pass false for other recipes and for
     * ingredients. [proteinThresholdGrams] must be at least 1.
     */
    fun of(facts: NutritionFacts, isMain: Boolean, proteinThresholdGrams: Int): List<NutritionBadge> {
        require(proteinThresholdGrams >= 1) { "proteinThresholdGrams must be at least 1, was $proteinThresholdGrams" }
        return NutritionBadge.entries.filter { badge ->
            when {
                badge.nutrient == Nutrient.PROTEIN ->
                    facts.amount(Nutrient.PROTEIN)?.let { it >= proteinThresholdGrams - EPSILON } == true
                else -> {
                    val threshold = if (badge.kind == BadgeKind.CAUTION && isMain) {
                        MAIN_CAUTION_PERCENT_DV
                    } else {
                        HIGH_PERCENT_DV
                    }
                    facts.percentDv(badge.nutrient)?.let { it >= threshold - EPSILON } == true
                }
            }
        }
    }
}
