package com.asmahood.sous.ui.cook

import android.database.sqlite.SQLiteException
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.R
import com.asmahood.sous.data.cook.TrialSeasoning
import com.asmahood.sous.data.cook.TrialSeasoningStore
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.engine.model.LibraryStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * After cooking with a trial seasoning (#389, design section 6): "Keep <name> in your library?"
 * Keep puts it in the library; Discard hides it everywhere but keeps it on the meals that used it,
 * so their history stays; dismissing leaves it a trial (its recipe page can still save it).
 */
@HiltViewModel
class TrialKeepViewModel @Inject constructor(
    private val store: TrialSeasoningStore,
    private val recipes: RecipeRepository,
) : ViewModel() {

    /** The trial to ask about now; null when there's none. */
    val asking: StateFlow<TrialSeasoning?> = store.pending
        .map { it.firstOrNull() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, store.pending.value.firstOrNull())

    private val _failed = Channel<Unit>(Channel.BUFFERED)

    /** A Keep or Discard that couldn't be saved, for the shell's snackbar. */
    val failed: Flow<Unit> = _failed.receiveAsFlow()

    fun onKeep(trial: TrialSeasoning) = answer(trial, LibraryStatus.LIBRARY)

    fun onDiscard(trial: TrialSeasoning) = answer(trial, LibraryStatus.DISCARDED)

    /** Not now: it stays a trial and isn't asked about again. */
    fun onDismiss(trial: TrialSeasoning) = store.answered(trial.id)

    private fun answer(trial: TrialSeasoning, status: LibraryStatus) {
        store.answered(trial.id)
        viewModelScope.launch {
            val saved = try {
                recipes.setLibraryStatus(trial.id, status)
            } catch (_: SQLiteException) {
                false
            }
            if (!saved) _failed.send(Unit)
        }
    }
}

/** Asks about each trial seasoning just cooked, one at a time; failures go to [snackbarHostState]. */
@Composable
fun TrialKeepPrompt(snackbarHostState: SnackbarHostState, viewModel: TrialKeepViewModel = hiltViewModel()) {
    val trial by viewModel.asking.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.failed.collect { snackbarHostState.showSnackbar(resources.getString(R.string.trial_keep_failed)) }
    }
    trial?.let { TrialKeepDialog(it, onKeep = { viewModel.onKeep(it) }, onDiscard = { viewModel.onDiscard(it) }, onDismiss = { viewModel.onDismiss(it) }) }
}

@Composable
internal fun TrialKeepDialog(trial: TrialSeasoning, onKeep: () -> Unit, onDiscard: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.trial_keep_title, trial.name)) },
        text = { Text(stringResource(R.string.trial_keep_text, trial.dish)) },
        confirmButton = { TextButton(onClick = onKeep) { Text(stringResource(R.string.trial_keep_keep)) } },
        dismissButton = { TextButton(onClick = onDiscard) { Text(stringResource(R.string.trial_keep_discard)) } },
    )
}
