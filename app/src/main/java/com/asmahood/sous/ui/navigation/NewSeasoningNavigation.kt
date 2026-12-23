package com.asmahood.sous.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController

// A new seasoning recipe as a navigation result (#388). A dish's recipe form opens
// RecipeForm.newSeasoning(...) from Comes with › New and adds NewSeasoningResultEffect to its
// destination; when the new recipe saves, the dish's form receives its id once and links it.

private const val NEW_SEASONING_RESULT_KEY = "new_seasoning_result"

/** Hands the saved recipe [recipeId] to the form below and returns to it. */
fun NavController.returnNewSeasoning(recipeId: Long) {
    previousBackStackEntry?.savedStateHandle?.set(NEW_SEASONING_RESULT_KEY, recipeId)
    popBackStack()
}

/**
 * Calls [onResult] with the recipe a Comes with › New form returned to this destination, once: the
 * result is cleared as it is delivered, so recomposition or rotation doesn't repeat it.
 */
@Composable
fun NavBackStackEntry.NewSeasoningResultEffect(onResult: (Long) -> Unit) {
    val handle = savedStateHandle
    val recipeId by handle.getStateFlow<Long?>(NEW_SEASONING_RESULT_KEY, null).collectAsStateWithLifecycle()
    val currentOnResult by rememberUpdatedState(onResult)
    LaunchedEffect(recipeId) {
        val id = recipeId ?: return@LaunchedEffect
        handle.remove<Long>(NEW_SEASONING_RESULT_KEY)
        currentOnResult(id)
    }
}
