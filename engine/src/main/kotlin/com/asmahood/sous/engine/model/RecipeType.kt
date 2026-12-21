package com.asmahood.sous.engine.model

/** What kind of dish a recipe makes. */
enum class RecipeType {
    MAIN,
    SIDE,
    SPICE_RUB,
    MARINADE,

    /** A glaze for a side (#364). */
    GLAZE,

    /** A dressing for a side (#364). */
    DRESSING,
}
