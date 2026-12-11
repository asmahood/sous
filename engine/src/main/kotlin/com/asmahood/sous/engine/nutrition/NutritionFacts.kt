package com.asmahood.sous.engine.nutrition

import com.asmahood.sous.engine.model.Nutrient

/**
 * An [amount] of a nutrient, in [Nutrient.unit]. [complete] is false when the
 * amount covers only part of the dish (some lines couldn't be counted), so the
 * real value may be higher.
 */
data class NutrientValue(val amount: Double, val complete: Boolean = true)

/**
 * Nutrition for one serving or one 100 g. A nutrient missing from [values]
 * isn't reported.
 */
data class NutritionFacts(val values: Map<Nutrient, NutrientValue>) {

    /** The amount of [nutrient], or null if it isn't reported. */
    fun amount(nutrient: Nutrient): Double? = values[nutrient]?.amount

    /** True if [nutrient] is reported and its amount covers the whole dish. */
    fun isComplete(nutrient: Nutrient): Boolean = values[nutrient]?.complete == true

    /** [nutrient]'s % DV, or null if it isn't reported or has no Daily Value. */
    fun percentDv(nutrient: Nutrient): Double? =
        amount(nutrient)?.let { DailyValues.percentDv(nutrient, it) }
}
