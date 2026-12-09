package com.asmahood.sous.ui.recipes

import android.database.sqlite.SQLiteException
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.asmahood.sous.R
import com.asmahood.sous.data.grocery.GroceryAdd
import com.asmahood.sous.data.grocery.GroceryAdds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What adding to the grocery list says in its snackbar. */
sealed interface GroceryAddMessage {
    /** Add missing to list put [count] items for recipe [recipe] on the list. */
    data class Missing(val recipe: String, val count: Int) : GroceryAddMessage

    /** Ingredient [name] went on the list. */
    data class Added(val name: String) : GroceryAddMessage

    /** Ingredient [name] was on the list already, so nothing changed. */
    data class AlreadyOnList(val name: String) : GroceryAddMessage
}

/** A grocery add to show: [message], with Undo when [add] changed anything. [id] tells offers apart. */
data class GroceryAddOffer(val id: Long, val message: GroceryAddMessage, val add: GroceryAdd)

/**
 * A screen's latest add to the grocery list and its Undo, kept by the ViewModel. Only the latest
 * add can be undone, while its snackbar shows; it's held in memory only, so it doesn't outlive the
 * process. [onFailed] is told when the database fails, adding or undoing.
 */
class GroceryAddUndo(
    private val adds: GroceryAdds,
    private val scope: CoroutineScope,
    private val onFailed: suspend () -> Unit,
) {
    /** The add the snackbar shows; null when none. */
    var offer: GroceryAddOffer? by mutableStateOf(null)
        private set

    /** True while an add is being saved; a second tap meanwhile is ignored. */
    var busy: Boolean by mutableStateOf(false)
        private set

    private var nextId = 0L

    /** Runs [action] and offers what it did, worded by [message]. */
    fun add(message: (GroceryAdd) -> GroceryAddMessage, action: suspend () -> GroceryAdd) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val add = action()
                offer = GroceryAddOffer(++nextId, message(add), add)
            } catch (e: SQLiteException) {
                onFailed()
            } finally {
                busy = false
            }
        }
    }

    /** The snackbar's Undo for offer [id]. */
    fun onUndo(id: Long) {
        val undo = offer?.takeIf { it.id == id } ?: return
        offer = null
        scope.launch {
            try {
                adds.undo(undo.add)
            } catch (e: SQLiteException) {
                onFailed()
            }
        }
    }

    /** The snackbar went, by itself or by Undo. */
    fun onDismissed() {
        offer = null
    }
}

/**
 * Shows [offer] in [snackbarHostState]: with **Undo** when it changed the list, plainly when the
 * ingredient was there already. Like [com.asmahood.sous.ui.components.UndoSnackbarEffect], a newer
 * offer replaces it at once, and [onDismissed] is called once it goes by itself or by Undo.
 */
@Composable
fun GroceryAddSnackbarEffect(
    offer: GroceryAddOffer?,
    snackbarHostState: SnackbarHostState,
    onUndo: (id: Long) -> Unit,
    onDismissed: () -> Unit,
) {
    val resources = LocalResources.current
    val undoLabel = stringResource(R.string.action_undo)
    val currentOnUndo by rememberUpdatedState(onUndo)
    val currentOnDismissed by rememberUpdatedState(onDismissed)
    LaunchedEffect(offer) {
        if (offer == null) return@LaunchedEffect
        val text = when (val message = offer.message) {
            is GroceryAddMessage.Missing ->
                resources.getQuantityString(R.plurals.grocery_added_missing, message.count, message.count, message.recipe)
            is GroceryAddMessage.Added -> resources.getString(R.string.grocery_added_ingredient, message.name)
            is GroceryAddMessage.AlreadyOnList -> resources.getString(R.string.grocery_already_on_list, message.name)
        }
        val undoable = offer.add.changedAnything
        val result = snackbarHostState.showSnackbar(
            message = text,
            actionLabel = if (undoable) undoLabel else null,
            withDismissAction = !undoable,
            duration = if (undoable) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) currentOnUndo(offer.id)
        currentOnDismissed()
    }
}
