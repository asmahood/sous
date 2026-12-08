package com.asmahood.sous.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.navigation.toRoute
import com.asmahood.sous.ui.bulkadd.BulkAddReviewScreen
import com.asmahood.sous.ui.bulkadd.BulkAddScreen
import com.asmahood.sous.ui.bulkadd.BulkAddViewModel

// Bulk add: a nested graph of browse then review, sharing one BulkAddViewModel scoped to the
// graph, so going back from review keeps the ticks and edits. Its result, how many items it
// added, goes to the screen that opened it (the Kitchen tab), which says so. Opened from the
// first-launch welcome (BulkAdd(firstLaunch = true)), saving hands the count to
// onFirstLaunchSaved instead, which leaves setup for the Kitchen tab.

private const val BULK_ADDED_RESULT_KEY = "bulk_added_result"

/**
 * The bulk add graph. [onFirstLaunchSaved] gets the count saved by a first-launch bulk add.
 * [viewModel] gets the graph's back stack entry to scope the shared view model to (replaceable for
 * tests).
 */
fun NavGraphBuilder.bulkAddGraph(
    navController: NavController,
    onFirstLaunchSaved: (Int) -> Unit,
    viewModel: @Composable (NavBackStackEntry) -> BulkAddViewModel = { hiltViewModel(it) },
) {
    navigation<BulkAdd>(startDestination = BulkAddBrowse) {
        composable<BulkAddBrowse> { entry ->
            val graphEntry = remember(entry) { navController.getBackStackEntry<BulkAdd>() }
            BulkAddScreen(
                viewModel = viewModel(graphEntry),
                onClose = dropUnlessResumed { navController.popBackStack<BulkAdd>(inclusive = true) },
                onReview = dropUnlessResumed { navController.navigate(BulkAddReview) },
            )
        }
        composable<BulkAddReview> { entry ->
            val graphEntry = remember(entry) { navController.getBackStackEntry<BulkAdd>() }
            val firstLaunch = remember(graphEntry) { graphEntry.toRoute<BulkAdd>().firstLaunch }
            BulkAddReviewScreen(
                viewModel = viewModel(graphEntry),
                onBack = dropUnlessResumed { navController.popBackStack() },
                // Back to the Kitchen tab, which lists the new items and says how many.
                onSaved = { count ->
                    if (firstLaunch) onFirstLaunchSaved(count) else navController.returnBulkAdded(count)
                },
            )
        }
    }
}

/** Closes bulk add and hands [count] added items to the screen that opened it. */
fun NavController.returnBulkAdded(count: Int) {
    if (popBackStack<BulkAdd>(inclusive = true)) {
        currentBackStackEntry?.putBulkAdded(count)
    }
}

/** Hands [count] bulk-added items to this destination, for its [BulkAddedResultEffect]. */
fun NavBackStackEntry.putBulkAdded(count: Int) {
    savedStateHandle[BULK_ADDED_RESULT_KEY] = count
}

/**
 * Calls [onResult] with the count Bulk add returned to this destination, once: the result is
 * cleared as it is delivered, so recomposition or rotation doesn't repeat it.
 */
@Composable
fun NavBackStackEntry.BulkAddedResultEffect(onResult: (Int) -> Unit) {
    val handle = savedStateHandle
    val count by handle.getStateFlow<Int?>(BULK_ADDED_RESULT_KEY, null).collectAsStateWithLifecycle()
    val currentOnResult by rememberUpdatedState(onResult)
    LaunchedEffect(count) {
        val added = count ?: return@LaunchedEffect
        handle.remove<Int>(BULK_ADDED_RESULT_KEY)
        currentOnResult(added)
    }
}
