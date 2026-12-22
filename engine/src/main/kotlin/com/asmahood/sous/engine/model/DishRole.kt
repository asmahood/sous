package com.asmahood.sous.engine.model

/** The part a dish plays in a meal. */
enum class DishRole {
    MAIN,
    SIDE,

    /** A rub, marinade, glaze or dressing applied to a main or side ([MealDish.forDishId]; 1.1). */
    SEASONING,

    /** A snack made on its own: the only dish of its meal (#368). */
    SNACK,

    /** A dessert made on its own: the only dish of its meal (#368). */
    DESSERT,
}
