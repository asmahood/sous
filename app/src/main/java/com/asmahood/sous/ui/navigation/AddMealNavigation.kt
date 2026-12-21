package com.asmahood.sous.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.compose.ComposedMeal
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.ui.plan.AddToPlanScreen
import com.asmahood.sous.ui.plan.MealAdded
import java.time.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Add meal's result as a navigation result: what was planned goes back to the screen below Add
// meal (the Plan tab, or where Add to plan was opened from: a recipe's detail or Today), which
// reports it in a snackbar with MealAddedResultEffect. A screen below that doesn't read it just
// ignores it.

private const val MEAL_ADDED_RESULT_KEY = "meal_added_result"

/** Hands [result] (null: nothing to report) to the screen below Add meal and returns to it. */
fun NavController.returnMealAdded(result: MealAdded?) {
    if (result != null) {
        previousBackStackEntry?.savedStateHandle?.set(MEAL_ADDED_RESULT_KEY, Json.encodeToString(MealAddedDto.of(result)))
    }
    popBackStack()
}

/**
 * Calls [onResult] with the meal Add meal returned to this destination, once: the result is
 * cleared as it is delivered, so recomposition or rotation doesn't repeat it.
 */
@Composable
fun NavBackStackEntry.MealAddedResultEffect(onResult: (MealAdded) -> Unit) {
    val handle = savedStateHandle
    val encoded by handle.getStateFlow<String?>(MEAL_ADDED_RESULT_KEY, null).collectAsStateWithLifecycle()
    val currentOnResult by rememberUpdatedState(onResult)
    LaunchedEffect(encoded) {
        val json = encoded ?: return@LaunchedEffect
        handle.remove<String>(MEAL_ADDED_RESULT_KEY)
        currentOnResult(Json.decodeFromString<MealAddedDto>(json).toMealAdded())
    }
}

/**
 * Opens Add to plan for recipe [recipeId] over the current screen (a recipe's detail, Today). The
 * slot it picks opens Add meal in its place, so Add meal returns its result to that screen.
 */
internal fun NavController.openAddToPlan(recipeId: Long) {
    navigate(AddToPlan(recipeId))
}

/**
 * Opens Add to plan for composed meal [meal] (#34 AC6) over Compose: its main, sides, portions and
 * the main's and sides' seasonings ("None this time" included) go on to Add meal.
 */
internal fun NavController.openAddToPlan(meal: ComposedMeal) {
    navigate(AddToPlan(meal.mainId, meal.sideIds, meal.portions, meal.seasoningId, seasoningChosen = true, meal.sideSeasoningList()))
}

/** [ComposedMeal.sideSeasoningIds] as the routes carry them: one per side, in order, 0 for none. */
internal fun ComposedMeal.sideSeasoningList(): List<Long> = sideIds.map { sideSeasoningIds[it] ?: 0L }

/**
 * [sideSeasoningIds] as the routes carry them, read back: side recipe id to its seasoning, glaze or
 * dressing, for each of [sideRecipeIds] that has one (not 0). Empty unless there is one per side.
 */
internal fun sideSeasoningsOf(sideRecipeIds: List<Long>, sideSeasoningIds: List<Long>): Map<Long, Long> {
    if (sideSeasoningIds.size != sideRecipeIds.size) return emptyMap()
    return sideRecipeIds.zip(sideSeasoningIds).filter { (_, seasoningId) -> seasoningId != 0L }.distinctBy { it.first }.toMap()
}

/** The Add to plan route (#36 AC1): picks a slot, then Add meal pre-filled replaces it. */
fun NavGraphBuilder.addToPlanDestination(navController: NavController) {
    composable<AddToPlan> { entry ->
        AddToPlanScreen(
            onBack = dropUnlessResumed { navController.popBackStack() },
            onAddMeal = { route ->
                // Ignored once the entry starts leaving, so a double tap can't open Add meal twice.
                if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    navController.navigate(route) { popUpTo<AddToPlan> { inclusive = true } }
                }
            },
            onGone = { navController.popBackStack() },
        )
    }
}

/** [MealAdded] as saved state: slots as ISO date and meal type name. */
@Serializable
private data class MealAddedDto(val dishes: List<String>, val slot: SlotDto, val leftoverSlots: List<SlotDto>) {
    fun toMealAdded() = MealAdded(dishes, slot.toSlotRef(), leftoverSlots.map { it.toSlotRef() })

    companion object {
        fun of(added: MealAdded) = MealAddedDto(added.dishes, SlotDto.of(added.slot), added.leftoverSlots.map(SlotDto::of))
    }
}

@Serializable
internal data class SlotDto(val date: String, val mealType: String) {
    fun toSlotRef() = SlotRef(LocalDate.parse(date), MealType.valueOf(mealType))

    companion object {
        fun of(slot: SlotRef) = SlotDto(slot.date.toString(), slot.mealType.name)
    }
}
