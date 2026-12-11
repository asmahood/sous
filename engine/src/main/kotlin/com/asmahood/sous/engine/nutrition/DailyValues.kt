package com.asmahood.sous.engine.nutrition

import com.asmahood.sous.engine.model.Nutrient

/**
 * Health Canada's Daily Values for the Nutrition Facts table, used for % DV.
 * Calories, cholesterol, carbohydrate and protein have no Daily Value and are
 * shown as amounts only.
 */
object DailyValues {

    /** Daily Value per nutrient, in [Nutrient.unit]. */
    private val values: Map<Nutrient, Double> = mapOf(
        Nutrient.FAT to 75.0,
        Nutrient.SAT_TRANS_FAT to 20.0,
        Nutrient.SODIUM to 2_300.0,
        Nutrient.FIBRE to 28.0,
        Nutrient.SUGARS to 100.0,
        Nutrient.POTASSIUM to 3_400.0,
        Nutrient.CALCIUM to 1_300.0,
        Nutrient.IRON to 18.0,
    )

    /** The Daily Value of [nutrient] in [Nutrient.unit], or null if it has none. */
    fun of(nutrient: Nutrient): Double? = values[nutrient]

    /**
     * [amount] (in [Nutrient.unit]) as a percentage of [nutrient]'s Daily
     * Value, unrounded, or null if the nutrient has no Daily Value.
     */
    fun percentDv(nutrient: Nutrient, amount: Double): Double? =
        of(nutrient)?.let { amount / it * 100 }
}
