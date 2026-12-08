package com.asmahood.sous.ui.recipes

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Tag
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

/**
 * The Recipes tab (#11): every saved recipe as a card with its readiness, rating and details from
 * the shared kitchen state, narrowed by a name search and filters and ordered by a sort, all kept in
 * [SavedStateHandle] so they survive process death.
 */
@HiltViewModel
class RecipesViewModel @Inject constructor(
    recipes: RecipeRepository,
    kitchenState: KitchenStateRepository,
    tags: TagRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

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
    }

    private val tagData = combine(
        // Tags only feed the tag filter; don't hold the list back for them.
        tags.observeTags().onStart { emit(emptyList()) },
        tags.observeRecipeTagIds().onStart { emit(emptyMap()) },
    ) { inUse, byRecipe -> TagData(inUse, byRecipe) }

    private val choices = combine(query, filters, sort) { query, filters, sort -> Choices(query, filters, sort) }

    val uiState: StateFlow<RecipesUiState> = combine(
        recipes.observeRecipeSummaries(),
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

    fun onQueryChange(text: String) {
        savedStateHandle[KEY_QUERY] = text
    }

    fun onSortChange(sort: RecipeSort) {
        savedStateHandle[KEY_SORT] = sort.name
    }

    /** Replaces every filter with [filters]; [RecipeFilters] with nothing set clears them all. */
    fun onFiltersChange(filters: RecipeFilters) {
        savedStateHandle[KEY_TYPES] = filters.types.map { it.name }.toTypedArray()
        savedStateHandle[KEY_CUISINES] = filters.cuisineIds.toLongArray()
        savedStateHandle[KEY_PROTEINS] = filters.proteins.map { it.name }.toTypedArray()
        savedStateHandle[KEY_TAGS] = filters.tagIds.toLongArray()
        savedStateHandle[KEY_MAX_MINUTES] = filters.maxMinutes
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
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
