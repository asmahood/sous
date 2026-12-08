package com.asmahood.sous.ui.today

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.engine.match.Bucket
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/**
 * The Today tab: "What can I make" from the shared kitchen state (#29). The type switch is kept in
 * [SavedStateHandle] so it survives process death; expanded sections close when it changes.
 */
@HiltViewModel
class TodayViewModel @Inject constructor(
    kitchenState: KitchenStateRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val filter: StateFlow<RecipeTypeFilter> =
        savedStateHandle.getStateFlow(KEY_FILTER, RecipeTypeFilter.MAINS)

    private val expanded = MutableStateFlow<Set<Bucket>>(emptySet())

    val uiState: StateFlow<TodayUiState> =
        combine(kitchenState.state, filter, expanded) { state, filter, expanded ->
            state.toTodayUiState(filter, expanded)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), TodayUiState.Loading)

    fun onFilter(value: RecipeTypeFilter) {
        if (value == filter.value) return
        savedStateHandle[KEY_FILTER] = value
        expanded.value = emptySet()
    }

    /** Shows all of [bucket]'s suggestions, or back to the top few. */
    fun onToggleExpanded(bucket: Bucket) {
        expanded.update { if (bucket in it) it - bucket else it + bucket }
    }

    internal companion object {
        const val KEY_FILTER = "filter"
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
