package com.asmahood.sous.ui.today

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.ui.components.UndoableAction
import com.asmahood.sous.ui.kitchen.UndoProblem
import com.asmahood.sous.ui.kitchen.undoOrProblem
import com.asmahood.sous.ui.usesoon.UseSoonSummary
import com.asmahood.sous.ui.usesoon.toSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import com.asmahood.sous.di.DefaultDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.plus
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The Today tab: "What can I make" from the shared kitchen state (#29). The type switch is kept in
 * [SavedStateHandle] so it survives process death; expanded sections close when it changes.
 *
 * Above it, the use-soon list in brief (#24 AC4), following the date from [DayTicker] so it moves
 * on at midnight, and the Leftovers card (#29 AC3) with each leftover's portions and use-by. The
 * list stays Loading until both cards have loaded too, so all three appear in the same frame: a
 * card inserted later would land above the fold of the list already shown (#161). These flows
 * start when the view model is created and settle on [dispatcher], so the list is often ready
 * by Today's first frame instead of waiting for the main thread to finish composing a spinner.
 *
 * An item opened from the Leftovers card that is used up or thrown out returns its change here,
 * which is offered for undo.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TodayViewModel @Inject constructor(
    kitchenState: KitchenStateRepository,
    private val savedStateHandle: SavedStateHandle,
    private val inventory: InventoryRepository,
    dayTicker: DayTicker,
    settings: SettingsRepository,
    @DefaultDispatcher dispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val sharingScope = viewModelScope + dispatcher
    private val started = startedNowWhileSubscribed(STOP_TIMEOUT_MILLIS)

    private val filter: StateFlow<RecipeTypeFilter> =
        savedStateHandle.getStateFlow(KEY_FILTER, RecipeTypeFilter.MAINS)

    private val expanded = MutableStateFlow<Set<Bucket>>(emptySet())

    /** The Use soon card's summary once its list has loaded, null before. */
    private val useSoonCard: StateFlow<CardLoad<UseSoonSummary?>?> =
        dayTicker.days()
            .flatMapLatest { today -> inventory.observeUseSoon(today) }
            .map { CardLoad(it.toSummary()) }
            .stateIn(sharingScope, started, null)

    /** The Leftovers card's rows once they have loaded, null before. */
    private val leftoversCard: StateFlow<CardLoad<List<LeftoverLine>>?> =
        combine(
            dayTicker.days().flatMapLatest { today -> inventory.observeInventory(null).map { today to it } },
            settings.settings,
        ) { (today, entries), s ->
            CardLoad(entries.toLeftoverLines(today, s.useSoonWindowDays))
        }.stateIn(sharingScope, started, null)

    val uiState: StateFlow<TodayUiState> =
        combine(kitchenState.state, useSoonCard, leftoversCard, filter, expanded) { state, useSoon, leftovers, filter, expanded ->
            if (useSoon == null || leftovers == null) TodayUiState.Loading else state.toTodayUiState(filter, expanded)
        }.stateIn(sharingScope, started, TodayUiState.Loading)

    /** The Use soon card; null (hidden) until the list loads and while nothing needs using soon. */
    val useSoon: StateFlow<UseSoonSummary?> =
        useSoonCard.map { it?.value }.stateIn(sharingScope, started, null)

    /** The Leftovers card's rows; empty (hidden) until they load and while there are none. */
    val leftovers: StateFlow<List<LeftoverLine>> =
        leftoversCard.map { it?.value.orEmpty() }
            .stateIn(sharingScope, started, emptyList())

    private val _undoProblems = Channel<UndoProblem>(Channel.BUFFERED)

    /** Why an Undo didn't change anything, for the snackbar. */
    val undoProblems: Flow<UndoProblem> = _undoProblems.receiveAsFlow()

    /** The change offered for undo, until its snackbar goes; saved so it survives a restart. */
    var undoAction by mutableStateOf(restoredUndoAction())
        private set

    fun onFilter(value: RecipeTypeFilter) {
        if (value == filter.value) return
        savedStateHandle[KEY_FILTER] = value
        expanded.value = emptySet()
    }

    /** Shows all of [bucket]'s suggestions, or back to the top few. */
    fun onToggleExpanded(bucket: Bucket) {
        expanded.update { if (bucket in it) it - bucket else it + bucket }
    }

    /** Offers [action] for undo: a change the item screen returned. */
    fun onUndoable(action: UndoableAction) = offerUndo(action)

    /** Undoes [actionId]; says so when it can't. */
    fun onUndo(actionId: String) {
        offerUndo(null)
        viewModelScope.launch {
            inventory.undoOrProblem(actionId)?.let { _undoProblems.send(it) }
        }
    }

    /** The Undo snackbar has gone: the change is no longer offered. */
    fun onUndoDismissed() = offerUndo(null)

    private fun offerUndo(action: UndoableAction?) {
        undoAction = action
        savedStateHandle[KEY_UNDO_MESSAGE] = action?.message
        savedStateHandle[KEY_UNDO_ACTION_ID] = action?.actionId
    }

    private fun restoredUndoAction(): UndoableAction? {
        val message = savedStateHandle.get<String>(KEY_UNDO_MESSAGE) ?: return null
        val actionId = savedStateHandle.get<String>(KEY_UNDO_ACTION_ID) ?: return null
        return UndoableAction(message, actionId)
    }

    /** A card's content once it has loaded; the content itself may be "hidden". */
    private data class CardLoad<T>(val value: T)

    internal companion object {
        const val KEY_FILTER = "filter"
        const val KEY_UNDO_MESSAGE = "today_undo_message"
        const val KEY_UNDO_ACTION_ID = "today_undo_action_id"
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
