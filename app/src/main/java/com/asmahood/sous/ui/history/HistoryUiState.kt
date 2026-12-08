package com.asmahood.sous.ui.history

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Rating
import java.time.LocalDate

sealed interface HistoryUiState {
    data object Loading : HistoryUiState

    /**
     * The cooks matching [filters], newest first, out of [totalCooks]. [filters] holds only
     * choices still on offer in [options].
     */
    data class Loaded(
        val entries: List<HistoryEntryView>,
        val totalCooks: Int,
        val filters: HistoryFilters,
        val options: HistoryFilterOptions,
    ) : HistoryUiState
}

/**
 * One cook session: meal [mealId] cooked on [date] for [mealType] (null when it isn't on the
 * plan) and [portions], with its [dishes]: the main, sides, then seasonings.
 */
data class HistoryEntryView(
    val mealId: Long,
    val date: LocalDate,
    val mealType: MealType?,
    val portions: Int,
    val dishes: List<HistoryDishView>,
) {
    /** The main and sides, each rated on its own. */
    val rateable: List<HistoryDishView> get() = dishes.filter { it.rateable }

    /** Rubs and marinades: named, not rated here (the pairing rating is 1.1). */
    val seasonings: List<HistoryDishView> get() = dishes.filter { !it.rateable }
}

/** A dish of a cook, under the [name] it was cooked as; [recipeId] is null once the recipe is deleted. */
data class HistoryDishView(
    val dishId: Long,
    val recipeId: Long?,
    val name: String,
    val role: DishRole,
    val rating: Rating?,
) {
    val rateable: Boolean get() = role == DishRole.MAIN || role == DishRole.SIDE
}

/** One-off messages for a snackbar. */
enum class HistoryMessage {
    /** The cook was deleted (or un-cooked) before its rating was saved. */
    COOK_GONE,
}
