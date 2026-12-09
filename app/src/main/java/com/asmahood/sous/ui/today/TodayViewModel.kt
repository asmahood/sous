package com.asmahood.sous.ui.today

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.inventory.AdjustResult
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.rating.RateResult
import com.asmahood.sous.data.rating.RatingRepository
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.ui.components.UndoableAction
import com.asmahood.sous.ui.kitchen.ateDone
import com.asmahood.sous.ui.kitchen.onePortion
import com.asmahood.sous.ui.kitchen.undoOrProblem
import com.asmahood.sous.ui.usesoon.UseSoonSummary
import com.asmahood.sous.ui.usesoon.toSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import com.asmahood.sous.di.DefaultDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.plus
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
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
 * A leftover's row eats a portion in one tap (#43 AC2), offered for undo; the last one removes it.
 * An item opened from the Leftovers card that is used up, eaten up or thrown out returns its change
 * here, which is offered for undo.
 *
 * Above them all, the rating card (#44 AC1, AC3, AC4) for the newest cooked meal not yet rated or
 * dismissed; older ones wait their turn and stay rateable from History. It is part of the same
 * load gate as the other cards.
 *
 * At the very top, the Tonight card (#189): today's planned lunch until dinner time if lunch still
 * has something to eat, else today's dinner. It follows the date from [DayTicker] and switches to
 * dinner at Settings' dinner time by the [clock]. It is in the load gate too.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TodayViewModel @Inject constructor(
    kitchenState: KitchenStateRepository,
    private val savedStateHandle: SavedStateHandle,
    private val inventory: InventoryRepository,
    dayTicker: DayTicker,
    settings: SettingsRepository,
    private val ratings: RatingRepository,
    @DefaultDispatcher dispatcher: CoroutineDispatcher,
    plan: PlanRepository,
    private val clock: Clock,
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

    /** The rating card for the newest unrated meal once loaded, null before. */
    private val ratingCard: StateFlow<CardLoad<RatingCard?>?> =
        ratings.unratedMeals
            .map { meals -> CardLoad(meals.firstNotNullOfOrNull { it.toRatingCard() }) }
            .stateIn(sharingScope, started, null)

    /** The Tonight card once the plan and kitchen state have loaded, null before. */
    private val tonightCard: StateFlow<CardLoad<TonightCard?>?> =
        dayTicker.days()
            .flatMapLatest { today ->
                val beforeDinner = settings.settings
                    .map { it.dinnerTime }
                    .distinctUntilChanged()
                    .flatMapLatest { dinnerTime -> beforeDinner(today, dinnerTime) }
                combine(plan.observeSlots(today, today), kitchenState.state.filterNotNull(), beforeDinner) { entries, kitchen, before ->
                    CardLoad(tonightCard(today, before, entries, kitchen))
                }
            }
            .stateIn(sharingScope, started, null)

    private val cardsLoaded: Flow<Boolean> =
        combine(useSoonCard, leftoversCard, ratingCard, tonightCard) { useSoon, leftovers, rating, tonight ->
            useSoon != null && leftovers != null && rating != null && tonight != null
        }

    val uiState: StateFlow<TodayUiState> =
        combine(kitchenState.state, cardsLoaded, filter, expanded) { state, loaded, filter, expanded ->
            if (!loaded) TodayUiState.Loading else state.toTodayUiState(filter, expanded)
        }.stateIn(sharingScope, started, TodayUiState.Loading)

    /** The Tonight card; null (hidden) until it loads and while nothing is left to eat today. */
    val tonight: StateFlow<TonightCard?> =
        tonightCard.map { it?.value }.stateIn(sharingScope, started, null)

    /** The rating card; null (hidden) until it loads and while no cooked meal waits for a rating. */
    val rating: StateFlow<RatingCard?> =
        ratingCard.map { it?.value }.stateIn(sharingScope, started, null)

    /** The Use soon card; null (hidden) until the list loads and while nothing needs using soon. */
    val useSoon: StateFlow<UseSoonSummary?> =
        useSoonCard.map { it?.value }.stateIn(sharingScope, started, null)

    /** The Leftovers card's rows; empty (hidden) until they load and while there are none. */
    val leftovers: StateFlow<List<LeftoverLine>> =
        leftoversCard.map { it?.value.orEmpty() }
            .stateIn(sharingScope, started, emptyList())

    private val _messages = Channel<TodayMessage>(Channel.BUFFERED)

    /** One-off messages for the snackbar; [TodayMessage.Ate] is worded and handed to [onUndoable]. */
    val messages: Flow<TodayMessage> = _messages.receiveAsFlow()

    /** True while a portion is being eaten, so a second tap can't repeat it. */
    var busy by mutableStateOf(false)
        private set

    /** True while a rating or dismissal is being saved, so a second tap can't repeat it. */
    var ratingBusy by mutableStateOf(false)
        private set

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

    /** Eats one portion of leftover [itemId] from its row (or what's left, when less); the last one removes it. */
    fun onEat(itemId: Long) {
        if (busy) return
        val line = leftovers.value.firstOrNull { it.itemId == itemId } ?: return
        val portions = onePortion(line.portionsLeft)
        busy = true
        viewModelScope.launch {
            try {
                when (val result = inventory.eatPortions(itemId, portions)) {
                    is AdjustResult.Updated -> result.actionId?.let { _messages.send(TodayMessage.Ate(ateDone(line.name, portions, it))) }
                    AdjustResult.ItemNotFound -> _messages.send(TodayMessage.ItemGone)
                    // Portions have no unit to convert.
                    is AdjustResult.NeedsConversion -> _messages.send(TodayMessage.SaveFailed)
                }
            } catch (e: SQLiteException) {
                _messages.send(TodayMessage.SaveFailed)
            } finally {
                busy = false
            }
        }
    }

    /**
     * Rates meal [mealId]'s dishes (dish id to rating): just the main from a thumb, or the main and
     * any chosen sides from the expanded card. Saving closes the card.
     */
    fun onRate(mealId: Long, ratings: Map<Long, Rating>) {
        if (ratings.isEmpty()) return
        saveRating { this.ratings.rate(mealId, ratings) }
    }

    /** Closes meal [mealId]'s card without rating; it can still be rated from History. */
    fun onDismissRating(mealId: Long) {
        saveRating { ratings.dismiss(mealId).also { if (it == RateResult.Saved) _messages.send(TodayMessage.RatingDismissed) } }
    }

    /** Runs [save] unless one is already running. A meal that's gone or not cooked just leaves the card. */
    private fun saveRating(save: suspend () -> RateResult) {
        if (ratingBusy) return
        ratingBusy = true
        viewModelScope.launch {
            try {
                save()
            } catch (e: SQLiteException) {
                _messages.send(TodayMessage.SaveFailed)
            } finally {
                ratingBusy = false
            }
        }
    }

    /** Offers [action] for undo: a portion eaten here once worded, or a change the item screen returned. */
    fun onUndoable(action: UndoableAction) = offerUndo(action)

    /** Undoes [actionId]; says so when it can't. */
    fun onUndo(actionId: String) {
        offerUndo(null)
        viewModelScope.launch {
            inventory.undoOrProblem(actionId)?.let { _messages.send(TodayMessage.UndoFailed(it)) }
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

    /**
     * Whether it is still before [dinnerTime] on [date] by the [clock]: true until then, and false
     * from then on. The clock is read again at least every [MAX_CLOCK_WAIT], as delays stop while
     * the device sleeps and the user may change the clock or zone.
     */
    private fun beforeDinner(date: LocalDate, dinnerTime: LocalTime): Flow<Boolean> = flow {
        while (true) {
            val now = clock.instant()
            val dinner = date.atTime(dinnerTime).atZone(clock.zone).toInstant()
            val before = now.isBefore(dinner)
            emit(before)
            if (!before) break
            delay(minOf(java.time.Duration.between(now, dinner).toMillis().milliseconds + CLOCK_SLACK, MAX_CLOCK_WAIT))
        }
    }.distinctUntilChanged()

    /** A card's content once it has loaded; the content itself may be "hidden". */
    private data class CardLoad<T>(val value: T)

    internal companion object {
        const val KEY_FILTER = "filter"
        const val KEY_UNDO_MESSAGE = "today_undo_message"
        const val KEY_UNDO_ACTION_ID = "today_undo_action_id"
        private const val STOP_TIMEOUT_MILLIS = 5_000L
        private val MAX_CLOCK_WAIT = 1.minutes

        /** Past dinner time by a little, so the next read is surely after it. */
        private val CLOCK_SLACK = 50.milliseconds
    }
}
