package com.asmahood.sous.ui.recipes

import androidx.annotation.StringRes
import com.asmahood.sous.R
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Tag
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.ui.nutrition.cardBadges
import java.text.Normalizer
import java.util.Locale
import kotlin.math.roundToInt

/** What the Recipes tab shows. */
data class RecipesUiState(
    /**
     * False until the recipe list has loaded, and while ingredients are picked, until the
     * kitchen state knows which recipes use them.
     */
    val isLoaded: Boolean = false,
    /** The search box's text. */
    val query: String = "",
    /** False when nothing is saved: the empty state shows and the search box is hidden. */
    val hasRecipes: Boolean = false,
    /** The recipes whose name matches [query] and that pass [filters], in [sort] order. */
    val recipes: List<RecipeRow> = emptyList(),
    val sort: RecipeSort = RecipeSort.NAME,
    /** The filters in effect: the chosen ones still on offer in [filterOptions]. */
    val filters: RecipeFilters = RecipeFilters(),
    val filterOptions: RecipeFilterOptions = RecipeFilterOptions(),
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
    /** Up to two of the recipe's own nutrition badges, High in first (#66 AC6). */
    val badges: List<NutritionBadge> = emptyList(),
    /**
     * Whole grams of protein per serving, shown on the card while the list is sorted by protein
     * (#368 AC5); null otherwise or without nutrition data.
     */
    val proteinGrams: Int? = null,
)

/** The ingredient picker's search (#12 AC1): the text typed and the catalog's matches, best first. */
data class IngredientSearchState(
    val query: String = "",
    val matches: List<IngredientMatch> = emptyList(),
)

/** A catalog ingredient matching the search, by name or alias. */
data class IngredientMatch(
    val id: Long,
    val name: String,
    /** How many saved recipes use it; null until the kitchen state is known. */
    val recipeCount: Int? = null,
)

/**
 * The Recipes tab for [summaries] (already in name order), filled in from [kitchen], [cuisines],
 * [tags] and [recipeTagIds], narrowed to names matching [query] and to [filters], in [sort] order.
 */
internal fun toRecipesUiState(
    summaries: List<RecipeSummary>,
    kitchen: KitchenState?,
    cuisines: List<Cuisine>,
    tags: List<Tag>,
    recipeTagIds: Map<Long, Set<Long>>,
    query: String,
    filters: RecipeFilters,
    sort: RecipeSort,
): RecipesUiState {
    // Which recipes use an ingredient, and their nutrition badges, come from the kitchen state;
    // don't show a wrong list.
    if ((filters.ingredientIds.isNotEmpty() || filters.nutrition.isSet) && kitchen == null) {
        return RecipesUiState(query = query, sort = sort, filters = filters)
    }
    val cuisineNames = cuisines.associate { it.id to it.name }
    val entries = summaries.map { summary ->
        val facts = summary.facts(kitchen, recipeTagIds[summary.id].orEmpty())
        Entry(summary, facts)
    }
    val options = filterOptions(entries.map { it.facts }, cuisines, tags, kitchen, filters.ingredientIds)
    val effective = options.keepOffered(filters)
    // What the list is filtered or sorted by shows first on the cards (#368): High in protein.
    val prefer = effective.nutrition.highIn + listOfNotNull(NutritionBadge.HIGH_PROTEIN.takeIf { sort == RecipeSort.PROTEIN })
    val needle = foldForSearch(query.trim())
    val shown = entries.filter {
        (needle.isEmpty() || foldForSearch(it.summary.name).contains(needle)) && effective.matches(it.facts)
    }
    val sorted = sort.comparator()?.let { order -> shown.sortedWith(compareBy(order) { it.facts }) } ?: shown
    return RecipesUiState(
        isLoaded = true,
        query = query,
        hasRecipes = summaries.isNotEmpty(),
        recipes = sorted.map { it.summary.toRow(kitchen, it.facts, cuisineNames, showProtein = sort == RecipeSort.PROTEIN, prefer = prefer) },
        sort = sort,
        filters = effective,
        filterOptions = options,
    )
}

