package com.asmahood.sous.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.asmahood.sous.ui.ingredient.NewIngredientResult
import com.asmahood.sous.ui.ingredient.NewIngredientScreen
import com.asmahood.sous.ui.ingredient.NewIngredientViewModel

// New ingredient as a navigation result. A flow that searches ingredients (recipe form, add
// item, grocery list) opens NewIngredient(name = searched text) and adds
// NewIngredientResultEffect to its destination; when the user saves, or picks the existing
// ingredient a duplicate name points to, the caller receives that ingredient's id once and
// selects it.

private const val NEW_INGREDIENT_RESULT_KEY = "new_ingredient_result"

/** Hands [ingredientId] to the screen below New ingredient and returns to it. */
fun NavController.returnNewIngredient(ingredientId: Long) {
    previousBackStackEntry?.savedStateHandle?.set(NEW_INGREDIENT_RESULT_KEY, ingredientId)
    popBackStack()
}

/**
 * Calls [onResult] with the ingredient New ingredient returned to this destination, once: the
 * result is cleared as it is delivered, so recomposition or rotation doesn't repeat it.
 */
@Composable
fun NavBackStackEntry.NewIngredientResultEffect(onResult: (Long) -> Unit) {
    val handle = savedStateHandle
    val ingredientId by handle.getStateFlow<Long?>(NEW_INGREDIENT_RESULT_KEY, null).collectAsStateWithLifecycle()
    val currentOnResult by rememberUpdatedState(onResult)
    LaunchedEffect(ingredientId) {
        val id = ingredientId ?: return@LaunchedEffect
        handle.remove<Long>(NEW_INGREDIENT_RESULT_KEY)
        currentOnResult(id)
    }
}

/**
 * The New ingredient destination ([viewModel] is replaceable for tests). Saving returns the new ingredient to the calling screen.
 * Choosing the existing ingredient instead returns it too, except from the catalog, which has
 * nothing to select: that opens the existing ingredient's detail in place of New ingredient.
 */
fun NavGraphBuilder.newIngredientDestination(
    navController: NavController,
    viewModel: @Composable () -> NewIngredientViewModel = { hiltViewModel() },
) {
    composable<NewIngredient> {
        NewIngredientScreen(
            viewModel = viewModel(),
            onClose = dropUnlessResumed { navController.popBackStack() },
            // Called once per result, with the screen resumed.
            onDone = { result ->
                val fromCatalog = navController.previousBackStackEntry?.destination?.hasRoute<Catalog>() == true
                if (result is NewIngredientResult.UseExisting && fromCatalog) {
                    navController.navigate(IngredientDetail(result.ingredientId)) {
                        popUpTo<NewIngredient> { inclusive = true }
                    }
                } else {
                    navController.returnNewIngredient(result.ingredientId)
                }
            },
        )
    }
}
