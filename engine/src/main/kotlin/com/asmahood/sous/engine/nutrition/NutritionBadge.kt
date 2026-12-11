package com.asmahood.sous.engine.nutrition

import com.asmahood.sous.engine.model.Nutrient

/** Whether a [NutritionBadge] is good news or a caution. */
enum class BadgeKind {
    /** "High in…": a nutrient worth getting more of. */
    HIGH_IN,

    /** ⚠ "High in…": a nutrient to go easy on. */
    CAUTION,
}

/**
 * A badge a recipe or ingredient can earn per serving; see [NutritionBadges]
 * for the rules. "High in" badges are declared first, so declaration order is
 * display order ("up to two, High in first").
 */
enum class NutritionBadge(val nutrient: Nutrient, val kind: BadgeKind) {
    HIGH_FIBRE(Nutrient.FIBRE, BadgeKind.HIGH_IN),
    HIGH_IRON(Nutrient.IRON, BadgeKind.HIGH_IN),
    HIGH_CALCIUM(Nutrient.CALCIUM, BadgeKind.HIGH_IN),
    HIGH_PROTEIN(Nutrient.PROTEIN, BadgeKind.HIGH_IN),
    CAUTION_SODIUM(Nutrient.SODIUM, BadgeKind.CAUTION),
    CAUTION_SUGARS(Nutrient.SUGARS, BadgeKind.CAUTION),

    /**
     * Uses saturated plus trans fat, the only figure the Canadian Nutrient File
     * data gives. Health Canada's front-of-package rule uses saturated fat
     * alone against the same 20 g Daily Value, so this can show slightly sooner.
     */
    CAUTION_SAT_FAT(Nutrient.SAT_TRANS_FAT, BadgeKind.CAUTION),
}