private class Entry(val summary: RecipeSummary, val facts: RecipeFacts)

private fun filterOptions(
    facts: List<RecipeFacts>,
    cuisines: List<Cuisine>,
    tags: List<Tag>,
    kitchen: KitchenState?,
    pickedIngredients: Set<Long>,
): RecipeFilterOptions {
    val usedCuisines = facts.flatMapTo(HashSet()) { it.cuisineIds }
    val usedTags = facts.flatMapTo(HashSet()) { it.tagIds }
    val usedProteins = facts.mapNotNullTo(HashSet()) { it.protein }
    return RecipeFilterOptions(
        ingredientNames = kitchen?.snapshot?.let { snapshot ->
            pickedIngredients.mapNotNull { id -> snapshot.ingredient(id)?.let { id to it.name } }.toMap()
        },
        cuisines = cuisines.filter { it.id in usedCuisines }.map { NamedOption(it.id, it.name) }.sortedByName(),
        proteins = Protein.entries.filter { it in usedProteins },
        tags = tags.filter { it.id in usedTags }.map { NamedOption(it.id, it.name) }.sortedByName(),
    )
}

private fun List<NamedOption>.sortedByName() = sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

private fun RecipeSummary.facts(kitchen: KitchenState?, tagIds: Set<Long>): RecipeFacts {
    val snapshot = kitchen?.snapshot
    val recipe = snapshot?.recipe(id) ?: return RecipeFacts(type = type, tagIds = tagIds)
    val history = snapshot.historyOf(id)
    val nutrition = snapshot.nutritionOf(id)
    return RecipeFacts(
        type = type,
        ingredientIds = snapshot.linesOf(id).mapTo(HashSet()) { it.line.ingredientId },
        cuisineIds = snapshot.cuisinesOf(id),
        protein = recipe.mainProtein,
        tagIds = tagIds,
        totalMinutes = if (recipe.prepMinutes == null && recipe.cookMinutes == null) {
            null
        } else {
            (recipe.prepMinutes ?: 0) + (recipe.cookMinutes ?: 0)
        },
        bucket = kitchen.matches[id]?.bucket,
        score = kitchen.suggestion(id)?.score?.total,
        latestRating = history.latestRating,
        lastCookedOn = history.lastCookedOn,
        badges = nutrition?.badges.orEmpty(),
        proteinPerServing = nutrition?.perServing?.amount(Nutrient.PROTEIN),
    )
}

private fun RecipeSummary.toRow(
    kitchen: KitchenState?,
    facts: RecipeFacts,
    cuisineNames: Map<Long, String>,
    showProtein: Boolean,
    prefer: Set<NutritionBadge>,
): RecipeRow {
    val recipe = kitchen?.snapshot?.recipe(id) ?: return RecipeRow(id = id, name = name, type = type)
    return RecipeRow(
        id = id,
        name = name,
        type = type,
        photoPath = recipe.photoPath,
        cuisines = facts.cuisineIds.mapNotNull { cuisineNames[it] }.sortedWith(String.CASE_INSENSITIVE_ORDER),
        totalMinutes = facts.totalMinutes,
        bucket = facts.bucket,
        latestRating = facts.latestRating,
        badges = cardBadges(facts.badges, prefer),
        proteinGrams = facts.proteinPerServing?.takeIf { showProtein }?.roundToInt(),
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
        RecipeType.GLAZE -> R.string.recipe_type_glaze
        RecipeType.DRESSING -> R.string.recipe_type_dressing
        RecipeType.SNACK -> R.string.recipe_type_snack
        RecipeType.DESSERT -> R.string.recipe_type_dessert
        RecipeType.SAUCE -> R.string.recipe_type_sauce
    }

/** The rating's display name ("Loved it"). */
@get:StringRes
internal val Rating.ratingLabel: Int
    get() = when (this) {
        Rating.UP -> R.string.rating_up
        Rating.MEH -> R.string.rating_meh
        Rating.DOWN -> R.string.rating_down
    }
