package com.asmahood.sous.engine.units

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit

/** The outcome of [UnitConverter.toBase]. */
sealed interface ConversionResult {

    /** [amount] in the ingredient's [baseUnit]. */
    data class Converted(val amount: Double, val baseUnit: BaseUnit) : ConversionResult

    /**
     * No known factor turns [unit] into [baseUnit]. The recipe form asks once
     * ("1 cup ≈ ___ g") and saves the answer as an [IngredientUnit] named
     * [unit], already normalised. A null [unit] is a plain count.
     */
    data class NeedsConversion(val unit: String?, val baseUnit: BaseUnit) : ConversionResult
}

/** Converts an amount in any unit to an ingredient's base unit. */
object UnitConverter {

    /**
     * Converts [amount] [unit] of [ingredient] to its base unit, using
     * [units], the ingredient's own units. Unit names are free-form and
     * normalised with [UnitNames.normalise]; a null or blank [unit] is a
     * plain count.
     *
     * Resolution order:
     * 1. A [GlobalUnit] in the base unit's dimension (kg → g, cup → ml).
     *    For an each base, the ingredient's each unit or a plain count.
     * 2. An ingredient unit with the same name (clove → bulb, cup of flour → g).
     * 3. For a global unit, an ingredient unit that is a global unit of the
     *    same dimension, scaled: ml of flour (a density) also gives tbsp and
     *    L of flour; g of garlic also gives kg and lb. The g or ml unit is
     *    preferred, then the first in [units].
     * 4. Otherwise [ConversionResult.NeedsConversion].
     */
    fun toBase(
        amount: Double,
        unit: String?,
        ingredient: Ingredient,
        units: List<IngredientUnit>,
    ): ConversionResult {
        require(amount.isFinite()) { "amount must be finite, was $amount" }
        require(units.all { it.ingredientId == ingredient.id }) {
            "units must belong to ingredient ${ingredient.id}"
        }
        val key = UnitNames.normalise(unit)
        val factor = factorToBase(key, ingredient, units)
            ?: return ConversionResult.NeedsConversion(key, ingredient.baseUnit)
        return ConversionResult.Converted(amount * factor, ingredient.baseUnit)
    }

    private fun factorToBase(key: String?, ingredient: Ingredient, units: List<IngredientUnit>): Double? {
        val global = GlobalUnit.of(key)
        if (global != null && global.dimension.baseUnit == ingredient.baseUnit) return global.baseFactor
        if (ingredient.baseUnit == BaseUnit.EACH &&
            (key == null || key == UnitNames.normalise(ingredient.eachUnitName))
        ) {
            return 1.0
        }
        if (key == null) return null

        units.firstOrNull { UnitNames.normalise(it.unit) == key }?.let { return it.factor }

        if (global == null) return null
        val bridge = units
            .mapNotNull { u -> GlobalUnit.of(UnitNames.normalise(u.unit))?.let { it to u } }
            .filter { (bridgeUnit, _) -> bridgeUnit.dimension == global.dimension }
            .minByOrNull { (bridgeUnit, _) -> if (bridgeUnit.baseFactor == 1.0) 0 else 1 }
            ?: return null
        val (bridgeUnit, bridgeIngredientUnit) = bridge
        return global.baseFactor / bridgeUnit.baseFactor * bridgeIngredientUnit.factor
    }
}
