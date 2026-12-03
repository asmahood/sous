package com.asmahood.sous.ui.recipes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.recipe.RecipeRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Lists saved recipes on the Recipes tab. */
@HiltViewModel
class RecipesViewModel @Inject constructor(
    repository: RecipeRepository,
) : ViewModel() {

    val uiState: StateFlow<RecipesUiState> = repository.observeRecipeSummaries()
        .map { summaries -> RecipesUiState(isLoaded = true, recipes = summaries.map { it.toRow() }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), RecipesUiState())

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
