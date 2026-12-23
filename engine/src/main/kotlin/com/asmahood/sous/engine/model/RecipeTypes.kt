package com.asmahood.sous.engine.model

/**
 * The one place that says what each [RecipeType] is for (#368):
 * - [PLANNABLE]: mains and sides, the only types plan slots, Plan my week, Compose a meal and
 *   Today's dinner suggestions take;
 * - [SeasoningRules.SEASONING_TYPES]: rubs, marinades, glazes, dressings and sauces, which season a main
 *   or side;
 * - [OFF_PLAN]: snacks and desserts, made on their own and never planned.
 */
object RecipeTypes {

    /** The types a meal is planned around: mains and sides. */
    val PLANNABLE: Set<RecipeType> = setOf(RecipeType.MAIN, RecipeType.SIDE)

    /** The types made on their own, outside the plan: snacks and desserts. */
    val OFF_PLAN: Set<RecipeType> = setOf(RecipeType.SNACK, RecipeType.DESSERT)

    /** Whether a recipe of [type] can be planned (a main or side). */
    fun isPlannable(type: RecipeType): Boolean = type in PLANNABLE

    /** Whether a recipe of [type] is made on its own, outside the plan (a snack or dessert). */
    fun isOffPlan(type: RecipeType): Boolean = type in OFF_PLAN

    /** The role a dish of a recipe of [type] plays in its meal. */
    fun roleOf(type: RecipeType): DishRole = when (type) {
        RecipeType.MAIN -> DishRole.MAIN
        RecipeType.SIDE -> DishRole.SIDE
        RecipeType.SPICE_RUB, RecipeType.MARINADE, RecipeType.GLAZE, RecipeType.DRESSING, RecipeType.SAUCE,
        -> DishRole.SEASONING
        RecipeType.SNACK -> DishRole.SNACK
        RecipeType.DESSERT -> DishRole.DESSERT
    }

    /** Whether a dish of [role] is a snack or dessert made on its own. */
    fun isOffPlan(role: DishRole): Boolean = role == DishRole.SNACK || role == DishRole.DESSERT
}
