package com.asmahood.sous.data.nutrition

import com.asmahood.sous.data.seed.CnfFood
import com.asmahood.sous.engine.model.IngredientNutrition
import kotlinx.coroutines.flow.Flow

sealed interface LinkNutritionResult {
    data object Linked : LinkNutritionResult

    /** There is no ingredient with that id; nothing was saved. */
    data object IngredientNotFound : LinkNutritionResult

    /** The bundled CNF list has no food with that code; nothing was saved. */
    data object FoodNotFound : LinkNutritionResult
}

/**
 * Ingredients' nutrition and their link to a Canadian Nutrient File food from the bundled CNF
 * list. Seeded ingredients come linked; the user can link or unlink any ingredient.
 *
 * Linking or unlinking a seeded ingredient marks it user-modified: it shows as edited, seed
 * updates leave it alone and Reset to default restores the seeded link.
 */
interface NutritionRepository {

    /** The nutrition of the ingredient with [ingredientId], or null if it has none. */
    fun observeFor(ingredientId: Long): Flow<IngredientNutrition?>

    /** The ids of every ingredient with nutrition, for filtering to those without. */
    fun observeIngredientIdsWithNutrition(): Flow<Set<Long>>

    /**
     * CNF foods whose name matches [query], ignoring case and accents: every word of the query
     * starts a word of the name ("ched ch" finds "Cheese, cheddar"). Foods whose name starts with
     * the query's first word come first, then shorter names. At most [SEARCH_LIMIT]; none for a
     * blank query. The list is read from the seed once, off the main thread.
     */
    suspend fun searchCnf(query: String): List<CnfFood>

    /** The CNF food with [foodCode] from the bundled list, or null if there is none. */
    suspend fun cnfFood(foodCode: Int): CnfFood?

    /**
     * Links the ingredient with [ingredientId] to the CNF food with [foodCode]: its nutrition
     * becomes the food's values per 100 g with the food's typical serving, as the user's own
     * ([com.asmahood.sous.engine.model.NutritionSource.USER]), replacing any it had.
     */
    suspend fun link(ingredientId: Long, foodCode: Int): LinkNutritionResult

    /**
     * Removes the nutrition of the ingredient with [ingredientId]. Returns false, changing
     * nothing, if it had none.
     */
    suspend fun unlink(ingredientId: Long): Boolean

    companion object {
        const val SEARCH_LIMIT = 50
    }
}
