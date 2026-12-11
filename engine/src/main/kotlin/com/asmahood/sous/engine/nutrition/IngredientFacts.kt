package com.asmahood.sous.engine.nutrition

import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.Nutrient

/**
 * An ingredient's nutrition facts per 100 g and per typical serving. Without a
 * typical serving size the ingredient has per 100 g facts only and no badges.
 */
object IngredientFacts {

    /** Facts per 100 g: the nutrients [nutrition] reports. */
    fun per100g(nutrition: IngredientNutrition): NutritionFacts = scaled(nutrition, 1.0)

    /**
     * Facts per typical serving ([IngredientNutrition.servingGrams]), or null
     * if the ingredient has no typical serving (a serving of 0 g or less
     * counts as none).
     */
    fun perServing(nutrition: IngredientNutrition): NutritionFacts? =
        nutrition.servingGrams?.takeIf { it > 0 }?.let { scaled(nutrition, it / 100) }

    /**
     * Badges per typical serving, using the 15% rule for cautions; empty if
     * the ingredient has no typical serving.
     */
    fun badges(nutrition: IngredientNutrition, proteinThresholdGrams: Int): List<NutritionBadge> =
        perServing(nutrition)
            ?.let { NutritionBadges.of(it, isMain = false, proteinThresholdGrams = proteinThresholdGrams) }
            .orEmpty()

    private fun scaled(nutrition: IngredientNutrition, factor: Double): NutritionFacts =
        NutritionFacts(
            Nutrient.entries.mapNotNull { nutrient ->
                nutrition.per100g(nutrient)?.let { nutrient to NutrientValue(it * factor) }
            }.toMap(),
        )
}
