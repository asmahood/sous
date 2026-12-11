package com.asmahood.sous.ui.catalog

import com.asmahood.sous.data.nutrition.LinkNutritionResult
import com.asmahood.sous.data.nutrition.NutritionRepository
import com.asmahood.sous.data.seed.CnfFood
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.NutritionSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * In-memory [NutritionRepository]. [nutrition] holds each ingredient's nutrition; [idsWithNutrition]
 * adds ids with nutrition but no values (for catalog tests). [searchCnf] matches [foods] whose name
 * contains the query, ignoring case; [link] copies a food from [foods] into [nutrition] and
 * [unlink] removes it. Calls are recorded in [linked], [unlinked] and [searches].
 */
class FakeNutritionRepository : NutritionRepository {

    /** The ids of ingredients with nutrition but no values; set it to simulate linking or unlinking. */
    val idsWithNutrition = MutableStateFlow<Set<Long>>(emptySet())

    val nutrition = MutableStateFlow<Map<Long, IngredientNutrition>>(emptyMap())

    /** The bundled CNF list. */
    var foods: List<CnfFood> = emptyList()

    /** Ingredient ids the link and unlink calls know; null means any. */
    var ingredientIds: Set<Long>? = null

    /** Thrown by [link] and [unlink], when set. */
    var failure: Exception? = null

    val linked = mutableListOf<Pair<Long, Int>>()
    val unlinked = mutableListOf<Long>()
    val searches = mutableListOf<String>()

    override fun observeFor(ingredientId: Long): Flow<IngredientNutrition?> = nutrition.map { it[ingredientId] }

    override fun observeIngredientIdsWithNutrition(): Flow<Set<Long>> =
        combine(idsWithNutrition, nutrition) { ids, nutrition -> ids + nutrition.keys }

    override suspend fun searchCnf(query: String): List<CnfFood> {
        searches += query
        if (query.isBlank()) return emptyList()
        return foods.filter { it.name.contains(query.trim(), ignoreCase = true) }
    }

    override suspend fun cnfFood(foodCode: Int): CnfFood? = foods.find { it.foodCode == foodCode }

    override suspend fun link(ingredientId: Long, foodCode: Int): LinkNutritionResult {
        linked += ingredientId to foodCode
        failure?.let { throw it }
        if (ingredientIds?.contains(ingredientId) == false) return LinkNutritionResult.IngredientNotFound
        val food = foods.find { it.foodCode == foodCode } ?: return LinkNutritionResult.FoodNotFound
        nutrition.value += ingredientId to food.toNutrition(ingredientId)
        return LinkNutritionResult.Linked
    }

    override suspend fun unlink(ingredientId: Long): Boolean {
        unlinked += ingredientId
        failure?.let { throw it }
        if (ingredientId !in nutrition.value) return false
        nutrition.value -= ingredientId
        return true
    }

    companion object {
        /** A CNF food with only the given values. */
        fun food(
            code: Int,
            name: String,
            servingGrams: Double? = null,
            servingLabel: String? = null,
            proteinG: Double? = null,
            fibreG: Double? = null,
            sodiumMg: Double? = null,
        ) = CnfFood(
            foodCode = code, name = name, caloriesKcal = null, fatG = null, satTransFatG = null,
            cholesterolMg = null, sodiumMg = sodiumMg, carbohydrateG = null, fibreG = fibreG, sugarsG = null,
            proteinG = proteinG, potassiumMg = null, calciumMg = null, ironMg = null,
            servingGrams = servingGrams, servingLabel = servingLabel,
        )

        fun CnfFood.toNutrition(ingredientId: Long, source: NutritionSource = NutritionSource.USER) = IngredientNutrition(
            ingredientId = ingredientId,
            cnfFoodCode = foodCode,
            cnfFoodName = name,
            servingGrams = servingGrams,
            caloriesKcal = caloriesKcal,
            fatG = fatG,
            satTransFatG = satTransFatG,
            cholesterolMg = cholesterolMg,
            sodiumMg = sodiumMg,
            carbohydrateG = carbohydrateG,
            fibreG = fibreG,
            sugarsG = sugarsG,
            proteinG = proteinG,
            potassiumMg = potassiumMg,
            calciumMg = calciumMg,
            ironMg = ironMg,
            source = source,
        )
    }
}
