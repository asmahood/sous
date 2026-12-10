package com.asmahood.sous.ui.navigation

import androidx.compose.runtime.Composable
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.asmahood.sous.ui.grocery.PutAwayScreen
import com.asmahood.sous.ui.grocery.PutAwayViewModel

/**
 * The Put away destination (#28 AC2-AC6), opened from the Grocery tab's In cart section
 * ([viewModel] is replaceable for tests). Confirming returns to the Grocery tab, which offers the
 * undo; the off-list search can add a new ingredient, which comes back here.
 */
fun NavGraphBuilder.putAwayDestination(
    navController: NavController,
    viewModel: @Composable () -> PutAwayViewModel = { hiltViewModel() },
) {
    composable<PutAway> { entry ->
        val putAwayViewModel = viewModel()
        entry.NewIngredientResultEffect(putAwayViewModel::onNewIngredient)
        PutAwayScreen(
            onClose = dropUnlessResumed { navController.popBackStack() },
            // Called once, when the put-away is saved.
            onDone = { navController.popBackStack() },
            onAddNewIngredient = { name ->
                if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    navController.navigate(NewIngredient(name))
                }
            },
            viewModel = putAwayViewModel,
        )
    }
}
