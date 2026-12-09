package com.asmahood.sous.ui.week

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.week.AcceptResult
import com.asmahood.sous.data.week.DraftEditResult
import com.asmahood.sous.data.week.PlanMyWeekRepository
import com.asmahood.sous.data.week.WeekDraft
import com.asmahood.sous.ui.plan.WeekAccepted
import com.asmahood.sous.ui.today.startedNowWhileSubscribed
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What a draft action did, once each. */
sealed interface PlanWeekDraftEvent {
    /** The draft is written into the plan: return to the plan with [accepted]. */
    data class Accepted(val accepted: WeekAccepted) : PlanWeekDraftEvent

    /** The session changed meanwhile, so nothing was done. */
    data object SessionChanged : PlanWeekDraftEvent

    /** An edit or Regenerate failed; the draft is unchanged. */
    data object Failed : PlanWeekDraftEvent

    /** Accepting failed; the draft is kept. */
    data object AcceptFailed : PlanWeekDraftEvent
}

/**
 * The Plan my week draft (#37 AC2, AC6, AC7, AC9): the shared draft by day, with what the plan
 * already holds on its days. I can swap, lock or remove a session and Regenerate the unlocked ones,
 * one action at a time; Accept writes the draft into the plan and [discard] drops it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PlanWeekDraftViewModel @Inject constructor(
    private val planMyWeek: PlanMyWeekRepository,
    plan: PlanRepository,
    dayTicker: DayTicker,
) : ViewModel() {

    private val busy = MutableStateFlow(false)
    private val edited = MutableStateFlow(false)

    /** Set as the draft is accepted or discarded: its clearing then isn't shown as [PlanWeekDraftUiState.Gone]. */
    private val closing = MutableStateFlow(false)
    private val _events = Channel<PlanWeekDraftEvent>(Channel.BUFFERED)

    /** The actions' outcomes, once each. */
    val events: Flow<PlanWeekDraftEvent> = _events.receiveAsFlow()

    /** The draft to show: the last one while closing, so the screen doesn't blink as it leaves. */
    private val shown: Flow<Shown> = combine(planMyWeek.draft, closing) { draft, closing -> draft to closing }
        .runningFold<Pair<WeekDraft?, Boolean>, Shown>(Shown.Loading) { previous, (draft, closing) ->
            when {
                draft != null -> Shown.Draft(draft)
                closing && previous is Shown.Draft -> previous
                else -> Shown.Gone
            }
        }

    val uiState: StateFlow<PlanWeekDraftUiState> =
        combine(shown, dayTicker.days()) { shown, today -> shown to today }
            .flatMapLatest { (shown, today) ->
                when (shown) {
                    Shown.Loading -> flowOf(PlanWeekDraftUiState.Loading)
                    Shown.Gone -> flowOf(PlanWeekDraftUiState.Gone)
                    is Shown.Draft -> {
                        val draft = shown.draft
                        val from = draft.dates.minOrNull() ?: today
                        val to = draft.dates.maxOrNull() ?: today
                        plan.observeSlots(from, to).map { entries -> buildDraftReady(draft, entries, today) }
                    }
                }
            }
            .combine(combine(busy, edited) { busy, edited -> busy to edited }) { state, (busy, edited) ->
                if (state is PlanWeekDraftUiState.Ready) state.copy(busy = busy, edited = edited) else state
            }
            .stateIn(viewModelScope, startedNowWhileSubscribed(STOP_TIMEOUT_MILLIS), PlanWeekDraftUiState.Loading)

    /** Swaps the main of the session on [date] for its alternative [recipeId]. */
    fun swap(date: LocalDate, recipeId: Long) = edit { planMyWeek.swap(date, recipeId) }

    /** Locks or unlocks the session on [date]: Regenerate keeps a locked one. */
    fun setLocked(date: LocalDate, locked: Boolean) = edit { planMyWeek.setLocked(date, locked) }

    /** Removes the session on [date]: its dinner and leftover slots become gaps. */
    fun remove(date: LocalDate) = edit { planMyWeek.remove(date) }

    /** Re-plans the unlocked sessions. */
    fun regenerate() = edit { planMyWeek.regenerate() }

    /**
     * Writes the draft into the plan and sends [PlanWeekDraftEvent.Accepted]; on failure sends
     * [PlanWeekDraftEvent.AcceptFailed] and keeps the draft. Ignored while another action runs.
     */
    fun accept() {
        if (!busy.compareAndSet(expect = false, update = true)) return
        closing.value = true
        viewModelScope.launch {
            try {
                when (val result = planMyWeek.accept()) {
                    is AcceptResult.Accepted -> _events.send(
                        PlanWeekDraftEvent.Accepted(WeekAccepted(result.mealIds.size, result.skippedSessions, result.keptSlots)),
                    )
                    // The draft is gone: show it.
                    AcceptResult.NoDraft -> closing.value = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                closing.value = false
                _events.send(PlanWeekDraftEvent.AcceptFailed)
            } finally {
                busy.value = false
            }
        }
    }

    /** Drops the draft, as I leave without accepting it. */
    fun discard() {
        closing.value = true
        planMyWeek.discard()
    }

    private fun edit(block: suspend () -> DraftEditResult) {
        if (!busy.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                when (block()) {
                    is DraftEditResult.Updated -> edited.value = true
                    // The draft is gone; the state shows it.
                    DraftEditResult.NoDraft -> Unit
                    is DraftEditResult.NoSession,
                    is DraftEditResult.NotAnOption,
                    is DraftEditResult.NotASide,
                    is DraftEditResult.NoLeftovers,
                    -> _events.send(PlanWeekDraftEvent.SessionChanged)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(PlanWeekDraftEvent.Failed)
            } finally {
                busy.value = false
            }
        }
    }

    private sealed interface Shown {
        data object Loading : Shown

        data object Gone : Shown

        data class Draft(val draft: WeekDraft) : Shown
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
