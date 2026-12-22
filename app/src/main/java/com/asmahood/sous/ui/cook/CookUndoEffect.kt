package com.asmahood.sous.ui.cook

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.ui.components.UndoSnackbarEffect
import com.asmahood.sous.ui.components.UndoableAction

/**
 * Offers the undo of a cook just marked in [snackbarHostState], the app shell's, so it shows over
 * whichever screen the review returned to; a failed undo says why there.
 */
@Composable
fun CookUndoEffect(snackbarHostState: SnackbarHostState, viewModel: CookUndoViewModel = hiltViewModel()) {
    val pending by viewModel.pending.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val action = remember(pending) {
        pending?.let {
            val message = when {
                it.made && it.noteFailed -> R.string.cook_undo_msg_made_note_failed
                it.made -> R.string.cook_undo_msg_made
                it.noteFailed -> R.string.cook_undo_msg_note_failed
                else -> R.string.cook_undo_msg
            }
            UndoableAction(resources.getString(message, it.title), it.cooked.actionId)
        }
    }
    UndoSnackbarEffect(
        action = action,
        snackbarHostState = snackbarHostState,
        onUndo = viewModel::onUndo,
        onDismissed = { action?.let { viewModel.onDismissed(it.actionId) } },
    )
    LaunchedEffect(viewModel) {
        viewModel.problems.collect { snackbarHostState.showSnackbar(resources.getString(it.message)) }
    }
}
