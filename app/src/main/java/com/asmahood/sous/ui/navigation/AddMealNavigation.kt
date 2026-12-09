package com.asmahood.sous.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.ui.plan.MealAdded
import java.time.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Add meal's result as a navigation result: what was planned goes back to the screen below Add
// meal (the Plan tab), which reports it in a snackbar with MealAddedResultEffect. A screen below
// that doesn't read it just ignores it.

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

/** [MealAdded] as saved state: slots as ISO date and meal type name. */
@Serializable
private data class MealAddedDto(val dishes: List<String>, val slot: SlotDto, val leftoverSlots: List<SlotDto>) {
    fun toMealAdded() = MealAdded(dishes, slot.toSlotRef(), leftoverSlots.map { it.toSlotRef() })

    companion object {
        fun of(added: MealAdded) = MealAddedDto(added.dishes, SlotDto.of(added.slot), added.leftoverSlots.map(SlotDto::of))
    }
}

@Serializable
private data class SlotDto(val date: String, val mealType: String) {
    fun toSlotRef() = SlotRef(LocalDate.parse(date), MealType.valueOf(mealType))

    companion object {
        fun of(slot: SlotRef) = SlotDto(slot.date.toString(), slot.mealType.name)
    }
}
