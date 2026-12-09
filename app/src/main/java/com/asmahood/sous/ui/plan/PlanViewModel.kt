package com.asmahood.sous.ui.plan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.di.DefaultDispatcher
import com.asmahood.sous.ui.today.startedNowWhileSubscribed
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.plus

/**
 * The Plan tab (#35): weeks of lunch and dinner slots from today, following the date from
 * [DayTicker] so the first week moves on at midnight. Slots come from the plan as it changes;
 * the shared kitchen state links sessions to their leftovers and finds the prep. More weeks load
 * as the list reaches its end.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PlanViewModel @Inject constructor(
    plan: PlanRepository,
    kitchenState: KitchenStateRepository,
    dayTicker: DayTicker,
    @DefaultDispatcher dispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val weeks = MutableStateFlow(INITIAL_WEEKS)

    private val slots = combine(dayTicker.days(), weeks) { today, weeks -> today to weeks }
        .flatMapLatest { (today, weeks) ->
            plan.observeSlots(today, today.plusDays(weeks * DAYS_PER_WEEK - 1L)).map { Slots(today, weeks, it) }
        }

    val uiState: StateFlow<PlanUiState> =
        combine(slots, kitchenState.state) { slots, kitchen ->
            if (kitchen == null) {
                PlanUiState.Loading
            } else {
                PlanUiState.Week(
                    today = slots.today,
                    weeks = buildWeeks(slots.today, slots.weeks, slots.entries, kitchen),
                    canLoadMore = slots.weeks < MAX_WEEKS,
                )
            }
        }.stateIn(viewModelScope + dispatcher, startedNowWhileSubscribed(STOP_TIMEOUT_MILLIS), PlanUiState.Loading)

    /** Loads more weeks once the ones shown have all loaded, up to [MAX_WEEKS]. */
    fun onLoadMore() {
        val shown = (uiState.value as? PlanUiState.Week)?.weeks?.size ?: return
        weeks.update { if (shown == it && it < MAX_WEEKS) minOf(it + MORE_WEEKS, MAX_WEEKS) else it }
    }

    private data class Slots(val today: LocalDate, val weeks: Int, val entries: List<PlanEntry>)

    internal companion object {
        const val INITIAL_WEEKS = 4
        const val MORE_WEEKS = 4
        const val MAX_WEEKS = 52
        private const val DAYS_PER_WEEK = 7
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
