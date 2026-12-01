package com.asmahood.sous.engine.units

import com.asmahood.sous.engine.model.BaseUnit

/** What a [GlobalUnit] measures. */
enum class Dimension(val baseUnit: BaseUnit) {
    MASS(BaseUnit.GRAM),
    VOLUME(BaseUnit.MILLILITRE),
}

/**
 * Units that convert the same way for every ingredient. [symbol] is the
 * normalised name ([UnitNames.normalise]); one unit is worth [baseFactor]
 * grams or millilitres.
 */
enum class GlobalUnit(val symbol: String, val dimension: Dimension, val baseFactor: Double) {
    MILLIGRAM("mg", Dimension.MASS, 0.001),
    GRAM("g", Dimension.MASS, 1.0),
    KILOGRAM("kg", Dimension.MASS, 1000.0),
    OUNCE("oz", Dimension.MASS, 28.349523125),
    POUND("lb", Dimension.MASS, 453.59237),
    MILLILITRE("ml", Dimension.VOLUME, 1.0),
    LITRE("l", Dimension.VOLUME, 1000.0),
    TEASPOON("tsp", Dimension.VOLUME, 5.0),
    TABLESPOON("tbsp", Dimension.VOLUME, 15.0),

    /** Canadian metric cup. */
    CUP("cup", Dimension.VOLUME, 250.0),
    ;

    companion object {
        private val bySymbol = entries.associateBy { it.symbol }

        /** The global unit with this normalised name, or null. */
        fun of(normalisedUnit: String?): GlobalUnit? = bySymbol[normalisedUnit]
    }
}
