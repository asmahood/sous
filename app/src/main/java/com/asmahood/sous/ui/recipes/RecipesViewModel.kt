package com.asmahood.sous.ui.recipes

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.tag.TagRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

/**
 * The Recipes tab (#11): every saved recipe as a card with its readiness, rating and details from
 * the shared kitchen state, narrowed by a name search kept in [SavedStateHandle].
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

    val uiState: StateFlow<RecipesUiState> = combine(
        recipes.observeRecipeSummaries(),
        kitchenState.state,
        // Cuisine names only decorate the cards; don't hold the list back for them.
        tags.observeCuisines().onStart { emit(emptyList()) },
        query,
    ) { summaries, kitchen, cuisines, query ->
        toRecipesUiState(summaries, kitchen, cuisines, query)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), RecipesUiState())

    fun onQueryChange(text: String) {
        savedStateHandle[KEY_QUERY] = text
    }

    internal companion object {
        const val KEY_QUERY = "query"
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
