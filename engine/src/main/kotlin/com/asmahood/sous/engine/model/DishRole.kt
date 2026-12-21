package com.asmahood.sous.engine.model

/** The part a dish plays in a meal. */
enum class DishRole {
    MAIN,
    SIDE,

    /** A rub, marinade, glaze or dressing applied to a main or side ([MealDish.forDishId]; 1.1). */
    SEASONING,
}
