package com.asmahood.sous.ui.history

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Rating
import java.time.Instant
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
 * plan) and [portions], with its [dishes]: the main, sides, then seasonings. [cookedAt] is when it
 * was marked cooked, null if never recorded. [substitutions] are the substitutes it used.
 */
data class HistoryEntryView(
    val mealId: Long,
    val date: LocalDate,
    val cookedAt: Instant? = null,
    val mealType: MealType?,
    val portions: Int,
    val dishes: List<HistoryDishView>,
    /** The substitutes the cook used ("Used onion for shallot"), in dish then line order. */
    val substitutions: List<UsedSubstituteView> = emptyList(),
) {
    /** The main and sides, each rated on its own. */
    val rateable: List<HistoryDishView> get() = dishes.filter { it.rateable }

    /** Rubs, marinades, glazes and dressings: named, not rated here (the pairing rating is 1.1). */
    val seasonings: List<HistoryDishView> get() = dishes.filter { !it.rateable }

    /**
     * The seasonings that go with [dish] (#364): its [HistoryDishView.baseDishId]'s, or the main's
     * for one without.
     */
    fun seasoningsOf(dish: HistoryDishView): List<HistoryDishView> {
        val mainId = dishes.firstOrNull { it.role == DishRole.MAIN }?.dishId
        return seasonings.filter { (it.baseDishId ?: mainId) == dish.dishId }
    }
}

/**
 * A dish of a cook, under the [name] it was cooked as; [recipeId] is null once the recipe is
 * deleted. A seasoning's [baseDishId] is the main or side it went with (null: the main).
 */
data class HistoryDishView(
    val dishId: Long,
    val recipeId: Long?,
    val name: String,
    val role: DishRole,
    val rating: Rating?,
    val baseDishId: Long? = null,
) {
    val rateable: Boolean get() = role == DishRole.MAIN || role == DishRole.SIDE
}

/**
 * The confirmation to delete cook [mealId]. [canRestore] offers to restore its inventory;
 * [expired] says the window to restore passed while the confirmation was open.
 */
data class DeleteDialog(val mealId: Long, val canRestore: Boolean, val expired: Boolean = false)

/** One-off messages for a snackbar. */
enum class HistoryMessage {
    /** The cook was deleted (or un-cooked) before its rating was saved, or before it was deleted. */
    COOK_GONE,

    /** The cook was deleted; the inventory is as it was. */
    DELETED,

    /** The cook was deleted and everything it changed in the inventory put back. */
    DELETED_RESTORED,

    /** The cook was deleted; some of what it changed had changed since and was left as it is. */
    DELETED_PARTLY_RESTORED,
}
