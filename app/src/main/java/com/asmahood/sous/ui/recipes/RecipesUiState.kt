package com.asmahood.sous.ui.recipes

import androidx.annotation.StringRes
import com.asmahood.sous.R
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeType
import java.text.Normalizer
import java.util.Locale

/** What the Recipes tab shows. */
data class RecipesUiState(
    /** False until the recipe list has loaded. */
    val isLoaded: Boolean = false,
    /** The search box's text. */
    val query: String = "",
    /** False when nothing is saved: the empty state shows and the search box is hidden. */
    val hasRecipes: Boolean = false,
    /** The recipes whose name matches [query], by name. */
    val recipes: List<RecipeRow> = emptyList(),
)

/** One recipe card. The kitchen-state parts are empty until it knows the recipe. */
data class RecipeRow(
    val id: Long,
    val name: String,
    val type: RecipeType,
    val photoPath: String? = null,
    /** Cuisine names, alphabetical. */
    val cuisines: List<String> = emptyList(),
    /** Prep plus cook; null when neither is set. */
    val totalMinutes: Int? = null,
    /** Null until the kitchen state has matched the recipe. */
    val bucket: Bucket? = null,
    /** The most recent rated cook's rating; null if never rated. */
    val latestRating: Rating? = null,
)

/**
 * The Recipes tab for [summaries] (already in name order), filled in from [kitchen] and [cuisines],
 * narrowed to names matching [query].
 */
internal fun toRecipesUiState(
    summaries: List<RecipeSummary>,
    kitchen: KitchenState?,
    cuisines: List<Cuisine>,
    query: String,
): RecipesUiState {
    val cuisineNames = cuisines.associate { it.id to it.name }
    val needle = foldForSearch(query.trim())
    val rows = summaries
        .filter { needle.isEmpty() || foldForSearch(it.name).contains(needle) }
        .map { it.toRow(kitchen, cuisineNames) }
    return RecipesUiState(isLoaded = true, query = query, hasRecipes = summaries.isNotEmpty(), recipes = rows)
}

private fun RecipeSummary.toRow(kitchen: KitchenState?, cuisineNames: Map<Long, String>): RecipeRow {
    val snapshot = kitchen?.snapshot
    val recipe = snapshot?.recipe(id) ?: return RecipeRow(id = id, name = name, type = type)
    val total = if (recipe.prepMinutes == null && recipe.cookMinutes == null) {
        null
    } else {
        (recipe.prepMinutes ?: 0) + (recipe.cookMinutes ?: 0)
    }
    return RecipeRow(
        id = id,
        name = name,
        type = type,
        photoPath = recipe.photoPath,
        cuisines = snapshot.cuisinesOf(id).mapNotNull { cuisineNames[it] }.sortedWith(String.CASE_INSENSITIVE_ORDER),
        totalMinutes = total,
        bucket = kitchen.matches[id]?.bucket,
        latestRating = snapshot.historyOf(id).latestRating,
    )
}

private val COMBINING_MARKS = Regex("\\p{Mn}+")

/** [text] lowercased without accents, so "Crème" and "creme" compare equal. */
internal fun foldForSearch(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(COMBINING_MARKS, "").lowercase(Locale.ROOT)

/** The type's display name ("Spice rub"). */
@get:StringRes
internal val RecipeType.label: Int
    get() = when (this) {
        RecipeType.MAIN -> R.string.recipe_type_main
        RecipeType.SIDE -> R.string.recipe_type_side
        RecipeType.SPICE_RUB -> R.string.recipe_type_spice_rub
        RecipeType.MARINADE -> R.string.recipe_type_marinade
    }

/** The rating's display name ("Loved it"). */
@get:StringRes
internal val Rating.ratingLabel: Int
    get() = when (this) {
        Rating.UP -> R.string.rating_up
        Rating.MEH -> R.string.rating_meh
        Rating.DOWN -> R.string.rating_down
    }
