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

    /** A snack, smoothies included: made on its own, never planned ([RecipeTypes.OFF_PLAN]; #368). */
    SNACK,

    /** A dessert: made on its own, never planned ([RecipeTypes.OFF_PLAN]; #368). */
    DESSERT,

    /** A sauce for a main or side ([Seasoning.SAUCED]; #387). */
    SAUCE,
}
