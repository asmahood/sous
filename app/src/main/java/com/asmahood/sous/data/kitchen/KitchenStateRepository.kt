package com.asmahood.sous.data.kitchen

import com.asmahood.sous.engine.match.RecipeMatch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/**
 * The kitchen state, shared by every screen that shows availability, buckets
 * or use-soon (#29). Recomputed when inventory, recipes, the catalog, history,
 * the plan or settings change, and at local midnight.
 */
interface KitchenStateRepository {

    /** The current state; null until the first computation finishes. */
    val state: StateFlow<KitchenState?>

    /**
     * Recipe [recipeId] matched at [portions] against the current state (recipe
     * detail scaling); emits again whenever the state changes, null if there is
     * no such recipe. For planned meal [forMealId] (the recipe opened from its
     * slot), what that meal has reserved counts as available. [chosen] maps a recipe line's id to
     * the substitution to use for it, or to null for the original (#30 AC3); a line not in it uses
     * the meal's saved choice, else the best substitute in stock.
     *
     * @throws IllegalArgumentException if [portions] is less than 1.
     */
    fun observeMatch(
        recipeId: Long,
        portions: Int,
        forMealId: Long? = null,
        chosen: Map<Long, Long?> = emptyMap(),
    ): Flow<RecipeMatch?>

    /**
     * The kitchen computed now, from what is stored now, for work that runs without a screen (the
     * daily digest): [state] may hold a value computed earlier while nothing was collecting it.
     * Defaults to [state]'s next value.
     */
    suspend fun computeNow(): KitchenState = state.filterNotNull().first()
}
