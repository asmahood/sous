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
import com.asmahood.sous.data.plan.PlanWindow
import com.asmahood.sous.data.plan.planWindow
import com.asmahood.sous.data.plan.RemoveMealResult
import com.asmahood.sous.data.plan.SetSeasoningResult
import com.asmahood.sous.data.plan.SetSlotPortionsResult
import com.asmahood.sous.data.plan.SkipResult
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.plan.SwapDishResult
import com.asmahood.sous.di.DefaultDispatcher
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.pairing.SeasoningOption
import com.asmahood.sous.ui.recipes.seasoningPickerView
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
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
 * The Plan tab (#35): this week and next week of lunch and dinner slots (#372), weeks starting on
 * the locale's first day ([planWindow]), following the date from [DayTicker] so today and the weeks
 * move on at midnight. This week's past days are collapsed behind a row that expands them, read
 * only; meals planned beyond next week are listed under Later. Slots come from the plan as it
 * changes; the shared kitchen state links sessions to their leftovers and finds the prep.
 *
 * A tapped slot opens its detail (#35 AC7), which follows the plan as it changes. Its actions
 * close it, change the plan and report what they did, cleared leftover slots included, in
 * [messages], so the snackbar shows on the plan rather than behind the sheet. Buying the original
 * instead of a substitute (#25 AC4) keeps the sheet open: its line flips in place, offering the
 * way back.
 *
 * A planned meal has a pairing row for its rubbed or marinated main (#38 AC2) and for each seasoned,
 * glazed or dressed side (#364), whose Change opens the seasoning picker for that dish over the sheet. A choice is saved at once and the sheet stays open on it; a
 * marinade it's already too late to marinate long enough raises the too-late warning (#15 AC5).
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

    private val earlierExpanded = MutableStateFlow(false)
    private val selected = MutableStateFlow<SlotRef?>(null)
    private val picking = MutableStateFlow<Picking?>(null)
    /** The meal dish whose seasoning picker is open (a main or side); null while it's closed. */
    private val seasoningPickerFor = MutableStateFlow<Long?>(null)
    private val suitsOnly = MutableStateFlow(true)
    private val tooLate = MutableStateFlow<TooLateUi?>(null)

    /**
     * Too-late meals from an accepted Plan my week draft still to warn about: as the open sheet
     * closes, the next one opens with its warning. Opening another slot drops them.
     */
    private val pendingTooLate = MutableStateFlow<List<TooLateUi>>(emptyList())
    private val slotPortionsPrompt = MutableStateFlow<SlotPortionsPrompt?>(null)
    private val _messages = Channel<PlanMessage>(Channel.BUFFERED)

    /** What each plan change did, once each, for a snackbar. */
    val messages: Flow<PlanMessage> = _messages.receiveAsFlow()

    private val slots = dayTicker.days()
        .map { planWindow(it) }
        .flatMapLatest { window -> plan.observeSlots(window.thisWeek, FAR_FUTURE).map { Slots(window, it) } }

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

    /**
     * The open planned meal's seasoned main or side whose picker is open, its portions and the
     * meal; null while the picker is closed.
     */
    private val pickerRequest: Flow<PickerRequest?> =
        combine(seasoningPickerFor, selected, kitchenState.state) { dishId, ref, kitchen ->
            if (dishId == null || ref == null || kitchen == null) return@combine null
            val snapshot = kitchen.snapshot
            val mealId = snapshot.planSlots
                .firstOrNull { it.date == ref.date && it.mealType == ref.mealType && it.kind == SlotKind.COOK }
                ?.mealId ?: return@combine null
            val meal = snapshot.meals.firstOrNull { it.id == mealId && it.status == MealStatus.PLANNED } ?: return@combine null
            val base = snapshot.dishesOf(mealId)
                .firstOrNull { it.id == dishId && (it.role == DishRole.MAIN || it.role == DishRole.SIDE) }
                ?.recipeId?.let { snapshot.recipe(it) }
            if (base == null || base.seasoning == Seasoning.NONE) return@combine null
            PickerRequest(dishId, base.id, meal.portions, mealId)
        }.distinctUntilChanged()

    /**
     * The picker's options while it's open, in the meal's context: those that suit the main's
     * protein unless suits-only is off, plus all of them to find the one chosen when the filter
     * hides it. Null while it's closed.
     */
    private val pickerOptions: Flow<PickerOptions?> =
        combine(pickerRequest, suitsOnly) { request, only -> request to only }
            .flatMapLatest { (request, only) ->
                when {
                    request == null -> flowOf(null)
                    !only -> kitchenState.observeSeasoningOptions(request.baseId, request.portions, suitsOnly = false, request.mealId)
                        .map { PickerOptions(request.dishId, false, it, it) }
                    else -> combine(
                        kitchenState.observeSeasoningOptions(request.baseId, request.portions, suitsOnly = true, request.mealId),
                        kitchenState.observeSeasoningOptions(request.baseId, request.portions, suitsOnly = false, request.mealId),
                    ) { suiting, all -> PickerOptions(request.dishId, true, suiting, all) }
                }
            }
            .onStart { emit(null) }

    /**
     * What opens over the sheet: the swap picker, the seasoning picker's options, the too-late
     * warning and what a portions change asks; and whether this week's past days are expanded.
     */
    private val overlays: Flow<Overlays> =
        combine(picking, pickerOptions, tooLate, slotPortionsPrompt, earlierExpanded, ::Overlays)

    val uiState: StateFlow<PlanUiState> =
        combine(slots, kitchenState.state, selected, overlays, leftoverOptions) { slots, kitchen, selected, overlays, leftovers ->
            if (kitchen == null) {
                PlanUiState.Loading
            } else {
                val days = buildPlanDays(slots.window, slots.entries, kitchen)
                val detail = selected?.let { ref ->
                    val options = leftovers?.takeIf { it.slot == ref }?.options.orEmpty()
                    buildSlotDetail(ref, days, slots.entries, kitchen, options)
                }
                val picking = overlays.picking
                val planned = (detail as? SlotDetailUi.Cook)?.takeIf { !it.cooked }
                val picker = planned?.let { cook ->
                    val dish = cook.dishes.firstOrNull { it.id == picking?.dishId } ?: return@let null
                    buildRecipePicker(dish, cook.dishes, picking!!.query, kitchen)
                }
                val seasoningPicker = overlays.options?.let { options ->
                    planned?.pairings?.firstOrNull { it.dishId == options.dishId }?.let { p ->
                        seasoningPickerView(p.kind, p.protein, options.suitsOnly, options.suiting, options.all, p.recipeId)
                    }
                }
                PlanUiState.Week(
                    today = slots.window.today,
                    weeks = days.weeks,
                    earlier = days.earlier,
                    earlierExpanded = overlays.earlierExpanded,
                    later = days.later,
                    detail = detail,
                    picker = picker,
                    seasoningPicker = seasoningPicker,
                    tooLate = overlays.tooLate?.takeIf { planned != null && it.slot == planned.ref },
                    slotPortionsPrompt = overlays.slotPortionsPrompt?.takeIf { detail != null && it.slot == detail.ref },
                )
            }
        }.stateIn(viewModelScope + dispatcher, startedNowWhileSubscribed(STOP_TIMEOUT_MILLIS), PlanUiState.Loading)

    /** Expands or collapses this week's past days (#372 AC2). */
    fun onToggleEarlier() {
        earlierExpanded.update { !it }
    }

    /** Opens [slot]'s detail. */
    fun onSlotClick(slot: SlotRef) {
        pendingTooLate.value = emptyList()
        close()
        selected.value = slot
    }

    fun onDismissDetail() = close()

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

    /**
     * Sets the portions eaten at the open Empty, planned Cook or uneaten Leftovers slot (#39 AC1),
     * or back to the default when [portions] is null. The sheet stays open on the slot. A meal that
     * now cooks fewer portions than are eaten asks to cook more (AC2); leftover slots no longer
     * covered are warned about (AC3).
     */
    fun onSetSlotPortions(portions: Int?) {
        val detail = detail() ?: return
        val current = detail.editablePortions() ?: return
        when {
            portions == null -> if (!current.overridden) return
            portions < 1 || portions == current.portions -> return
        }
        val ref = detail.ref
        val dishes = when (detail) {
            is SlotDetailUi.Cook -> detail.dishes.map { it.name }
            is SlotDetailUi.Leftovers -> detail.dishes
            else -> emptyList()
        }
        slotPortionsPrompt.value = null
        viewModelScope.launch {
            val result = try {
                plan.setSlotPortions(ref, portions)
            } catch (e: SQLiteException) {
                close()
                _messages.send(PlanMessage.SaveFailed)
                return@launch
            }
            when (result) {
                is SetSlotPortionsResult.Set -> {
                    if (selected.value != ref) return@launch
                    val cook = result.cook
                    slotPortionsPrompt.value = when {
                        cook != null && cook.fewerThanEaten ->
                            SlotPortionsPrompt.ScaleCook(ref, cook.mealId, cook.cooks, cook.eaten, result.uncoveredSlots)
                        result.uncoveredSlots.isNotEmpty() -> SlotPortionsPrompt.Uncovered(ref, dishes, result.uncoveredSlots)
                        else -> null
                    }
                }
                SetSlotPortionsResult.InPast, SetSlotPortionsResult.NotEditable -> {
                    close()
                    _messages.send(PlanMessage.SlotTaken)
                }
            }
        }
    }

    /** Cook what's eaten: the scale prompt's yes (#39 AC2). Closes the sheet and reports it. */
    fun onScaleCook() {
        val prompt = slotPortionsPrompt.value as? SlotPortionsPrompt.ScaleCook ?: return
        close()
        viewModelScope.launch {
            val message = try {
                when (val result = plan.setPortions(prompt.mealId, prompt.eaten)) {
                    is PlanChangeResult.Changed -> PlanMessage.PortionsChanged(prompt.eaten, result.clearedSlots)
                    PlanChangeResult.NotFound, PlanChangeResult.NotPlanned -> PlanMessage.MealGone
                }
            } catch (e: SQLiteException) {
                PlanMessage.SaveFailed
            }
            _messages.send(message)
        }
    }

    /** Keeps the portions cooked, or closes the leftovers warning; the sheet stays open. */
    fun onDismissSlotPortionsPrompt() {
        slotPortionsPrompt.value = null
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

    /** A pairing row's Change: opens the seasoning picker for the open planned meal's dish [dishId] (its main or a side). */
    fun onOpenSeasoningPicker(dishId: Long) {
        if (openCook()?.pairings?.none { it.dishId == dishId } != false) return
        tooLate.value = null
        seasoningPickerFor.value = dishId
    }

    fun onDismissSeasoningPicker() {
        seasoningPickerFor.value = null
    }

    /** The picker's switch: only those that suit the dish's protein ([only]), or all of them. */
    fun onSuitsOnlyChange(only: Boolean) {
        suitsOnly.value = only
    }

    /**
     * The picker's choice for the open planned meal's dish: rub, marinade, seasoning, glaze or
     * dressing [recipeId], or "None this time" when null (#38 AC2, #364). The sheet stays open on
     * the meal; leftover slots the change empties are reported, and a marinade too late to
     * marinate long enough raises the warning.
     */
    fun onChooseSeasoning(recipeId: Long?) {
        val cook = openCook() ?: return
        // The open picker's dish; with none open (the too-late warning's Keep path), the main's.
        val open = seasoningPickerFor.value
        val pairing = cook.pairings.firstOrNull { if (open == null) it.forDishId == null else it.dishId == open } ?: return
        seasoningPickerFor.value = null
        val name = recipeId?.let { currentKitchen()?.snapshot?.recipe(it)?.name }.orEmpty()
        viewModelScope.launch {
            val result = try {
                plan.setSeasoning(cook.mealId, recipeId, forDishId = pairing.forDishId)
            } catch (e: SQLiteException) {
                close()
                _messages.send(PlanMessage.MealGone)
                return@launch
            }
            when (result) {
                is SetSeasoningResult.Set -> {
                    result.tooLate?.let { tooLate.value = TooLateUi(name, it.marinateMinHours, cook.ref) }
                    if (result.clearedSlots.isNotEmpty()) _messages.send(PlanMessage.SeasoningChanged(result.clearedSlots))
                }
                SetSeasoningResult.MealNotFound, SetSeasoningResult.NotPlanned -> {
                    close()
                    _messages.send(PlanMessage.MealGone)
                }
                SetSeasoningResult.RecipeNotFound -> _messages.send(PlanMessage.RecipeGone)
                SetSeasoningResult.NotApplicable -> Unit
            }
        }
    }

    /** Keep it: the too-late marinade stays. Also clears it once the screen took Another day. */
    fun onDismissTooLate() {
        tooLate.value = null
    }

    /** Another marinade: back to the picker. */
    fun onTooLateOtherMarinade() {
        tooLate.value = null
        seasoningPickerFor.value = openCook()?.pairings?.firstOrNull { it.forDishId == null }?.dishId
    }

    /** Reports what Add meal planned. */
    fun onMealAdded(added: MealAdded) {
        act { PlanMessage.MealAdded(added.dishes, added.slot, added.leftoverSlots) }
    }

    /** Reports what accepting a Plan my week draft wrote (#37 AC9). */
    fun onWeekAccepted(accepted: WeekAccepted) {
        act { PlanMessage.WeekAccepted(accepted) }
        if (accepted.tooLate.isEmpty()) return
        pendingTooLate.value = accepted.tooLate
        close()
    }

    /**
     * Opens the next too-late meal from an accepted week with its warning (#15 AC5), which then
     * offers another day, another marinade or keeping it, as when the marinade is chosen here.
     */
    private fun showNextTooLate() {
        val next = pendingTooLate.value.firstOrNull() ?: return
        pendingTooLate.value = pendingTooLate.value.drop(1)
        selected.value = next.slot
        tooLate.value = next
    }

    private fun detail(): SlotDetailUi? = (uiState.value as? PlanUiState.Week)?.detail

    private fun openCook(): SlotDetailUi.Cook? = (detail() as? SlotDetailUi.Cook)?.takeIf { !it.cooked }

    private fun currentKitchen() = kitchenState.state.value

    private fun close() {
        picking.value = null
        seasoningPickerFor.value = null
        tooLate.value = null
        slotPortionsPrompt.value = null
        selected.value = null
        showNextTooLate()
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

    /** The seasoning picker's subject: meal dish [dishId], recipe [baseId], at [portions] for planned meal [mealId]. */
    private data class PickerRequest(val dishId: Long, val baseId: Long, val portions: Int, val mealId: Long)

    /** The picker's options for meal dish [dishId]: [suiting] its protein when [suitsOnly], and [all] of them. */
    private data class PickerOptions(
        val dishId: Long,
        val suitsOnly: Boolean,
        val suiting: List<SeasoningOption>,
        val all: List<SeasoningOption>,
    )

    private data class Overlays(
        val picking: Picking?,
        val options: PickerOptions?,
        val tooLate: TooLateUi?,
        val slotPortionsPrompt: SlotPortionsPrompt?,
        val earlierExpanded: Boolean,
    )

    /** The leftover [options] for empty [slot]. */
    private data class LeftoverOptions(val slot: SlotRef, val options: List<LeftoverOption>)

    private data class Slots(val window: PlanWindow, val entries: List<PlanEntry>)

    internal companion object {
        /** Past any date a meal is planned for: the Later list reads the plan up to it. */
        private val FAR_FUTURE: LocalDate = LocalDate.of(9999, 12, 31)
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
