package com.asmahood.sous.ui.today

import android.database.sqlite.SQLiteException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.grocery.GroceryAdds
import com.asmahood.sous.data.inventory.AdjustResult
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.note.CookNoteRepository
import com.asmahood.sous.data.note.NoteResult
import com.asmahood.sous.data.plan.DayRollover
import com.asmahood.sous.data.plan.MoveMealResult
import com.asmahood.sous.data.plan.NotEatenResult
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.plan.RemoveMealResult
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.plan.planWindow
import com.asmahood.sous.data.rating.RateResult
import com.asmahood.sous.data.rating.RatingRepository
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.di.DefaultDispatcher
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.ui.components.UndoableAction
import com.asmahood.sous.ui.kitchen.ateDone
import com.asmahood.sous.ui.kitchen.onePortion
import com.asmahood.sous.ui.kitchen.undoOrProblem
import com.asmahood.sous.ui.plan.MealAdded
import com.asmahood.sous.ui.plan.PlanMessage
import com.asmahood.sous.ui.recipes.GroceryAddMessage
import com.asmahood.sous.ui.recipes.GroceryAddUndo
import com.asmahood.sous.ui.recipes.GroceryShortfall
import com.asmahood.sous.ui.recipes.NutritionFilter
import com.asmahood.sous.ui.usesoon.UseSoonSummary
import com.asmahood.sous.ui.usesoon.toSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/**
 * The Today tab: "What can I make" from the shared kitchen state (#29). The type switch and the
 * Nutrition filter (#68 AC3) are kept in [SavedStateHandle] so they survive process death; expanded
 * sections close when either changes.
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
 *
 * Above that, a card for each missed meal (#40 AC4): a planned meal whose day ended before it was
 * marked cooked, offering Cooked it, Move and Remove. When one leaves the list (cooked, say), the
 * day rollover runs so a meal cooked late has its past leftovers slots eaten now, not at midnight.
 * Below the Leftovers card, the leftovers slots the rollover marked eaten in the last two days
 * (#43 AC1), each correctable to "didn't eat" (#43 AC4). Both are in the load gate.
 *
 * A portion eaten from the Leftovers card that leaves a planned leftovers slot short says which
 * (#43 AC3).
 *
 * An Almost suggestion's Add missing to list puts what it still needs on the grocery list (#33),
 * offered for undo ([groceryAdd]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TodayViewModel @Inject constructor(
    private val kitchenState: KitchenStateRepository,
    private val savedStateHandle: SavedStateHandle,
    private val inventory: InventoryRepository,
    dayTicker: DayTicker,
    settings: SettingsRepository,
    private val ratings: RatingRepository,
    @DefaultDispatcher dispatcher: CoroutineDispatcher,
    private val plan: PlanRepository,
    private val clock: Clock,
    private val dayRollover: DayRollover,
    private val groceryAdds: GroceryAdds,
    private val notes: CookNoteRepository,
) : ViewModel() {

    private val sharingScope = viewModelScope + dispatcher
    private val started = startedNowWhileSubscribed(STOP_TIMEOUT_MILLIS)

    private val filter: StateFlow<RecipeTypeFilter> =
        savedStateHandle.getStateFlow(KEY_FILTER, RecipeTypeFilter.MAINS)

    private val nutrition: Flow<NutritionFilter> = combine(
        savedStateHandle.getStateFlow(KEY_NUTRITION_HIGH_IN, emptyArray<String>()),
        savedStateHandle.getStateFlow(KEY_NUTRITION_EXCLUDE, emptyArray<String>()),
        NutritionFilter::fromNames,
    )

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

    /** The missed meals, for as long as the view model lives: they also drive the rollover. */
    private val missedMeals: SharedFlow<List<MissedMeal>> =
        dayRollover.observeMissedMeals()
            .map { it.toMissedMeals() }
            .shareIn(sharingScope, SharingStarted.Eagerly, replay = 1)

    /** The missed meals' cards once loaded, null before. */
    private val missedCard: StateFlow<CardLoad<List<MissedMeal>>?> =
        missedMeals.map { CardLoad(it) }.stateIn(sharingScope, started, null)

    /** The leftovers slots of the last [ROLLED_DAYS] days the rollover marked eaten, once loaded. */
    private val rolledCard: StateFlow<CardLoad<List<RolledLeftovers>>?> =
        dayTicker.days()
            .flatMapLatest { today ->
                plan.observeSlots(today.minusDays(ROLLED_DAYS), today.minusDays(1)).map { CardLoad(it.toRolledLeftovers()) }
            }
            .stateIn(sharingScope, started, null)

    private val cardsLoaded: Flow<Boolean> =
        combine(useSoonCard, leftoversCard, ratingCard, tonightCard, combine(missedCard, rolledCard, ::Pair)) {
                useSoon, leftovers, rating, tonight, (missed, rolled) ->
            useSoon != null && leftovers != null && rating != null && tonight != null && missed != null && rolled != null
        }

    val uiState: StateFlow<TodayUiState> =
        combine(kitchenState.state, cardsLoaded, filter, nutrition, expanded) { state, loaded, filter, nutrition, expanded ->
            if (!loaded) TodayUiState.Loading else state.toTodayUiState(filter, expanded, nutrition)
        }.stateIn(sharingScope, started, TodayUiState.Loading)

    /** The Tonight card; null (hidden) until it loads and while nothing is left to eat today. */
    val tonight: StateFlow<TonightCard?> =
        tonightCard.map { it?.value }.stateIn(sharingScope, started, null)

    /** The day Today shows, for wording slots ("last night"). */
    val today: StateFlow<LocalDate> =
        dayTicker.days().stateIn(sharingScope, started, LocalDate.ofInstant(clock.instant(), clock.zone))

    /** A card per missed meal, oldest first; empty (hidden) until they load and while there are none. */
    val missed: StateFlow<List<MissedMeal>> =
        missedCard.map { it?.value.orEmpty() }.stateIn(sharingScope, started, emptyList())

    /** Leftovers slots marked eaten lately, in slot order; empty (hidden) until loaded and while none. */
    val rolled: StateFlow<List<RolledLeftovers>> =
        rolledCard.map { it?.value.orEmpty() }.stateIn(sharingScope, started, emptyList())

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

    /** True while a missed meal or leftovers correction is being saved, so a second tap can't repeat it. */
    var planBusy by mutableStateOf(false)
        private set

    /** The Move dialog for a missed meal while it is open. */
    var moveRequest by mutableStateOf<MoveRequest?>(null)
        private set

    /** The latest add to the grocery list from an Almost card, and its Undo. */
    val groceryAdd = GroceryAddUndo(groceryAdds, viewModelScope) { _messages.send(TodayMessage.GroceryFailed) }

    /** The change offered for undo, until its snackbar goes; saved so it survives a restart. */
    var undoAction by mutableStateOf(restoredUndoAction())
        private set

    init {
        // A missed meal that leaves the list may have been cooked: roll its past leftovers over now.
        sharingScope.launch {
            var previous: Set<Long>? = null
            missedMeals.map { meals -> meals.map { it.mealId }.toSet() }.distinctUntilChanged().collect { ids ->
                val left = previous?.let { it - ids }.orEmpty()
                previous = ids
                if (left.isNotEmpty()) {
                    try {
                        dayRollover.rollOver()
                    } catch (e: SQLiteException) {
                        // The rollover runs again on the next day or app start.
                    }
                }
            }
        }
    }

    fun onFilter(value: RecipeTypeFilter) {
        if (value == filter.value) return
        savedStateHandle[KEY_FILTER] = value
        expanded.value = emptySet()
    }

    /** Sets What can I make's Nutrition filter (#68 AC3). */
    fun onNutritionFilter(value: NutritionFilter) {
        val current = NutritionFilter.fromNames(
            savedStateHandle[KEY_NUTRITION_HIGH_IN] ?: emptyArray(),
            savedStateHandle[KEY_NUTRITION_EXCLUDE] ?: emptyArray(),
        )
        if (value == current) return
        savedStateHandle[KEY_NUTRITION_HIGH_IN] = value.highIn.map { it.name }.toTypedArray()
        savedStateHandle[KEY_NUTRITION_EXCLUDE] = value.exclude.map { it.name }.toTypedArray()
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
                val today = LocalDate.ofInstant(clock.instant(), clock.zone)
                val shortBefore = plan.uncoveredLeftoverSlots(today).map { it.ref() }.toSet()
                when (val result = inventory.eatPortions(itemId, portions)) {
                    is AdjustResult.Updated -> result.actionId?.let { actionId ->
                        val short = plan.uncoveredLeftoverSlots(today).map { it.ref() }.filter { it !in shortBefore }
                        _messages.send(TodayMessage.Ate(ateDone(line.name, portions, actionId), short))
                    }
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
     * Opens the Move dialog for missed meal [mealId], with the empty slots from today through the
     * end of next week (#372 AC3).
     */
    fun onMoveMissed(mealId: Long) {
        if (planBusy) return
        planBusy = true
        viewModelScope.launch {
            try {
                val today = LocalDate.ofInstant(clock.instant(), clock.zone)
                val window = planWindow(today)
                val taken = plan.observeSlots(today, window.end).first().map { it.slot.ref() }.toSet()
                val targets = window.pickableDays().flatMap { date ->
                    MealType.entries.map { SlotRef(date, it) }
                }.filter { it !in taken }
                moveRequest = MoveRequest(mealId, targets)
            } catch (e: SQLiteException) {
                _messages.send(TodayMessage.SaveFailed)
            } finally {
                planBusy = false
            }
        }
    }

    fun onDismissMove() {
        moveRequest = null
    }

    /** Moves the meal of the open Move dialog to [to]; says where, and which leftovers slots it cleared. */
    fun onMove(to: SlotRef) {
        val request = moveRequest ?: return
        moveRequest = null
        planAction {
            when (val result = plan.moveMeal(request.mealId, to)) {
                is MoveMealResult.Moved -> PlanMessage.Moved(to, result.clearedSlots)
                is MoveMealResult.SlotTaken -> PlanMessage.SlotTaken
                MoveMealResult.NotFound, MoveMealResult.NotPlanned -> PlanMessage.MealGone
            }.let(TodayMessage::Plan)
        }
    }

    /** Add to plan from a suggestion planned [added] (Add meal returned here): says so in a snackbar. */
    fun onMealAdded(added: MealAdded) {
        viewModelScope.launch { _messages.send(TodayMessage.Plan(PlanMessage.MealAdded(added.dishes, added.slot, added.leftoverSlots))) }
    }

    /** Removes missed meal [mealId] from the plan; says which leftovers slots went with it. */
    fun onRemoveMissed(mealId: Long) = planAction {
        when (val result = plan.removeMeal(mealId)) {
            is RemoveMealResult.Removed -> PlanMessage.Removed(result.emptiedSlots)
            RemoveMealResult.NotFound, RemoveMealResult.NotPlanned -> PlanMessage.MealGone
        }.let(TodayMessage::Plan)
    }

    /** Corrects rolled-over leftovers [row] to "didn't eat": its portions go back, unassigned. */
    fun onNotEaten(row: RolledLeftovers) = planAction {
        when (dayRollover.correctNotEaten(row.slot)) {
            NotEatenResult.Corrected -> TodayMessage.NotEaten(row.dishes)
            NotEatenResult.Superseded -> TodayMessage.NotEatenSuperseded
            // Already corrected: the row is on its way out.
            NotEatenResult.NotRolled -> null
        }
    }

    /** Runs [action] unless one is running, and sends the message it returns. */
    private fun planAction(action: suspend () -> TodayMessage?) {
        if (planBusy) return
        planBusy = true
        viewModelScope.launch {
            try {
                action()?.let { _messages.send(it) }
            } catch (e: SQLiteException) {
                _messages.send(TodayMessage.SaveFailed)
            } finally {
                planBusy = false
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

    /**
     * The rating card's Add a note (#45 AC1, AC2): adds [text] to recipe [recipeId] ([name]),
     * linked to cooked meal [mealId]. The card stays up for its rating.
     */
    fun onAddRatingNote(mealId: Long, recipeId: Long, name: String, text: String) {
        viewModelScope.launch {
            val message = try {
                when (notes.add(recipeId, text, mealId)) {
                    is NoteResult.Saved -> TodayMessage.NoteAdded(name)
                    else -> TodayMessage.NoteFailed
                }
            } catch (_: SQLiteException) {
                TodayMessage.NoteFailed
            }
            _messages.send(message)
        }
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

    /**
     * An Almost card's Add missing to list (#33 AC2): what each missing or short line of recipe
     * [recipeId] still needs, at the portions the cards are matched at, goes on the grocery list.
     */
    fun onAddMissingToList(recipeId: Long) {
        // A dinner suggestion's match, or a snack's or dessert's (#368), matched for one batch.
        val state = kitchenState.state.value ?: return
        val match = state.suggestion(recipeId)?.match ?: state.matches[recipeId] ?: return
        val needs = GroceryShortfall.of(match)
        if (needs.isEmpty()) return
        val name = match.recipe.recipe.name
        groceryAdd.add({ GroceryAddMessage.Missing(name, it.count) }) { groceryAdds.addForRecipe(recipeId, name, needs) }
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

    private fun PlanSlot.ref() = SlotRef(date, mealType)

    /** A card's content once it has loaded; the content itself may be "hidden". */
    private data class CardLoad<T>(val value: T)

    internal companion object {
        const val KEY_FILTER = "filter"
        const val KEY_NUTRITION_HIGH_IN = "today_nutrition_high_in"
        const val KEY_NUTRITION_EXCLUDE = "today_nutrition_exclude"
        const val KEY_UNDO_MESSAGE = "today_undo_message"
        const val KEY_UNDO_ACTION_ID = "today_undo_action_id"
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        /** How many days back the leftovers marked eaten are offered for correction. */
        private const val ROLLED_DAYS = 2L

        /** How many days, from today, a missed meal can move to. */
        private val MAX_CLOCK_WAIT = 1.minutes

        /** Past dinner time by a little, so the next read is surely after it. */
        private val CLOCK_SLACK = 50.milliseconds
    }
}
