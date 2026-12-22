package com.asmahood.sous.data.cook

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A cook just marked, offered for undo: [title] names what was cooked ("Chili"). [noteFailed] when
 * its note for next time couldn't be saved (#45), which the snackbar says too. [made] when it was a
 * snack or dessert made (#368), which the snackbar words as made rather than cooked.
 */
data class PendingCookUndo(
    val title: String,
    val cooked: MarkCookedResult.Cooked,
    val noteFailed: Boolean = false,
    val made: Boolean = false,
)

/**
 * The last cook marked, held in memory until it is undone or its Undo snackbar goes. The review
 * screen closes as it saves, and [MarkCookedResult.Cooked] can't travel in a saved-state bundle,
 * so the app shell offers the undo from here, over whichever screen opened the review. Lost with
 * the process, like the [CookUndo] it holds.
 */
@Singleton
class CookUndoStore @Inject constructor() {

    private val _pending = MutableStateFlow<PendingCookUndo?>(null)

    val pending: StateFlow<PendingCookUndo?> = _pending.asStateFlow()

    /** Offers [undo], replacing any earlier one. */
    fun offer(undo: PendingCookUndo) {
        _pending.value = undo
    }

    /** Takes the pending undo for the cook under [actionId], once; null if it's no longer pending. */
    fun take(actionId: String): PendingCookUndo? {
        val current = _pending.value ?: return null
        if (current.cooked.actionId != actionId) return null
        return if (_pending.compareAndSet(current, null)) current else null
    }

    /** Drops the undo for [actionId] once its snackbar has gone; a newer one is kept. */
    fun dismiss(actionId: String) {
        val current = _pending.value ?: return
        if (current.cooked.actionId == actionId) _pending.compareAndSet(current, null)
    }
}
