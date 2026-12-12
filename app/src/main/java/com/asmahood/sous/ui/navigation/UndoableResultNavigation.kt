package com.asmahood.sous.ui.navigation

import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import com.asmahood.sous.ui.components.UndoableAction

// A screen that closes because its change removed what it showed (Used all on an item) hands the
// change's undo to the screen it returns to, which offers it in its own snackbar.

private const val UNDOABLE_RESULT_KEY = "undoable_result"
private const val KEY_MESSAGE = "message"
private const val KEY_ACTION_ID = "action_id"

/** Closes the current screen and hands [action] to the one under it. */
fun NavController.returnUndoable(action: UndoableAction) {
    if (popBackStack()) {
        currentBackStackEntry?.putUndoable(action)
    }
}

/** Hands [action] to this destination, for its [UndoableResultEffect]. */
fun NavBackStackEntry.putUndoable(action: UndoableAction) {
    savedStateHandle[UNDOABLE_RESULT_KEY] = action.toBundle()
}

/** [UndoableAction] as the bundle stored in the destination's saved state; both values are strings. */
internal fun UndoableAction.toBundle(): Bundle = Bundle().apply {
    putString(KEY_MESSAGE, message)
    putString(KEY_ACTION_ID, actionId)
}

/** The [UndoableAction] in a bundle from [toBundle], or null if either value is missing. */
internal fun Bundle.toUndoableAction(): UndoableAction? {
    val message = getString(KEY_MESSAGE) ?: return null
    val actionId = getString(KEY_ACTION_ID) ?: return null
    return UndoableAction(message, actionId)
}

/**
 * Calls [onResult] with the undoable change returned to this destination, once: the result is
 * cleared as it is delivered, so recomposition or rotation doesn't repeat it.
 */
@Composable
fun NavBackStackEntry.UndoableResultEffect(onResult: (UndoableAction) -> Unit) {
    val handle = savedStateHandle
    val bundle by handle.getStateFlow<Bundle?>(UNDOABLE_RESULT_KEY, null).collectAsStateWithLifecycle()
    val currentOnResult by rememberUpdatedState(onResult)
    LaunchedEffect(bundle) {
        val result = bundle ?: return@LaunchedEffect
        handle.remove<Bundle>(UNDOABLE_RESULT_KEY)
        val action = result.toUndoableAction() ?: return@LaunchedEffect
        currentOnResult(action)
    }
}
