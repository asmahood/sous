package com.asmahood.sous.ui.components

import android.content.res.Configuration
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.asmahood.sous.R
import com.asmahood.sous.ui.theme.SousTheme

/**
 * A saved action a screen can offer to undo: [message] says what it did ("Used all milk") and
 * [actionId] is the id from its result, for `InventoryRepository.undo`.
 */
data class UndoableAction(val message: String, val actionId: String)

/**
 * Shows [action] in [snackbarHostState] (the screen's `Scaffold` snackbar host) with an **Undo**
 * button, until the user taps it, it times out or is swiped away, or [action] changes. Only the
 * latest action is ever offered: a new [action] (or null) replaces the snackbar at once.
 *
 * Tapping Undo calls [onUndo] with the action id. Once the snackbar has gone by itself or by
 * Undo, [onDismissed] is called so the screen can clear [action]; it isn't called when a newer
 * action replaced it.
 */
@Composable
fun UndoSnackbarEffect(
    action: UndoableAction?,
    snackbarHostState: SnackbarHostState,
    onUndo: (actionId: String) -> Unit,
    onDismissed: () -> Unit,
) {
    val undoLabel = stringResource(R.string.action_undo)
    val currentOnUndo by rememberUpdatedState(onUndo)
    val currentOnDismissed by rememberUpdatedState(onDismissed)
    LaunchedEffect(action) {
        if (action == null) return@LaunchedEffect
        // Cancelled (a newer action) dismisses it without either callback.
        val result = snackbarHostState.showSnackbar(
            message = action.message,
            actionLabel = undoLabel,
            duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) currentOnUndo(action.actionId)
        currentOnDismissed()
    }
}

@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Light", uiMode = Configuration.UI_MODE_NIGHT_NO)
@Composable
private fun UndoSnackbarPreview() {
    SousTheme {
        Snackbar(
            action = {
                TextButton(onClick = {}, colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor)) {
                    Text(stringResource(R.string.action_undo))
                }
            },
        ) {
            Text("Used all milk")
        }
    }
}
