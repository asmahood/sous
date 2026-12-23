package com.asmahood.sous.engine.model

/**
 * The one place that says which [Seasoning] applies to which [RecipeType] and what it pairs with
 * (#364 AC1-AC3):
 * - a main is [Seasoning.NONE], [Seasoning.RUBBED], [Seasoning.MARINATED] or [Seasoning.SAUCED];
 * - a side is [Seasoning.NONE], [Seasoning.SEASONED], [Seasoning.GLAZED], [Seasoning.DRESSED] or
 *   [Seasoning.SAUCED] (#387);
 * - any other type is [Seasoning.NONE].
 *
 * Rubbed and Seasoned both pair with [RecipeType.SPICE_RUB] recipes, so one blend can serve a
 * steak and carrots; Marinated pairs with [RecipeType.MARINADE], Glazed with [RecipeType.GLAZE]
 * Dressed with [RecipeType.DRESSING] and Sauced (on both) with [RecipeType.SAUCE].
 */
object SeasoningRules {

    private val MAIN_CHOICES = listOf(Seasoning.NONE, Seasoning.RUBBED, Seasoning.MARINATED, Seasoning.SAUCED)
    private val SIDE_CHOICES = listOf(Seasoning.NONE, Seasoning.SEASONED, Seasoning.GLAZED, Seasoning.DRESSED, Seasoning.SAUCED)
    private val NO_CHOICES = listOf(Seasoning.NONE)

    /** The recipe types that season a main or side: rubs, marinades, glazes, dressings and sauces. */
    val SEASONING_TYPES: Set<RecipeType> =
        setOf(RecipeType.SPICE_RUB, RecipeType.MARINADE, RecipeType.GLAZE, RecipeType.DRESSING, RecipeType.SAUCE)

    /** The seasonings a recipe of [type] can have, in display order, [Seasoning.NONE] first. */
    fun choicesFor(type: RecipeType): List<Seasoning> = when (type) {
        RecipeType.MAIN -> MAIN_CHOICES
        RecipeType.SIDE -> SIDE_CHOICES
        RecipeType.SPICE_RUB, RecipeType.MARINADE, RecipeType.GLAZE, RecipeType.DRESSING, RecipeType.SAUCE,
        RecipeType.SNACK, RecipeType.DESSERT,
        -> NO_CHOICES
    }

    /** Whether a recipe of [type] can have [seasoning]. */
    fun allows(type: RecipeType, seasoning: Seasoning): Boolean = seasoning in choicesFor(type)

    /**
     * [seasoning] if a recipe of [type] can have it. Otherwise a rub carries over under the type's
     * name for it (a [Seasoning.RUBBED] side is [Seasoning.SEASONED], a [Seasoning.SEASONED] main
     * [Seasoning.RUBBED]: both pair with [RecipeType.SPICE_RUB]); anything else is
     * [Seasoning.NONE] (a [Seasoning.MARINATED] side, from before sides had their own choices).
     */
    fun normalise(type: RecipeType, seasoning: Seasoning): Seasoning = when {
        allows(type, seasoning) -> seasoning
        type == RecipeType.SIDE && seasoning == Seasoning.RUBBED -> Seasoning.SEASONED
        type == RecipeType.MAIN && seasoning == Seasoning.SEASONED -> Seasoning.RUBBED
        else -> Seasoning.NONE
    }

    /** The recipe type [seasoning] pairs with; null for [Seasoning.NONE]. */
    fun pairedType(seasoning: Seasoning): RecipeType? = when (seasoning) {
        Seasoning.NONE -> null
        Seasoning.RUBBED, Seasoning.SEASONED -> RecipeType.SPICE_RUB
        Seasoning.MARINATED -> RecipeType.MARINADE
        Seasoning.GLAZED -> RecipeType.GLAZE
        Seasoning.DRESSED -> RecipeType.DRESSING
        Seasoning.SAUCED -> RecipeType.SAUCE
    }

    /**
     * The seasoning a recipe of [dishType] has when it comes with a [seasoningType] recipe: the
     * inverse of [pairedType] among its choices (a spice rub makes a main [Seasoning.RUBBED] and a
     * side [Seasoning.SEASONED]). Null when the type can't have one (a glaze on a main).
     */
    fun seasoningWith(dishType: RecipeType, seasoningType: RecipeType): Seasoning? =
        choicesFor(dishType).firstOrNull { it != Seasoning.NONE && pairedType(it) == seasoningType }

    /** Whether [type] seasons a main or side (a rub, marinade, glaze, dressing or sauce). */
    fun isSeasoningType(type: RecipeType): Boolean = type in SEASONING_TYPES
}
