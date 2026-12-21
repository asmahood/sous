package com.asmahood.sous.ui.plan

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.plan.planWindow
import com.asmahood.sous.di.DefaultDispatcher
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.RecipeTypes
import com.asmahood.sous.ui.navigation.AddMeal
import com.asmahood.sous.ui.navigation.AddToPlan
import com.asmahood.sous.ui.today.startedNowWhileSubscribed
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus

sealed interface AddToPlanUiState {
    data object Loading : AddToPlanUiState

    /** The recipe doesn't exist, or can't be planned (a rub or marinade); the screen leaves. */
    data object Gone : AddToPlanUiState

    /** [recipeName] to plan; [days] of slots from [today] through the end of next week. */
    data class Loaded(val recipeName: String, val type: RecipeType, val today: LocalDate, val days: List<SlotChoiceDay>) :
        AddToPlanUiState
}

/**
 * Add to plan (#36 AC1): the day and slot for recipe [route]'s recipe, picked from the lunches and
 * dinners from today through the end of next week (#372 AC3, [planWindow]). Empty slots are offered; taken ones show what's there. The list
 * follows the plan as it changes and the date from [DayTicker].
 *
 * Picking a slot gives the Add meal route pre-filled with the recipe: as the main, or as a side
 * when it is one ([addMealFor]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AddToPlanViewModel internal constructor(
    private val route: AddToPlan,
    plan: PlanRepository,
    kitchenState: KitchenStateRepository,
    dayTicker: DayTicker,
    dispatcher: CoroutineDispatcher,
) : ViewModel() {

    @Inject constructor(
        savedStateHandle: SavedStateHandle,
        plan: PlanRepository,
        kitchenState: KitchenStateRepository,
        dayTicker: DayTicker,
        @DefaultDispatcher dispatcher: CoroutineDispatcher,
    ) : this(savedStateHandle.toRoute<AddToPlan>(), plan, kitchenState, dayTicker, dispatcher)

    private val slots = dayTicker.days().map { planWindow(it) }.flatMapLatest { window ->
        plan.observeSlots(window.today, window.end).map { window to it }
    }

    val uiState: StateFlow<AddToPlanUiState> =
        combine(slots, kitchenState.state) { (window, entries), kitchen ->
            if (kitchen == null) return@combine AddToPlanUiState.Loading
            val recipe = kitchen.snapshot.recipe(route.recipeId)
            if (recipe == null || recipe.type !in PLANNABLE) return@combine AddToPlanUiState.Gone
            AddToPlanUiState.Loaded(recipe.name, recipe.type, window.today, buildSlotChoices(window.pickableDays(), entries))
        }.stateIn(viewModelScope + dispatcher, startedNowWhileSubscribed(STOP_TIMEOUT_MILLIS), AddToPlanUiState.Loading)

    /**
     * Add meal for [slot] with the recipe pre-filled: a main as the main, with the route's sides,
     * portions and rub or marinade (a composed meal's), a side as a side. Null unless [slot] is
     * shown open.
     */
    fun addMealFor(slot: SlotRef): AddMeal? {
        val state = uiState.value as? AddToPlanUiState.Loaded ?: return null
        val open = state.days.any { day -> listOf(day.lunch, day.dinner).any { it is SlotChoice.Open && it.ref == slot } }
        if (!open) return null
        return when (state.type) {
            RecipeType.SIDE -> AddMeal(slot, sideRecipeIds = listOf(route.recipeId))
            else -> AddMeal(
                slot,
                recipeId = route.recipeId,
                sideRecipeIds = route.sideRecipeIds,
                portions = route.portions,
                seasoningId = route.seasoningId,
                seasoningChosen = route.seasoningChosen,
                sideSeasoningIds = route.sideSeasoningIds,
            )
        }
    }

    internal companion object {
        private val PLANNABLE = RecipeTypes.PLANNABLE
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
