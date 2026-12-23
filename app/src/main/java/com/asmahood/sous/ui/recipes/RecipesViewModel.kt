package com.asmahood.sous.ui.recipes

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Tag
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

/**
 * The Recipes tab (#11): every saved recipe as a card with its readiness, rating and details from
 * the shared kitchen state, narrowed by a name search and filters (ingredients, #12, and nutrition,
 * #68, included) and ordered by a sort, all kept in [SavedStateHandle] so they survive process death.
 *
 * Opened as [com.asmahood.sous.ui.navigation.RecipesUsing], its `ingredientId` argument is the
 * first pick.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RecipesViewModel @Inject constructor(
    recipes: RecipeRepository,
    kitchenState: KitchenStateRepository,
    tags: TagRepository,
    catalog: CatalogRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    init {
        // Only the first time: later picks, and a restore after process death, win.
        val ingredientId = savedStateHandle.get<Long>(ARG_INGREDIENT_ID)
        if (ingredientId != null && !savedStateHandle.contains(KEY_INGREDIENTS)) {
            savedStateHandle[KEY_INGREDIENTS] = longArrayOf(ingredientId)
        }
    }

    /**
     * The search box's text, straight from [SavedStateHandle] so the field updates synchronously
     * while typing ([uiState] carries it too, a frame later).
     */
    val query: StateFlow<String> = savedStateHandle.getStateFlow(KEY_QUERY, "")

    private val sort: Flow<RecipeSort> = savedStateHandle.getStateFlow(KEY_SORT, RecipeSort.NAME.name)
        .map { name -> RecipeSort.entries.firstOrNull { it.name == name } ?: RecipeSort.NAME }

    /** The filters as chosen, including any no longer on offer ([uiState] drops those). */
    private val filters: Flow<RecipeFilters> = combine(
        savedStateHandle.getStateFlow(KEY_TYPES, emptyArray<String>()),
        savedStateHandle.getStateFlow(KEY_CUISINES, LongArray(0)),
        savedStateHandle.getStateFlow(KEY_PROTEINS, emptyArray<String>()),
        savedStateHandle.getStateFlow(KEY_TAGS, LongArray(0)),
        savedStateHandle.getStateFlow<Int?>(KEY_MAX_MINUTES, null),
    ) { types, cuisineIds, proteins, tagIds, maxMinutes ->
        RecipeFilters(
            types = RecipeType.entries.filterTo(LinkedHashSet()) { it.name in types },
            cuisineIds = cuisineIds.toSet(),
            proteins = Protein.entries.filterTo(LinkedHashSet()) { it.name in proteins },
            tagIds = tagIds.toSet(),
            maxMinutes = maxMinutes,
        )
    }.combine(savedStateHandle.getStateFlow(KEY_INGREDIENTS, LongArray(0))) { filters, ingredientIds ->
        filters.copy(ingredientIds = ingredientIds.toCollection(LinkedHashSet()))
    }.combine(
        combine(
            savedStateHandle.getStateFlow(KEY_NUTRITION_HIGH_IN, emptyArray<String>()),
            savedStateHandle.getStateFlow(KEY_NUTRITION_EXCLUDE, emptyArray<String>()),
            NutritionFilter::fromNames,
        ),
    ) { filters, nutrition -> filters.copy(nutrition = nutrition) }

    private val tagData = combine(
        // Tags only feed the tag filter; don't hold the list back for them.
        tags.observeTags().onStart { emit(emptyList()) },
        tags.observeRecipeTagIds().onStart { emit(emptyMap()) },
    ) { inUse, byRecipe -> TagData(inUse, byRecipe) }

    private val choices = combine(query, filters, sort) { query, filters, sort -> Choices(query, filters, sort) }

    val uiState: StateFlow<RecipesUiState> = combine(
        recipes.observeLibrarySummaries(),
        kitchenState.state,
        // Cuisine names only decorate the cards; don't hold the list back for them.
        tags.observeCuisines().onStart { emit(emptyList()) },
        tagData,
        choices,
    ) { summaries, kitchen, cuisines, tagInfo, choices ->
        toRecipesUiState(
            summaries = summaries,
            kitchen = kitchen,
            cuisines = cuisines,
            tags = tagInfo.inUse,
            recipeTagIds = tagInfo.byRecipe,
            query = choices.query,
            filters = choices.filters,
            sort = choices.sort,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), RecipesUiState())

    /** The ingredient picker's search box, straight from [SavedStateHandle] like [query]. */
    val ingredientQuery: StateFlow<String> = savedStateHandle.getStateFlow(KEY_INGREDIENT_QUERY, "")

    /** How many recipes use each ingredient, by ingredient id; null until the kitchen state is known. */
    private val recipeCounts: Flow<Map<Long, Int>?> = kitchenState.state
        .map { state ->
            state?.snapshot?.recipeIngredients
                ?.groupBy({ it.ingredientId }, { it.recipeId })
                ?.mapValues { (_, recipeIds) -> recipeIds.distinct().size }
        }
        .distinctUntilChanged()

    /** Catalog ingredients matching [ingredientQuery] by name or alias, each with how many recipes use it. */
    val ingredientSearch: StateFlow<IngredientSearchState> = ingredientQuery
        .flatMapLatest { text ->
            val matches = if (text.isBlank()) flowOf(emptyList()) else catalog.search(text.trim())
            combine(matches, recipeCounts) { ingredients, counts ->
                IngredientSearchState(
                    query = text,
                    matches = ingredients.map { IngredientMatch(it.id, it.name, counts?.let { c -> c[it.id] ?: 0 }) },
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), IngredientSearchState())

    fun onIngredientQueryChange(text: String) {
        savedStateHandle[KEY_INGREDIENT_QUERY] = text
    }

    fun onQueryChange(text: String) {
        savedStateHandle[KEY_QUERY] = text
    }

    fun onSortChange(sort: RecipeSort) {
        savedStateHandle[KEY_SORT] = sort.name
    }

    /** Replaces every filter with [filters]; [RecipeFilters] with nothing set clears them all. */
    fun onFiltersChange(filters: RecipeFilters) {
        savedStateHandle[KEY_INGREDIENTS] = filters.ingredientIds.toLongArray()
        savedStateHandle[KEY_TYPES] = filters.types.map { it.name }.toTypedArray()
        savedStateHandle[KEY_CUISINES] = filters.cuisineIds.toLongArray()
        savedStateHandle[KEY_PROTEINS] = filters.proteins.map { it.name }.toTypedArray()
        savedStateHandle[KEY_TAGS] = filters.tagIds.toLongArray()
        savedStateHandle[KEY_MAX_MINUTES] = filters.maxMinutes
        savedStateHandle[KEY_NUTRITION_HIGH_IN] = filters.nutrition.highIn.map { it.name }.toTypedArray()
        savedStateHandle[KEY_NUTRITION_EXCLUDE] = filters.nutrition.exclude.map { it.name }.toTypedArray()
    }

    private class TagData(val inUse: List<Tag>, val byRecipe: Map<Long, Set<Long>>)

    private class Choices(val query: String, val filters: RecipeFilters, val sort: RecipeSort)

    internal companion object {
        const val KEY_QUERY = "query"
        const val KEY_SORT = "sort"
        const val KEY_TYPES = "filter_types"
        const val KEY_CUISINES = "filter_cuisines"
        const val KEY_PROTEINS = "filter_proteins"
        const val KEY_TAGS = "filter_tags"
        const val KEY_MAX_MINUTES = "filter_max_minutes"
        const val KEY_INGREDIENTS = "filter_ingredients"
        const val KEY_NUTRITION_HIGH_IN = "filter_nutrition_high_in"
        const val KEY_NUTRITION_EXCLUDE = "filter_nutrition_exclude"
        const val KEY_INGREDIENT_QUERY = "ingredient_query"

        /** [com.asmahood.sous.ui.navigation.RecipesUsing]'s argument. */
        const val ARG_INGREDIENT_ID = "ingredientId"
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
