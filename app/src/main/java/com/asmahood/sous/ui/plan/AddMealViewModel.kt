package com.asmahood.sous.ui.plan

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
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.di.DefaultDispatcher
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.plan.LeftoverFill
import com.asmahood.sous.ui.navigation.AddMeal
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
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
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
 * Finishing hands [MealAdded] to the screen in [events]; refusals come as messages.
 */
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

    private val slot = route.slot

    private val form = MutableStateFlow(
        FormInput(
            mainId = route.recipeId,
            sideIds = route.sideRecipeIds.distinct(),
            portions = route.portions?.coerceIn(1, MAX_PORTIONS),
            portionsEdited = route.portions != null,
        ),
    )
    private val leftovers = MutableStateFlow<LeftoversInput?>(null)
    private val _events = Channel<AddMealEvent>(Channel.BUFFERED)

    /** Finishing, once, and messages for a snackbar. */
    val events: Flow<AddMealEvent> = _events.receiveAsFlow()

    init {
        val main = route.recipeId
        if (main != null && route.portions == null) loadDefaultPortions(main)
    }

    val uiState: StateFlow<AddMealUiState> =
        combine(kitchenState.state, form, leftovers) { kitchen, form, leftovers ->
            when {
                kitchen == null -> AddMealUiState.Loading
                leftovers != null -> leftoversState(leftovers, kitchen)
                else -> formState(form, kitchen)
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
                is AddMealResult.Added -> added(result.mealId, listOf(main.name) + sides.map { it.name })
                is AddMealResult.SlotTaken -> refuse(AddMealMessage.SlotTaken)
                AddMealResult.RecipeNotFound -> refuse(AddMealMessage.RecipeGone)
            }
        }
    }

    private suspend fun refuse(message: AddMealMessage) {
        form.update { it.copy(saving = false) }
        _events.send(AddMealEvent.Message(message))
    }

    private suspend fun added(mealId: Long, dishes: List<String>) {
        val fill = plan.suggestLeftoverFill(mealId) ?: LeftoverFill(emptyList(), 0)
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

    data class LeftoverSlotTaken(val slot: SlotRef) : AddMealMessage

    data class BeforeCook(val slot: SlotRef) : AddMealMessage

    data class PastUseBy(val slot: SlotRef, val lastDate: LocalDate) : AddMealMessage

    data class NotEnough(val slot: SlotRef, val available: Int) : AddMealMessage
}
