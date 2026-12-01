package com.asmahood.sous.engine.model

/**
 * The single unit an ingredient's exact amounts are stored in. Other units
 * (kg, cup, clove) are converted to it.
 */
enum class BaseUnit {
    GRAM,
    MILLILITRE,

    /** A count of the ingredient's own unit, named by `eachUnitName` (egg, bulb). */
    EACH,
}
