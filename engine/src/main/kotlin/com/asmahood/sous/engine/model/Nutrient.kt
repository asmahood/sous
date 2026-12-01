package com.asmahood.sous.engine.model

/** The 12 Nutrition Facts table nutrients (1.2). */
enum class Nutrient(val unit: NutrientUnit) {
    CALORIES(NutrientUnit.KILOCALORIE),
    FAT(NutrientUnit.GRAM),
    SAT_TRANS_FAT(NutrientUnit.GRAM),
    CHOLESTEROL(NutrientUnit.MILLIGRAM),
    SODIUM(NutrientUnit.MILLIGRAM),
    CARBOHYDRATE(NutrientUnit.GRAM),
    FIBRE(NutrientUnit.GRAM),
    SUGARS(NutrientUnit.GRAM),
    PROTEIN(NutrientUnit.GRAM),
    POTASSIUM(NutrientUnit.MILLIGRAM),
    CALCIUM(NutrientUnit.MILLIGRAM),
    IRON(NutrientUnit.MILLIGRAM),
}

/** The unit a [Nutrient] is measured in. */
enum class NutrientUnit {
    KILOCALORIE,
    GRAM,
    MILLIGRAM,
}
