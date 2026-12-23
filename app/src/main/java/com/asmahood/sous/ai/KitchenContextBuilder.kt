package com.asmahood.sous.ai

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.RecipeTypes
import com.asmahood.sous.engine.model.SeasoningRules
import javax.inject.Inject
import kotlinx.coroutines.flow.first

/** Builds the chat's [KitchenContext] from the kitchen now (#354). */
class KitchenContextBuilder @Inject constructor(
    private val kitchen: KitchenStateRepository,
    private val tags: TagRepository,
) {

    suspend fun build(): KitchenContext = of(kitchen.computeNow(), tags.observeCuisines().first())

    companion object {
        /**
         * The context for [state]: the in-stock lines ([KitchenInventory.lines]); the mains,
         * sides, snacks and desserts by name with their first cuisine (by name) and how many ingredients the app's
         * matcher says they're missing; the rubs, marinades, glazes and dressings; every cuisine in [cuisines]. Each
         * list by name.
         */
        fun of(state: KitchenState, cuisines: List<Cuisine>): KitchenContext {
            val snapshot = state.snapshot
            val cuisineNames = cuisines.associate { it.id to it.name }
            val cuisineOf = snapshot.recipeCuisines
                .groupBy { it.recipeId }
                .mapValues { (_, links) -> links.mapNotNull { cuisineNames[it.cuisineId] }.minWithOrNull(String.CASE_INSENSITIVE_ORDER) }
            val byName = compareBy(String.CASE_INSENSITIVE_ORDER) { recipe: KitchenRecipe -> recipe.name }
            val recipes = snapshot.recipes
                .filter { it.type in RecipeTypes.PLANNABLE || it.type in RecipeTypes.OFF_PLAN }
                .map { KitchenRecipe(it.name, it.type, cuisineOf[it.id], state.matches[it.id]?.missingCount) }
                .sortedWith(byName)
            val seasonings = snapshot.recipes
                // The library only: no AI trial, nothing discarded (#387).
                .filter { SeasoningRules.isSeasoningType(it.type) && it.libraryStatus == LibraryStatus.LIBRARY }
                .map { KitchenRecipe(it.name, it.type) }
                .sortedWith(byName)
            return KitchenContext(
                inStock = KitchenInventory.lines(state),
                recipes = recipes,
                seasonings = seasonings,
                cuisines = cuisines.map { it.name }.sortedWith(String.CASE_INSENSITIVE_ORDER),
            )
        }
    }
}
