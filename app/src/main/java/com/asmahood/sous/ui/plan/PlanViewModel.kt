package com.asmahood.sous.ui.plan

import android.database.sqlite.SQLiteException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.grocery.GroceryRepository
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.plan.AssignLeftoversResult
import com.asmahood.sous.data.plan.LeftoverAssignment
import com.asmahood.sous.data.plan.LeftoverOption
import com.asmahood.sous.data.plan.MoveMealResult
import com.asmahood.sous.data.plan.PlanChangeResult
import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.plan.RemoveMealResult
import com.asmahood.sous.data.plan.SkipResult
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.plan.SwapDishResult
import com.asmahood.sous.di.DefaultDispatcher
import com.asmahood.sous.ui.today.startedNowWhileSubscribed
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/**
 * The Plan tab (#35): weeks of lunch and dinner slots from today, following the date from
 * [DayTicker] so the first week moves on at midnight. Slots come from the plan as it changes;
 * the shared kitchen state links sessions to their leftovers and finds the prep. More weeks load
 * as the list reaches its end.
 *
 * A tapped slot opens its detail (#35 AC7), which follows the plan as it changes. Its actions
 * close it, change the plan and report what they did, cleared leftover slots included, in
 * [messages], so the snackbar shows on the plan rather than behind the sheet. Buying the original
 * instead of a substitute (#25 AC4) keeps the sheet open: its line flips in place, offering the
 * way back.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PlanViewModel @Inject constructor(
    private val plan: PlanRepository,
    private val kitchenState: KitchenStateRepository,
    private val grocery: GroceryRepository,
    dayTicker: DayTicker,
    @DefaultDispatcher dispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val weeks = MutableStateFlow(INITIAL_WEEKS)
    private val selected = MutableStateFlow<SlotRef?>(null)
    private val picking = MutableStateFlow<Picking?>(null)
    private val _messages = Channel<PlanMessage>(Channel.BUFFERED)

    /** What each plan change did, once each, for a snackbar. */
    val messages: Flow<PlanMessage> = _messages.receiveAsFlow()

    private val slots = combine(dayTicker.days(), weeks) { today, weeks -> today to weeks }
        .flatMapLatest { (today, weeks) ->
            plan.observeSlots(today, today.plusDays(weeks * DAYS_PER_WEEK - 1L)).map { Slots(today, weeks, it) }
        }

    /**
     * The leftovers that can fill the open slot while it is empty (#36 AC4), asked again whenever
     * the kitchen state changes, which it does on every plan and inventory change; null when no
     * empty slot is open.
     */
    private val leftoverOptions: Flow<LeftoverOptions?> =
        combine(selected, kitchenState.state) { selected, kitchen ->
            selected?.takeIf { ref ->
                kitchen != null && kitchen.snapshot.planSlots.none { it.date == ref.date && it.mealType == ref.mealType }
            }
        }.mapLatest { ref -> ref?.let { LeftoverOptions(it, plan.leftoverOptions(it)) } }
            .onStart { emit(null) }

    val uiState: StateFlow<PlanUiState> =
        combine(slots, kitchenState.state, selected, picking, leftoverOptions) { slots, kitchen, selected, picking, leftovers ->
            if (kitchen == null) {
                PlanUiState.Loading
            } else {
                val weeks = buildWeeks(slots.today, slots.weeks, slots.entries, kitchen)
                val detail = selected?.let { ref ->
                    val options = leftovers?.takeIf { it.slot == ref }?.options.orEmpty()
                    buildSlotDetail(ref, weeks, slots.entries, kitchen, options)
                }
                val picker = (detail as? SlotDetailUi.Cook)?.takeIf { !it.cooked }?.let { cook ->
                    val dish = cook.dishes.firstOrNull { it.id == picking?.dishId } ?: return@let null
                    buildRecipePicker(dish, cook.dishes, picking!!.query, kitchen)
                }
                PlanUiState.Week(
                    today = slots.today,
                    weeks = weeks,
                    canLoadMore = slots.weeks < MAX_WEEKS,
                    detail = detail,
                    picker = picker,
                )
            }
        }.stateIn(viewModelScope + dispatcher, startedNowWhileSubscribed(STOP_TIMEOUT_MILLIS), PlanUiState.Loading)

    /** Loads more weeks once the ones shown have all loaded, up to [MAX_WEEKS]. */
    fun onLoadMore() {
        val shown = (uiState.value as? PlanUiState.Week)?.weeks?.size ?: return
        weeks.update { if (shown == it && it < MAX_WEEKS) minOf(it + MORE_WEEKS, MAX_WEEKS) else it }
    }

    /** Opens [slot]'s detail. */
    fun onSlotClick(slot: SlotRef) {
        picking.value = null
        selected.value = slot
    }

    fun onDismissDetail() {
        picking.value = null
        selected.value = null
    }

    /** Opens the recipe picker to swap dish [dishId] of the open meal. */
    fun onPickSwap(dishId: Long) {
        picking.value = Picking(dishId, "")
    }

    fun onPickerQueryChange(query: String) {
        picking.update { it?.copy(query = query) }
    }

    fun onDismissPicker() {
        picking.value = null
    }

    /** Swaps the picker's dish for recipe [recipeId]. */
    fun onSwap(recipeId: Long) {
        val cook = openCook() ?: return
        val dishId = picking.value?.dishId ?: return
        val name = currentKitchen()?.snapshot?.recipe(recipeId)?.name.orEmpty()
        close()
        act {
            when (val result = plan.swapDish(cook.mealId, dishId, recipeId)) {
                is SwapDishResult.Swapped -> PlanMessage.Swapped(name, result.clearedSlots)
                SwapDishResult.RecipeNotFound -> PlanMessage.RecipeGone
                SwapDishResult.NotFound, SwapDishResult.NotPlanned -> PlanMessage.MealGone
            }
        }
    }

    fun onMove(to: SlotRef) {
        val cook = openCook() ?: return
        close()
        act {
            when (val result = plan.moveMeal(cook.mealId, to)) {
                is MoveMealResult.Moved -> PlanMessage.Moved(to, result.clearedSlots)
                is MoveMealResult.SlotTaken -> PlanMessage.SlotTaken
                MoveMealResult.NotFound, MoveMealResult.NotPlanned -> PlanMessage.MealGone
            }
        }
    }

    fun onSetPortions(portions: Int) {
        val cook = openCook() ?: return
        if (portions < 1 || portions == cook.portions) return
        close()
        act {
            when (val result = plan.setPortions(cook.mealId, portions)) {
                is PlanChangeResult.Changed -> PlanMessage.PortionsChanged(portions, result.clearedSlots)
                PlanChangeResult.NotFound, PlanChangeResult.NotPlanned -> PlanMessage.MealGone
            }
        }
    }

    /** Replaces the open meal with a Skip. */
    fun onSkipMeal() {
        val cook = openCook() ?: return
        close()
        act { removed(plan.skipMeal(cook.mealId), PlanMessage::MealSkipped) }
    }

    fun onRemove() {
        val cook = openCook() ?: return
        close()
        act { removed(plan.removeMeal(cook.mealId), PlanMessage::Removed) }
    }

    /** Skips the open empty slot. */
    fun onSkipSlot() {
        val slot = (detail() as? SlotDetailUi.Empty)?.ref ?: return
        close()
        act {
            when (plan.skip(slot)) {
                SkipResult.Skipped -> PlanMessage.SlotSkipped
                is SkipResult.SlotTaken -> PlanMessage.SlotTaken
            }
        }
    }

    fun onClearSkip() {
        val slot = (detail() as? SlotDetailUi.Skip)?.ref ?: return
        close()
        act { if (plan.clearSkip(slot)) PlanMessage.SkipCleared else PlanMessage.SlotTaken }
    }

    /** Empties the open leftovers slot. */
    fun onUnassign() {
        val slot = (detail() as? SlotDetailUi.Leftovers)?.ref ?: return
        close()
        act { if (plan.unassignLeftovers(slot)) PlanMessage.Unassigned else PlanMessage.MealGone }
    }

    /**
     * Fills the open empty slot with meal [mealId]'s leftovers (#36 AC4): the slot's portions, or
     * all the meal has left there when that is fewer.
     */
    fun onAssignLeftovers(mealId: Long) {
        val empty = detail() as? SlotDetailUi.Empty ?: return
        val option = empty.leftovers.firstOrNull { it.mealId == mealId } ?: return
        val portions = option.portions.takeIf { it < empty.portions }
        close()
        act {
            when (plan.assignLeftovers(mealId, listOf(LeftoverAssignment(empty.ref, portions)))) {
                is AssignLeftoversResult.Assigned -> PlanMessage.LeftoversAssigned(option.name, empty.ref)
                AssignLeftoversResult.MealNotFound -> PlanMessage.MealGone
                is AssignLeftoversResult.SlotTaken -> PlanMessage.SlotTaken
                is AssignLeftoversResult.NotAfterCook,
                is AssignLeftoversResult.PastUseBy,
                is AssignLeftoversResult.NotEnoughPortions,
                -> PlanMessage.LeftoversUnavailable
            }
        }
    }

    /**
     * Buys [ingredientId] for the open planned meal instead of the substitute that covers it
     * ([buy]), or goes back to the substitute. The sheet stays open; if the meal went meanwhile
     * it closes and says so.
     */
    fun onSetBuyOriginal(ingredientId: Long, buy: Boolean) {
        val cook = openCook() ?: return
        if (cook.substitutes.none { it.ingredientId == ingredientId }) return
        viewModelScope.launch {
            try {
                grocery.setBuyOriginal(cook.mealId, ingredientId, buy)
            } catch (e: SQLiteException) {
                close()
                _messages.send(PlanMessage.MealGone)
            }
        }
    }

    /** Reports what Add meal planned. */
    fun onMealAdded(added: MealAdded) {
        act { PlanMessage.MealAdded(added.dishes, added.slot, added.leftoverSlots) }
    }

    /** Reports what accepting a Plan my week draft wrote (#37 AC9). */
    fun onWeekAccepted(accepted: WeekAccepted) {
        act { PlanMessage.WeekAccepted(accepted) }
    }

    private fun detail(): SlotDetailUi? = (uiState.value as? PlanUiState.Week)?.detail

    private fun openCook(): SlotDetailUi.Cook? = (detail() as? SlotDetailUi.Cook)?.takeIf { !it.cooked }

    private fun currentKitchen() = kitchenState.state.value

    private fun close() {
        picking.value = null
        selected.value = null
    }

    private fun removed(result: RemoveMealResult, message: (List<SlotRef>) -> PlanMessage): PlanMessage = when (result) {
        is RemoveMealResult.Removed -> message(result.emptiedSlots)
        RemoveMealResult.NotFound, RemoveMealResult.NotPlanned -> PlanMessage.MealGone
    }

    private fun act(block: suspend () -> PlanMessage) {
        viewModelScope.launch { _messages.send(block()) }
    }

    /** Swapping dish [dishId], with the picker's [query]. */
    private data class Picking(val dishId: Long, val query: String)

    /** The leftover [options] for empty [slot]. */
    private data class LeftoverOptions(val slot: SlotRef, val options: List<LeftoverOption>)

    private data class Slots(val today: LocalDate, val weeks: Int, val entries: List<PlanEntry>)

    internal companion object {
        const val INITIAL_WEEKS = 4
        const val MORE_WEEKS = 4
        const val MAX_WEEKS = 52
        private const val DAYS_PER_WEEK = 7
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
