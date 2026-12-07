package com.asmahood.sous.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController

// Bulk add's result: how many items it added, handed to the screen it returns to (the Kitchen
// tab), which says so.

private const val BULK_ADDED_RESULT_KEY = "bulk_added_result"

/** Hands [count] added items to the screen below Bulk add and returns to it. */
fun NavController.returnBulkAdded(count: Int) {
    previousBackStackEntry?.savedStateHandle?.set(BULK_ADDED_RESULT_KEY, count)
    popBackStack()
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
