package com.asmahood.sous.engine.model

import java.time.Instant

/** A recipe. Mains, sides, rubs, marinades, glazes, dressings, sauces, snacks and desserts share this model. */
data class Recipe(
    val id: Long = 0,
    val name: String,
    val type: RecipeType,
    val servings: Int,
    val prepMinutes: Int? = null,
    val cookMinutes: Int? = null,
    val photoPath: String? = null,
    val mainProtein: Protein? = null,
    /** How long leftovers keep in the fridge; null to use the default. */
    val leftoversKeepDays: Int? = null,
    val freezesWell: Boolean = false,
    /** How the main or side is seasoned ([SeasoningRules]; 1.1). */
    val seasoning: Seasoning = Seasoning.NONE,
    /**
     * Marinating window in hours (1.1): how long this [Seasoning.MARINATED] main sits in its
     * marinade (#387). Hours on a [RecipeType.MARINADE] are from before 2.5 and unused.
     */
    val marinateMinHours: Double? = null,
    val marinateMaxHours: Double? = null,
    /**
     * The rub, marinade, glaze, dressing or sauce this main or side comes with ("Comes with",
     * #387), of the type its [seasoning] pairs with ([SeasoningRules.pairedType]); null for none.
     */
    val defaultSeasoningId: Long? = null,
    /** Whether the recipe is in the library or an AI trial (#387). */
    val libraryStatus: LibraryStatus = LibraryStatus.LIBRARY,
    val source: RecipeSource,
    val sourceUrl: String? = null,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    init {
        require(servings > 0) { "servings must be positive, was $servings" }
    }
}

/** One ingredient line of a recipe, linked to a catalog ingredient. */
data class RecipeIngredient(
    val id: Long = 0,
    val recipeId: Long,
    val position: Int,
    /** The line as written or imported ("2 cloves garlic, minced"). */
    val originalText: String,
    val ingredientId: Long,
    /** Null means "to taste". */
    val amount: Double? = null,
    /** Unit of [amount] as written ("g", "cup", "clove"); null for a plain count. */
    val unit: String? = null,
    val prepNote: String? = null,
    val optional: Boolean = false,
) {
    init {
        require(amount != null || unit == null) { "a \"to taste\" line has no unit" }
    }
}

/** One method step of a recipe. */
data class RecipeStep(
    val id: Long = 0,
    val recipeId: Long,
    val position: Int,
    val text: String,
)

data class Cuisine(
    val id: Long = 0,
    val name: String,
    val isSeeded: Boolean = false,
)

data class RecipeCuisine(
    val recipeId: Long,
    val cuisineId: Long,
)

data class Tag(
    val id: Long = 0,
    val name: String,
)

data class RecipeTag(
    val recipeId: Long,
    val tagId: Long,
)

/** A protein a rub, marinade, glaze or dressing suits (1.1). */
data class RecipeSuits(
    val recipeId: Long,
    val protein: Protein,
)

/** The user's note on a recipe, optionally from a particular cook (1.1). */
data class CookNote(
    val id: Long = 0,
    val recipeId: Long,
    val mealId: Long? = null,
    val text: String,
    val createdAt: Instant,
    val updatedAt: Instant,
)
