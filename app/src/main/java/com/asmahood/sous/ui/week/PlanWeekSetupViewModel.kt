package com.asmahood.sous.ui.week

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.plan.planWindow
import com.asmahood.sous.data.week.PlanMyWeekRepository
import com.asmahood.sous.data.week.WeekSetup
import com.asmahood.sous.ui.today.startedNowWhileSubscribed
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.DayOfWeek
import java.time.LocalDate
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What Plan in the setup did, once each. */
sealed interface PlanWeekSetupEvent {
    /** The draft is built: open it. */
    data object Built : PlanWeekSetupEvent

    /** Building failed; the setup is unchanged. */
    data object Failed : PlanWeekSetupEvent
}

/**
 * Plan my week's setup (#37 AC1). Starts from [PlanMyWeekRepository.defaultSetup]: the next 7 days,
 * cooking on the weekdays I cooked on last time. I can move the start (today through the end of next
 * week, #372 AC3) and the number of days (1 to [MAX_SETUP_DAYS], and never past the end of next
 * week) and switch each empty dinner on or off; days the range
 * brings in cook by the remembered weekdays, and my own switches are kept while I change the range.
 * Dinners the plan already holds, planned or skipped, follow the plan as it changes and are kept:
 * they aren't cook dinners. A start that midnight puts in the past moves to the new today.
 *
 * [plan] builds the draft from the chosen cook dinners and reports it in [events].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PlanWeekSetupViewModel @Inject constructor(
    private val planMyWeek: PlanMyWeekRepository,
    plan: PlanRepository,
    dayTicker: DayTicker,
) : ViewModel() {

    private val choices = MutableStateFlow<Choices?>(null)
    private val building = MutableStateFlow(false)
    private val _events = Channel<PlanWeekSetupEvent>(Channel.BUFFERED)

    /** Plan's outcomes, once each. */
    val events: Flow<PlanWeekSetupEvent> = _events.receiveAsFlow()

    init {
        viewModelScope.launch {
            val setup = planMyWeek.defaultSetup()
            choices.value = Choices(
                start = setup.dates.minOrNull() ?: LocalDate.MIN,
                length = setup.dates.size.coerceIn(1, MAX_SETUP_DAYS),
                cookWeekdays = setup.cookDinners.mapTo(HashSet()) { it.dayOfWeek },
            )
        }
    }

    val uiState: StateFlow<PlanWeekSetupUiState> =
        combine(dayTicker.days(), choices.filterNotNull()) { today, choices -> today to choices }
            .flatMapLatest { (today, choices) ->
                val window = planWindow(today)
                val start = choices.start.coerceIn(today, window.end)
                val maxLength = maxSetupLength(start, window)
                val length = choices.length.coerceAtMost(maxLength)
                plan.observeSlots(start, start.plusDays(length - 1L)).map { entries ->
                    PlanWeekSetupUiState.Ready(
                        today = today,
                        start = start,
                        length = length,
                        days = buildSetupDays(start, length, entries, choices::cooks),
                        last = window.end,
                        maxLength = maxLength,
                    )
                }
            }
            .combine(building) { ready, building -> ready.copy(building = building) }
            .stateIn(viewModelScope, startedNowWhileSubscribed(STOP_TIMEOUT_MILLIS), PlanWeekSetupUiState.Loading)

    /**
     * Starts the days to plan on [date]; a date before today starts today, one after next week
     * the last day of next week.
     */
    fun setStart(date: LocalDate) {
        if (building.value) return
        choices.update { it?.copy(start = date) }
    }

    /** Plans [length] days, kept within 1 to [MAX_SETUP_DAYS]. */
    fun setLength(length: Int) {
        if (building.value) return
        choices.update { it?.copy(length = length.coerceIn(1, MAX_SETUP_DAYS)) }
    }

    /** Cooks dinner on [date] or not; ignored for a dinner the plan already holds. */
    fun setCook(date: LocalDate, cook: Boolean) {
        if (building.value) return
        choices.update { it?.copy(overrides = it.overrides + (date to cook)) }
    }

    /**
     * Builds the draft for the days shown and the dinners chosen, then sends [PlanWeekSetupEvent.Built];
     * on failure sends [PlanWeekSetupEvent.Failed]. Ignored while building or with no dinner chosen.
     */
    fun plan() {
        val ready = uiState.value as? PlanWeekSetupUiState.Ready ?: return
        if (!ready.canPlan || !building.compareAndSet(expect = false, update = true)) return
        val setup = WeekSetup(ready.days.mapTo(LinkedHashSet()) { it.date }, ready.cookDinners.toSet())
        viewModelScope.launch {
            try {
                val event = try {
                    planMyWeek.build(setup)
                    PlanWeekSetupEvent.Built
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    PlanWeekSetupEvent.Failed
                }
                _events.send(event)
            } finally {
                building.value = false
            }
        }
    }

    /** The range and switches chosen so far; [overrides] are my own switches, by date. */
    private data class Choices(
        val start: LocalDate,
        val length: Int,
        val cookWeekdays: Set<DayOfWeek>,
        val overrides: Map<LocalDate, Boolean> = emptyMap(),
    ) {
        fun cooks(date: LocalDate): Boolean = overrides[date] ?: (date.dayOfWeek in cookWeekdays)
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
