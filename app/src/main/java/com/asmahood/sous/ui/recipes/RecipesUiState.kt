package com.asmahood.sous.ui.recipes

import androidx.annotation.StringRes
import com.asmahood.sous.R
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.engine.model.RecipeType

/** What the Recipes tab shows. */
data class RecipesUiState(
    /** False until the recipe list has loaded. */
    val isLoaded: Boolean = false,
    /** Every saved recipe, by name. */
    val recipes: List<RecipeSummary> = emptyList(),
)

/** The type's display name ("Spice rub"). */
@get:StringRes
internal val RecipeType.label: Int
    get() = when (this) {
        RecipeType.MAIN -> R.string.recipe_type_main
        RecipeType.SIDE -> R.string.recipe_type_side
        RecipeType.SPICE_RUB -> R.string.recipe_type_spice_rub
        RecipeType.MARINADE -> R.string.recipe_type_marinade
    }
