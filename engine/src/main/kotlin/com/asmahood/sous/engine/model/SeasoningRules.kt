package com.asmahood.sous.engine.model

/**
 * The one place that says which [Seasoning] applies to which [RecipeType] and what it pairs with
 * (#364 AC1-AC3):
 * - a main is [Seasoning.NONE], [Seasoning.RUBBED] or [Seasoning.MARINATED];
 * - a side is [Seasoning.NONE], [Seasoning.SEASONED], [Seasoning.GLAZED] or [Seasoning.DRESSED];
 * - any other type is [Seasoning.NONE].
 *
 * Rubbed and Seasoned both pair with [RecipeType.SPICE_RUB] recipes, so one blend can serve a
 * steak and carrots; Marinated pairs with [RecipeType.MARINADE], Glazed with [RecipeType.GLAZE]
 * and Dressed with [RecipeType.DRESSING].
 */
object SeasoningRules {

    private val MAIN_CHOICES = listOf(Seasoning.NONE, Seasoning.RUBBED, Seasoning.MARINATED)
    private val SIDE_CHOICES = listOf(Seasoning.NONE, Seasoning.SEASONED, Seasoning.GLAZED, Seasoning.DRESSED)
    private val NO_CHOICES = listOf(Seasoning.NONE)

    /** The recipe types that season a main or side: rubs, marinades, glazes and dressings. */
    val SEASONING_TYPES: Set<RecipeType> =
        setOf(RecipeType.SPICE_RUB, RecipeType.MARINADE, RecipeType.GLAZE, RecipeType.DRESSING)

    /** The seasonings a recipe of [type] can have, in display order, [Seasoning.NONE] first. */
    fun choicesFor(type: RecipeType): List<Seasoning> = when (type) {
        RecipeType.MAIN -> MAIN_CHOICES
        RecipeType.SIDE -> SIDE_CHOICES
        RecipeType.SPICE_RUB, RecipeType.MARINADE, RecipeType.GLAZE, RecipeType.DRESSING,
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
    }

    /** Whether [type] seasons a main or side (a rub, marinade, glaze or dressing). */
    fun isSeasoningType(type: RecipeType): Boolean = type in SEASONING_TYPES
}
