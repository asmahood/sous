package com.asmahood.sous.ui.catalog

import com.asmahood.sous.data.nutrition.LinkNutritionResult
import com.asmahood.sous.data.nutrition.NutritionRepository
import com.asmahood.sous.data.seed.CnfFood
import com.asmahood.sous.engine.model.IngredientNutrition
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/** In-memory [NutritionRepository] for catalog tests: only [idsWithNutrition] is real. */
class FakeNutritionRepository : NutritionRepository {

    /** The ids of ingredients with nutrition; set it to simulate linking or unlinking. */
    val idsWithNutrition = MutableStateFlow<Set<Long>>(emptySet())

    override fun observeFor(ingredientId: Long): Flow<IngredientNutrition?> = flowOf(null)

    override fun observeIngredientIdsWithNutrition(): Flow<Set<Long>> = idsWithNutrition

    override suspend fun searchCnf(query: String): List<CnfFood> = emptyList()

    override suspend fun link(ingredientId: Long, foodCode: Int): LinkNutritionResult =
        LinkNutritionResult.IngredientNotFound

    override suspend fun unlink(ingredientId: Long): Boolean = false
}
