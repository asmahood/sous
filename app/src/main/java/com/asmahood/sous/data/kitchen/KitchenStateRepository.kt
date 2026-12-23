package com.asmahood.sous.data.kitchen

import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.pairing.LibrarySeasoningOption
import com.asmahood.sous.engine.pairing.SeasoningPicker
import com.asmahood.sous.engine.pairing.UsedSeasoningOption
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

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
     * the meal's saved choice, else the best substitute in stock. [seasoningId] is the rub or
     * marinade matched with it, scaled to the same portions (#14 AC5); null for none.
     *
     * @throws IllegalArgumentException if [portions] is less than 1.
     */
    fun observeMatch(
        recipeId: Long,
        portions: Int,
        forMealId: Long? = null,
        chosen: Map<Long, Long?> = emptyMap(),
        seasoningId: Long? = null,
    ): Flow<RecipeMatch?>

    /**
     * What the seasoning picker offers base [baseId] at [portions] (#389): what was used before with
     * it ([SeasoningPicker.usedBefore]) and the rest of the library ([SeasoningPicker.library]), both
     * from the same state; emits again whenever the state changes.
     */
    fun observeSeasoningChoices(baseId: Long, portions: Int, forMealId: Long? = null): Flow<SeasoningChoices> =
        state.filterNotNull().map { seasoningChoices(it, baseId, portions, forMealId) }

    /**
     * The seasonings used before with base [baseId] at [portions] ([SeasoningPicker.usedBefore],
     * #387): the one it comes with first, then the rest newest first, against the current state;
     * emits again whenever the state changes.
     */
    fun observeUsedSeasonings(baseId: Long, portions: Int, forMealId: Long? = null): Flow<List<UsedSeasoningOption>> =
        state.filterNotNull().map { SeasoningPicker.usedBefore(it.snapshot, it.simulation, baseId, portions, forMealId) }

    /**
     * The id of the rub, marinade, glaze, dressing or sauce to pre-select for base [baseId] at
     * [portions] ([SeasoningPicker.defaultPick], #387): the one last used with it, else the one it
     * comes with; null for neither. Emits again whenever the state changes.
     */
    fun observeDefaultSeasoning(baseId: Long, portions: Int, forMealId: Long? = null): Flow<Long?> =
        state.filterNotNull().map { SeasoningPicker.defaultPick(it.snapshot, it.simulation, baseId, portions, forMealId = forMealId)?.recipe?.id }

    /**
     * The kitchen computed now, from what is stored now, for work that runs without a screen (the
     * daily digest): [state] may hold a value computed earlier while nothing was collecting it.
     * Defaults to [state]'s next value.
     */
    suspend fun computeNow(): KitchenState = state.filterNotNull().first()
}

/** What the seasoning picker offers a base (#389): [usedBefore] with it, then the rest of the [library]. */
data class SeasoningChoices(
    val usedBefore: List<UsedSeasoningOption>,
    val library: List<LibrarySeasoningOption>,
)

/** [SeasoningChoices] for base [baseId] at [portions] in [state]. */
internal fun seasoningChoices(state: KitchenState, baseId: Long, portions: Int, forMealId: Long?): SeasoningChoices =
    SeasoningChoices(
        usedBefore = SeasoningPicker.usedBefore(state.snapshot, state.simulation, baseId, portions, forMealId),
        library = SeasoningPicker.library(state.snapshot, state.simulation, baseId, portions, forMealId),
    )
