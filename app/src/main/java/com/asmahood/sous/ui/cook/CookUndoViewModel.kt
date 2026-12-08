package com.asmahood.sous.ui.cook

import android.database.sqlite.SQLiteException
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.R
import com.asmahood.sous.data.cook.CookRepository
import com.asmahood.sous.data.cook.CookUndoStore
import com.asmahood.sous.data.cook.PendingCookUndo
import com.asmahood.sous.data.inventory.UndoResult
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** Why undoing a cook changed nothing. */
enum class CookUndoProblem(@StringRes val message: Int) {
    /** The cook is gone or already undone. */
    ALREADY_UNDONE(R.string.undo_msg_already_undone),

    /** Something the cook touched, or its meal, has changed since. */
    SUPERSEDED(R.string.cook_undo_msg_superseded),

    /** The undo couldn't be saved. */
    SAVE_FAILED(R.string.undo_msg_failed),
}

/**
 * The app shell's Undo for a cook just marked (#41 AC11): the review screen leaves the cook in
 * [CookUndoStore] as it closes, and the shell's snackbar offers it over whichever screen is shown.
 */
@HiltViewModel
class CookUndoViewModel @Inject constructor(
    private val store: CookUndoStore,
    private val cookRepository: CookRepository,
) : ViewModel() {

    /** The cook offered for undo; null when there's none. */
    val pending: StateFlow<PendingCookUndo?> = store.pending

    private val _problems = Channel<CookUndoProblem>(Channel.BUFFERED)

    /** Why an Undo didn't change anything, for the snackbar. */
    val problems: Flow<CookUndoProblem> = _problems.receiveAsFlow()

    fun onUndo(actionId: String) {
        val pending = store.take(actionId) ?: return
        viewModelScope.launch {
            val problem = try {
                when (cookRepository.undoCook(pending.cooked)) {
                    UndoResult.Undone -> null
                    UndoResult.NotFound -> CookUndoProblem.ALREADY_UNDONE
                    UndoResult.Superseded -> CookUndoProblem.SUPERSEDED
                }
            } catch (_: SQLiteException) {
                CookUndoProblem.SAVE_FAILED
            }
            problem?.let { _problems.send(it) }
        }
    }

    /** The snackbar for [actionId] went without Undo. */
    fun onDismissed(actionId: String) = store.dismiss(actionId)
}
