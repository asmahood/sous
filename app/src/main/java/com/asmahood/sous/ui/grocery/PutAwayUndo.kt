package com.asmahood.sous.ui.grocery

import android.database.sqlite.SQLiteException
import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.R
import com.asmahood.sous.data.grocery.PutAwayRepository
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.ui.components.UndoSnackbarEffect
import com.asmahood.sous.ui.components.UndoableAction
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** Why undoing a put-away changed nothing. */
enum class PutAwayUndoProblem(@StringRes val message: Int) {
    ALREADY_UNDONE(R.string.undo_msg_already_undone),

    /** Something put away has been used, moved or changed since. */
    SUPERSEDED(R.string.put_away_undo_superseded),

    SAVE_FAILED(R.string.undo_msg_failed),
}

/**
 * The Grocery tab's Undo for a put-away just confirmed (#28 AC6): the Put away screen leaves it in
 * [PutAwayUndoStore] as it closes, and [PutAwayUndoEffect] offers it.
 */
@HiltViewModel
class PutAwayUndoViewModel @Inject constructor(
    private val store: PutAwayUndoStore,
    private val putAway: PutAwayRepository,
) : ViewModel() {

    val pending: StateFlow<PendingPutAway?> = store.pending

    private val _problems = Channel<PutAwayUndoProblem>(Channel.BUFFERED)

    /** Why an Undo didn't change anything, for the snackbar. */
    val problems: Flow<PutAwayUndoProblem> = _problems.receiveAsFlow()

    fun onUndo(id: String) {
        val pending = store.take(id) ?: return
        viewModelScope.launch {
            val problem = try {
                when (putAway.undo(pending.receipt)) {
                    UndoResult.Undone -> null
                    UndoResult.NotFound -> PutAwayUndoProblem.ALREADY_UNDONE
                    UndoResult.Superseded -> PutAwayUndoProblem.SUPERSEDED
                }
            } catch (_: SQLiteException) {
                PutAwayUndoProblem.SAVE_FAILED
            }
            problem?.let { _problems.send(it) }
        }
    }

    /** The snackbar for [id] went without Undo. */
    fun onDismissed(id: String) = store.dismiss(id)
}

/**
 * Offers the undo of a put-away just confirmed in [snackbarHostState], the Grocery tab's, with a
 * summary ("Put away 5 items, cleared 2 from the list"); a failed undo says why there.
 */
@Composable
fun PutAwayUndoEffect(snackbarHostState: SnackbarHostState, viewModel: PutAwayUndoViewModel = hiltViewModel()) {
    val pending by viewModel.pending.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val action = remember(pending) {
        pending?.let { UndoableAction(putAwaySummary(resources, it.stored, it.cleared), it.id) }
    }
    UndoSnackbarEffect(
        action = action,
        snackbarHostState = snackbarHostState,
        onUndo = viewModel::onUndo,
        onDismissed = { action?.let { viewModel.onDismissed(it.actionId) } },
    )
    // Leaving the Grocery tab while the snackbar shows drops the offer, so it doesn't come back later.
    DisposableEffect(action) {
        onDispose { action?.let { viewModel.onDismissed(it.actionId) } }
    }
    LaunchedEffect(viewModel) {
        viewModel.problems.collect { snackbarHostState.showSnackbar(resources.getString(it.message)) }
    }
}

/** "Put away 5 items", "Put away 5 items, cleared 2 from the list" or "Cleared 2 items from the list". */
internal fun putAwaySummary(resources: android.content.res.Resources, stored: Int, cleared: Int): String = when {
    stored == 0 -> resources.getQuantityString(R.plurals.put_away_summary_cleared_only, cleared, cleared)
    cleared == 0 -> resources.getQuantityString(R.plurals.put_away_summary, stored, stored)
    else -> resources.getString(
        R.string.put_away_summary_both,
        resources.getQuantityString(R.plurals.put_away_summary, stored, stored),
        resources.getQuantityString(R.plurals.put_away_summary_cleared, cleared, cleared),
    )
}
