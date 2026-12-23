package com.asmahood.sous.ui.plan

import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.plan.AddMealResult
import com.asmahood.sous.data.plan.AssignLeftoversResult
import com.asmahood.sous.data.plan.LeftoverAssignment
import com.asmahood.sous.data.plan.LeftoverOption
import com.asmahood.sous.data.plan.MoveMealResult
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.plan.SetSeasoningResult
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.plan.planWindow
import com.asmahood.sous.di.DefaultDispatcher
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.pairing.MarinadeTiming
import com.asmahood.sous.engine.pairing.SeasoningOption
import com.asmahood.sous.engine.plan.LeftoverFill
import com.asmahood.sous.ui.navigation.AddMeal
import com.asmahood.sous.ui.recipes.seasoningPickerView
import com.asmahood.sous.ui.today.startedNowWhileSubscribed
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/**
 * Add meal (#36 AC1-AC3) for the empty slot of [route], pre-filled from it.
 *
 * First the meal: a main and optional sides found by search, and the portions to cook, which
 * follow the main's default ([PlanRepository.defaultPortions]) until they are changed by hand.
 * Saving plans it with [PlanRepository.addMeal]. If it then has leftover portions, the suggested
 * fill is offered to accept, or the slots are picked by hand, each slot that can't take them
 * disabled with the reason, and the portions not yet given to a slot counted. Leaving that step
 * keeps the meal and leaves its leftovers unassigned.
 *
 * A rub or marinade chosen before Add meal ([AddMeal.seasoningChosen], a composed meal's, #34)
 * replaces the one [PlanRepository.addMeal] pre-selects as soon as the meal is saved.
 *
 * A marinade for the meal that it's already too late to marinate long enough (#15 AC5) is warned about before the leftovers: the meal can move to another slot where there's time,
 * take another marinade from the seasoning picker (warned again if that one is late too), or keep
 * it anyway.
 *
 * Finishing hands [MealAdded] to the screen in [events]; refusals come as messages.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class AddMealViewModel internal constructor(
    private val route: AddMeal,
    private val plan: PlanRepository,
    private val kitchenState: KitchenStateRepository,
    dispatcher: CoroutineDispatcher,
) : ViewModel() {

    @Inject constructor(
        savedStateHandle: SavedStateHandle,
        plan: PlanRepository,
        kitchenState: KitchenStateRepository,
        @DefaultDispatcher dispatcher: CoroutineDispatcher,
    ) : this(savedStateHandle.toRoute<AddMeal>(), plan, kitchenState, dispatcher)

    /** The meal's slot: the route's, until a too-late meal is moved. */
    private val cookSlot = MutableStateFlow(route.slot)
    private val slot: SlotRef get() = cookSlot.value

    private val form = MutableStateFlow(
        FormInput(
            mainId = route.recipeId,
            sideIds = route.sideRecipeIds.distinct(),
            portions = route.portions?.coerceIn(1, MAX_PORTIONS),
            portionsEdited = route.portions != null,
        ),
    )
    private val leftovers = MutableStateFlow<LeftoversInput?>(null)
    private val tooLate = MutableStateFlow<TooLateInput?>(null)
    private val _events = Channel<AddMealEvent>(Channel.BUFFERED)

    /** Finishing, once, and messages for a snackbar. */
    val events: Flow<AddMealEvent> = _events.receiveAsFlow()

    init {
        val main = route.recipeId
        if (main != null && route.portions == null) loadDefaultPortions(main)
    }

    /** The seasoning picker's options while the too-late step has it open; null otherwise. */
    private val pickerOptions: Flow<PickerOptions?> =
        tooLate.map { input -> input?.takeIf { it.view == TooLateView.PICKER }?.let { PickerRequest(it.baseId, it.portions, it.mealId, it.suitsOnly) } }
            .distinctUntilChanged()
            .flatMapLatest { request ->
                when {
                    request == null -> flowOf(null)
                    !request.suitsOnly -> kitchenState.observeSeasoningOptions(request.baseId, request.portions, suitsOnly = false, request.mealId)
                        .map { PickerOptions(false, it, it) }
                    else -> combine(
                        kitchenState.observeSeasoningOptions(request.baseId, request.portions, suitsOnly = true, request.mealId),
                        kitchenState.observeSeasoningOptions(request.baseId, request.portions, suitsOnly = false, request.mealId),
                    ) { suiting, all -> PickerOptions(true, suiting, all) }
                }
            }

    private val tooLateStep: Flow<Pair<TooLateInput?, PickerOptions?>> =
        combine(tooLate, pickerOptions) { input, options -> input to options.takeIf { input?.view == TooLateView.PICKER } }

    val uiState: StateFlow<AddMealUiState> =
        combine(kitchenState.state, form, leftovers, cookSlot, tooLateStep) { kitchen, form, leftovers, _, (late, options) ->
            when {
                kitchen == null -> AddMealUiState.Loading
                leftovers != null -> leftoversState(leftovers, kitchen)
                else -> formState(form, kitchen).withTooLate(late, options, kitchen)
            }
        }.stateIn(viewModelScope + dispatcher, startedNowWhileSubscribed(STOP_TIMEOUT_MILLIS), AddMealUiState.Loading)

    // ---- The meal ----

    fun onPickMain() = form.update { it.copy(picking = Picking(DishRole.MAIN, "")) }

    fun onAddSide() = form.update { it.copy(picking = Picking(DishRole.SIDE, "")) }

    fun onPickerQueryChange(query: String) = form.update { it.copy(picking = it.picking?.copy(query = query)) }

    fun onDismissPicker() = form.update { it.copy(picking = null) }

    /** Takes recipe [recipeId] as the main or a side, as the open picker is for. */
    fun onPick(recipeId: Long) {
        val role = form.value.picking?.role ?: return
        if (role == DishRole.MAIN) {
            form.update { it.copy(mainId = recipeId, picking = null) }
            if (!form.value.portionsEdited) loadDefaultPortions(recipeId)
        } else {
            form.update { it.copy(sideIds = (it.sideIds + recipeId).distinct(), picking = null) }
        }
    }

    fun onRemoveSide(recipeId: Long) = form.update { it.copy(sideIds = it.sideIds - recipeId) }

    fun onPortionsChange(portions: Int) =
        form.update { it.copy(portions = portions.coerceIn(1, MAX_PORTIONS), portionsEdited = true) }

    fun onSave() {
        val state = uiState.value as? AddMealUiState.Form ?: return
        val main = state.main ?: return
        if (state.saving) return
        val sides = state.sides
        val portions = form.value.portions
        form.update { it.copy(saving = true) }
        viewModelScope.launch {
            when (val result = plan.addMeal(slot, main.id, sides.map { it.id }, portions)) {
                is AddMealResult.Added -> {
                    val dishes = listOf(main.name) + sides.map { it.name }
                    if (route.seasoningChosen) applyChosenSideSeasonings(result)
                    if (route.seasoningChosen && route.seasoningId != result.seasoningId) {
                        applyChosenSeasoning(result, main.id, dishes)
                    } else {
                        checkTooLate(result.mealId, dishes, main.id, result.portions, result.seasoningId, result.tooLate)
                    }
                }
                is AddMealResult.SlotTaken -> refuse(AddMealMessage.SlotTaken)
                AddMealResult.RecipeNotFound -> refuse(AddMealMessage.RecipeGone)
            }
        }
    }

    /**
     * Gives each side of meal [added] the route's chosen seasoning, glaze or dressing (a composed
     * meal's, #364; "None this time" included) where it differs from the one
     * [PlanRepository.addMeal] pre-selected. A side that can't take it keeps the pre-selected one;
     * glazes and dressings have no lead time, so there is nothing to warn about.
     */
    private suspend fun applyChosenSideSeasonings(added: AddMealResult.Added) {
        if (route.sideSeasoningIds.size != route.sideRecipeIds.size) return
        route.sideRecipeIds.zip(route.sideSeasoningIds).forEach { (sideId, chosenId) ->
            val dishId = added.sideDishIds[sideId] ?: return@forEach
            val chosen = chosenId.takeIf { it > 0 }
            if (chosen == added.sideSeasoningIds[sideId]) return@forEach
            try {
                plan.setSeasoning(added.mealId, chosen, forDishId = dishId)
            } catch (e: SQLiteException) {
                _events.send(AddMealEvent.Message(AddMealMessage.SaveFailed))
                return
            }
        }
    }

    /**
     * Gives meal [added] the route's chosen rub or marinade (a composed meal's, "None this time"
     * included) in place of the one [PlanRepository.addMeal] pre-selected, then checks it's not too
     * late. If it can't be set, the meal keeps the pre-selected one, checked the same way.
     */
    private suspend fun applyChosenSeasoning(added: AddMealResult.Added, mainId: Long, dishes: List<String>) {
        val chosen = route.seasoningId
        val result = try {
            plan.setSeasoning(added.mealId, chosen)
        } catch (e: SQLiteException) {
            _events.send(AddMealEvent.Message(AddMealMessage.SaveFailed))
            null
        }
        when (result) {
            is SetSeasoningResult.Set -> checkTooLate(added.mealId, dishes, mainId, added.portions, chosen, result.tooLate)
            SetSeasoningResult.MealNotFound, SetSeasoningResult.NotPlanned -> mealGone()
            SetSeasoningResult.RecipeNotFound -> {
                _events.send(AddMealEvent.Message(AddMealMessage.RecipeGone))
                checkTooLate(added.mealId, dishes, mainId, added.portions, added.seasoningId, added.tooLate)
            }
            // The main is no longer rubbed or marinated, or the save failed: as planned.
            SetSeasoningResult.NotApplicable, null ->
                checkTooLate(added.mealId, dishes, mainId, added.portions, added.seasoningId, added.tooLate)
        }
    }

    /**
     * Meal [mealId] is planned with rub or marinade [seasoningId]: warns first if it's a marinade
     * already too late to marinate ([late]), else goes on to the leftovers.
     */
    private suspend fun checkTooLate(mealId: Long, dishes: List<String>, mainId: Long, portions: Int, seasoningId: Long?, late: MarinadeTiming?) {
        if (late == null) {
            added(mealId, dishes)
        } else {
            tooLate.value = TooLateInput(
                mealId = mealId,
                dishes = dishes,
                baseId = mainId,
                portions = portions,
                selected = seasoningId,
                warning = TooLateUi(recipeName(late.marinadeId), late.marinateMinHours, slot),
            )
        }
    }

    // ---- Too late to marinate ----

    /** Keep it: the marinade stays, and planning goes on to the leftovers. */
    fun onTooLateKeep() {
        val input = tooLate.value ?: return
        tooLate.value = null
        viewModelScope.launch { added(input.mealId, input.dishes) }
    }

    /** Another day: the slots the meal can move to with time to marinate. */
    fun onTooLateMove() = tooLate.update { it?.copy(view = TooLateView.MOVE) }

    /** Another marinade: the seasoning picker for the meal. */
    fun onTooLateOtherMarinade() = tooLate.update { it?.copy(view = TooLateView.PICKER) }

    /** Back from the picker or the slots to the warning. */
    fun onDismissTooLateChoice() = tooLate.update { it?.copy(view = TooLateView.WARNING) }

    fun onSuitsOnlyChange(only: Boolean) = tooLate.update { it?.copy(suitsOnly = only) }

    /** Moves the meal to [to], then goes on to its leftovers from there. */
    fun onMoveTo(to: SlotRef) {
        val input = tooLate.value?.takeIf { it.view == TooLateView.MOVE } ?: return
        tooLate.value = input.copy(view = TooLateView.WARNING, busy = true)
        viewModelScope.launch {
            val result = try {
                plan.moveMeal(input.mealId, to)
            } catch (e: SQLiteException) {
                saveFailed(input)
                return@launch
            }
            when (result) {
                is MoveMealResult.Moved -> {
                    cookSlot.value = to
                    tooLate.value = null
                    added(input.mealId, input.dishes)
                }
                is MoveMealResult.SlotTaken -> {
                    tooLate.value = input.copy(view = TooLateView.MOVE)
                    _events.send(AddMealEvent.Message(AddMealMessage.SlotTaken))
                }
                MoveMealResult.NotFound, MoveMealResult.NotPlanned -> mealGone()
            }
        }
    }

    /**
     * The picker's choice: rub or marinade [recipeId], or "None this time" when null. Saved to the
     * meal; if it's too late as well the warning shows again, else planning goes on.
     */
    fun onChooseSeasoning(recipeId: Long?) {
        val input = tooLate.value?.takeIf { it.view == TooLateView.PICKER } ?: return
        tooLate.value = input.copy(view = TooLateView.WARNING, busy = true)
        viewModelScope.launch {
            val result = try {
                plan.setSeasoning(input.mealId, recipeId)
            } catch (e: SQLiteException) {
                saveFailed(input)
                return@launch
            }
            when (result) {
                is SetSeasoningResult.Set -> {
                    val late = result.tooLate
                    if (late != null) {
                        tooLate.value = input.copy(
                            view = TooLateView.WARNING,
                            selected = recipeId,
                            warning = TooLateUi(recipeName(late.marinadeId), late.marinateMinHours, slot),
                        )
                    } else {
                        tooLate.value = null
                        added(input.mealId, input.dishes)
                    }
                }
                SetSeasoningResult.RecipeNotFound -> {
                    tooLate.value = input.copy(view = TooLateView.WARNING)
                    _events.send(AddMealEvent.Message(AddMealMessage.RecipeGone))
                }
                // The main is no longer rubbed or marinated: nothing to warn about.
                SetSeasoningResult.NotApplicable -> {
                    tooLate.value = null
                    added(input.mealId, input.dishes)
                }
                SetSeasoningResult.MealNotFound, SetSeasoningResult.NotPlanned -> mealGone()
            }
        }
    }

    /** A too-late choice couldn't be saved: back to where it was made ([input]), and say so. */
    private suspend fun saveFailed(input: TooLateInput) {
        tooLate.value = input.copy(busy = false)
        _events.send(AddMealEvent.Message(AddMealMessage.SaveFailed))
    }

    private suspend fun mealGone() {
        tooLate.value = null
        _events.send(AddMealEvent.Message(AddMealMessage.MealGone))
        finish(null)
    }

    private fun recipeName(id: Long): String = kitchenState.state.value?.snapshot?.recipe(id)?.name.orEmpty()

    private suspend fun refuse(message: AddMealMessage) {
        form.update { it.copy(saving = false) }
        _events.send(AddMealEvent.Message(message))
    }

    private suspend fun added(mealId: Long, dishes: List<String>) {
        val today = kitchenState.state.filterNotNull().first().today
        val fill = (plan.suggestLeftoverFill(mealId) ?: LeftoverFill(emptyList(), 0)).within(planWindow(today).end)
        val total = fill.slots.sumOf { it.portions } + fill.unassigned
        if (total <= 0) {
            finish(MealAdded(dishes, slot, emptyList()))
        } else {
            leftovers.value = LeftoversInput(mealId, dishes, total, fill)
        }
    }

    private fun loadDefaultPortions(mainId: Long) {
        viewModelScope.launch {
            val portions = plan.defaultPortions(slot.mealType, mainId) ?: return@launch
            form.update { if (it.portionsEdited || it.mainId != mainId) it else it.copy(portions = portions) }
        }
    }

    // ---- Leftovers ----

    /** Assigns the leftovers to the suggested slots. */
    fun onAcceptSuggestion() {
        val input = leftovers.value ?: return
        if (input.saving || input.fill.slots.isEmpty()) return
        assign(input, input.fill.slots.map { SlotRef(it.date, it.mealType) })
    }

    /** Picks the slots by hand, starting from the suggestion. */
    fun onPickSlots() {
        val input = leftovers.value ?: return
        leftovers.value = input.copy(picking = true, ticked = input.fill.slots.map { SlotRef(it.date, it.mealType) }.toSet())
        loadEligible(input.mealId)
    }

    /** Back from picking to the suggestion. */
    fun onDismissPick() = leftovers.update { it?.copy(picking = false) }

    fun onToggleSlot(ref: SlotRef) {
        val row = ((uiState.value as? AddMealUiState.Leftovers)?.pick?.rows ?: return).firstOrNull { it.ref == ref } ?: return
        if (row.disabled != null) return
        leftovers.update { it?.copy(ticked = if (row.checked) it.ticked - ref else it.ticked + ref) }
    }

    /** Assigns the leftovers to the ticked slots. */
    fun onAssign() {
        val input = leftovers.value ?: return
        val pick = (uiState.value as? AddMealUiState.Leftovers)?.pick ?: return
        if (input.saving || !pick.canAssign) return
        assign(input, pick.rows.filter { it.checked }.map { it.ref })
    }

    /** Leaves the leftovers unassigned; the meal stays planned. */
    fun onNotNow() {
        val input = leftovers.value ?: return
        viewModelScope.launch { finish(MealAdded(input.dishes, slot, emptyList())) }
    }

    private fun assign(input: LeftoversInput, slots: List<SlotRef>) {
        leftovers.value = input.copy(saving = true)
        viewModelScope.launch {
            val message = when (val result = plan.assignLeftovers(input.mealId, slots.map { LeftoverAssignment(it) })) {
                is AssignLeftoversResult.Assigned -> {
                    finish(MealAdded(input.dishes, slot, result.slots.map { SlotRef(it.date, it.mealType) }))
                    return@launch
                }
                AssignLeftoversResult.MealNotFound -> {
                    _events.send(AddMealEvent.Message(AddMealMessage.MealGone))
                    finish(null)
                    return@launch
                }
                is AssignLeftoversResult.SlotTaken -> AddMealMessage.LeftoverSlotTaken(result.slot)
                is AssignLeftoversResult.NotAfterCook -> AddMealMessage.BeforeCook(result.slot)
                is AssignLeftoversResult.PastUseBy -> AddMealMessage.PastUseBy(result.slot, result.lastDate)
                is AssignLeftoversResult.NotEnoughPortions -> AddMealMessage.NotEnough(result.slot, result.available)
            }
            // Show the slots as they are now, with what was picked (or suggested) still ticked.
            leftovers.update { it?.copy(saving = false, picking = true, ticked = slots.toSet()) }
            loadEligible(input.mealId)
            _events.send(AddMealEvent.Message(message))
        }
    }

    /** Asks the plan which slots of the window the leftovers of meal [mealId] can fill. */
    private fun loadEligible(mealId: Long) {
        leftovers.update { it?.copy(eligible = null) }
        viewModelScope.launch {
            val kitchen = kitchenState.state.filterNotNull().first()
            val occupied = kitchen.snapshot.planSlots.mapTo(HashSet()) { SlotRef(it.date, it.mealType) }
            val eligible = leftoverWindow(slot, kitchen)
                .filter { it.isAfter(slot) && !it.date.isBefore(kitchen.today) && it !in occupied }
                .mapNotNull { ref -> plan.leftoverOptions(ref).firstOrNull { it.mealId == mealId }?.let { ref to it } }
                .toMap()
            leftovers.update { if (it?.mealId == mealId) it.copy(eligible = eligible) else it }
        }
    }

    private suspend fun finish(result: MealAdded?) {
        _events.send(AddMealEvent.Finished(result))
    }

    // ---- State ----

    private fun formState(form: FormInput, kitchen: KitchenState): AddMealUiState.Form {
        val snapshot = kitchen.snapshot
        fun option(id: Long) = snapshot.recipe(id)?.let { RecipeOptionUi(it.id, it.name, kitchen.matches[it.id]?.bucket) }
        val main = form.mainId?.let(::option)
        val sides = form.sideIds.mapNotNull(::option)
        val eatsHere = snapshot.portionsFor(slot.date, slot.mealType)
        val picker = form.picking?.let { picking ->
            val (type, exclude) = when (picking.role) {
                DishRole.MAIN -> RecipeType.MAIN to setOfNotNull(form.mainId)
                else -> RecipeType.SIDE to form.sideIds.toSet()
            }
            AddMealPickerUi(picking.role, picking.query, recipeOptions(type, exclude, picking.query, kitchen))
        }
        return AddMealUiState.Form(
            slot = slot,
            today = kitchen.today,
            main = main,
            sides = sides,
            portions = form.portions ?: eatsHere,
            eatsHere = eatsHere,
            picker = picker,
            saving = form.saving,
        )
    }

    /**
     * The form with the too-late step over it: the warning, or the picker with its [options], or
     * the slots to move to: empty, from today through the end of next week (#372 AC3), and with
     * time to marinate.
     */
    private fun AddMealUiState.Form.withTooLate(input: TooLateInput?, options: PickerOptions?, kitchen: KitchenState): AddMealUiState.Form {
        if (input == null) return this
        val snapshot = kitchen.snapshot
        val base = snapshot.recipe(input.baseId)
        val marinade = input.selected?.let { snapshot.recipe(it) }
        return copy(
            saving = true,
            tooLate = input.warning.takeIf { input.view == TooLateView.WARNING && !input.busy },
            seasoningPicker = if (input.view == TooLateView.PICKER && base != null && options != null) {
                seasoningPickerView(
                    base.seasoning,
                    base.mainProtein?.takeIf { it != Protein.NONE },
                    options.suitsOnly,
                    options.suiting,
                    options.all,
                    input.selected,
                )
            } else {
                null
            },
            moveTargets = if (input.view == TooLateView.MOVE) {
                val taken = snapshot.planSlots.mapTo(HashSet()) { SlotRef(it.date, it.mealType) }
                planWindow(kitchen.today).pickableDays().flatMap { date -> MealType.entries.map { SlotRef(date, it) } }
                    .filter { it !in taken }
                    .filter { ref ->
                        marinade == null || base == null ||
                            MarinadeTiming.of(snapshot.settings, snapshot.zone, ref.date, ref.mealType, marinade, base)
                                ?.tooLate(snapshot.now) != true
                    }
            } else {
                null
            },
        )
    }

    private fun leftoversState(input: LeftoversInput, kitchen: KitchenState) = AddMealUiState.Leftovers(
        slot = slot,
        today = kitchen.today,
        mealId = input.mealId,
        dishes = input.dishes,
        total = input.total,
        suggestion = input.fill.slots.map { LeftoverSlotUi(SlotRef(it.date, it.mealType), it.portions) },
        suggestionUnassigned = input.fill.unassigned,
        pick = if (input.picking) buildLeftoverPick(slot, input.total, kitchen, input.eligible, input.ticked) else null,
        saving = input.saving,
    )

    /** The meal as picked; [portions] null until the default loads or they are set. */
    private data class FormInput(
        val mainId: Long?,
        val sideIds: List<Long>,
        val portions: Int?,
        val portionsEdited: Boolean,
        val picking: Picking? = null,
        val saving: Boolean = false,
    )

    private data class Picking(val role: DishRole, val query: String)

    private data class LeftoversInput(
        val mealId: Long,
        val dishes: List<String>,
        val total: Int,
        val fill: LeftoverFill,
        val picking: Boolean = false,
        val ticked: Set<SlotRef> = emptySet(),
        val eligible: Map<SlotRef, LeftoverOption>? = null,
        val saving: Boolean = false,
    )

    /** Where the too-late step is: the warning, the seasoning picker, or the slots to move to. */
    private enum class TooLateView { WARNING, PICKER, MOVE }

    /**
     * Meal [mealId] ([dishes]) with main [baseId] at [portions] was planned with marinade
     * [selected], too late to marinate ([warning]). [busy] while a choice is being saved.
     */
    private data class TooLateInput(
        val mealId: Long,
        val dishes: List<String>,
        val baseId: Long,
        val portions: Int,
        val selected: Long?,
        val warning: TooLateUi,
        val view: TooLateView = TooLateView.WARNING,
        val suitsOnly: Boolean = true,
        val busy: Boolean = false,
    )

    private data class PickerRequest(val baseId: Long, val portions: Int, val mealId: Long, val suitsOnly: Boolean)

    private data class PickerOptions(val suitsOnly: Boolean, val suiting: List<SeasoningOption>, val all: List<SeasoningOption>)

    internal companion object {
        const val MAX_PORTIONS = 99
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

sealed interface AddMealEvent {
    /** Done: [result] is what was planned, null if the meal went meanwhile. */
    data class Finished(val result: MealAdded?) : AddMealEvent

    data class Message(val message: AddMealMessage) : AddMealEvent
}

/** Why Add meal couldn't do what was asked; nothing changed. */
sealed interface AddMealMessage {
    /** The slot was filled meanwhile. */
    data object SlotTaken : AddMealMessage

    /** The main or a side was deleted meanwhile. */
    data object RecipeGone : AddMealMessage

    /** The meal was removed meanwhile. */
    data object MealGone : AddMealMessage

    /** A change couldn't be saved; nothing changed. */
    data object SaveFailed : AddMealMessage

    data class LeftoverSlotTaken(val slot: SlotRef) : AddMealMessage

    data class BeforeCook(val slot: SlotRef) : AddMealMessage

    data class PastUseBy(val slot: SlotRef, val lastDate: LocalDate) : AddMealMessage

    data class NotEnough(val slot: SlotRef, val available: Int) : AddMealMessage
}
