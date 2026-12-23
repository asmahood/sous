package com.asmahood.sous.engine.model

/**
 * How a main or side is seasoned (1.1, #364). Which apply to which recipe type, and which recipe
 * type each pairs with, is [SeasoningRules].
 */
enum class Seasoning {
    NONE,

    /** A main with a rub ([RecipeType.SPICE_RUB]). */
    RUBBED,

    /** A main in a marinade ([RecipeType.MARINADE]). */
    MARINATED,

    /** A side with a seasoning: a [RecipeType.SPICE_RUB] recipe. */
    SEASONED,

    /** A side with a [RecipeType.GLAZE]. */
    GLAZED,

    /** A side with a [RecipeType.DRESSING]. */
    DRESSED,

    /** A main or side with a [RecipeType.SAUCE] (#387). */
    SAUCED,
}
