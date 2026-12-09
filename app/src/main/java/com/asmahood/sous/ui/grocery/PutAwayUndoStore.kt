package com.asmahood.sous.ui.grocery

import com.asmahood.sous.data.grocery.PutAwayReceipt
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A put-away just confirmed, offered for undo on the Grocery tab: [stored] ingredient rows went into
 * the kitchen and [cleared] plain text items left the list. [id] names it for the snackbar (the
 * receipt has no action id when only text items were put away).
 */
data class PendingPutAway(val id: String, val receipt: PutAwayReceipt, val stored: Int, val cleared: Int)

/**
 * The last put-away confirmed, held in memory until it is undone or its Undo snackbar goes. The
 * Put away screen closes as it saves and [PutAwayReceipt] can't travel in a saved-state bundle, so
 * the Grocery tab offers the undo from here. Lost with the process, like the receipt.
 */
@Singleton
class PutAwayUndoStore @Inject constructor() {

    private val _pending = MutableStateFlow<PendingPutAway?>(null)

    val pending: StateFlow<PendingPutAway?> = _pending.asStateFlow()

    /** Offers [putAway], replacing any earlier one. */
    fun offer(putAway: PendingPutAway) {
        _pending.value = putAway
    }

    /** Takes the pending put-away [id], once; null if it's no longer pending. */
    fun take(id: String): PendingPutAway? {
        val current = _pending.value ?: return null
        if (current.id != id) return null
        return if (_pending.compareAndSet(current, null)) current else null
    }

    /** Drops put-away [id] once its snackbar has gone; a newer one is kept. */
    fun dismiss(id: String) {
        val current = _pending.value ?: return
        if (current.id == id) _pending.compareAndSet(current, null)
    }
}
