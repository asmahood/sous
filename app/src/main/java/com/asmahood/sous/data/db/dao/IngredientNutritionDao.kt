package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Query
import androidx.room.Upsert
import com.asmahood.sous.data.db.entity.IngredientNutritionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface IngredientNutritionDao {
    @Query("SELECT * FROM ingredient_nutrition WHERE ingredient_id = :ingredientId")
    fun observeForIngredient(ingredientId: Long): Flow<IngredientNutritionEntity?>

    @Upsert
    suspend fun upsert(nutrition: IngredientNutritionEntity)

    @Upsert
    suspend fun upsertAll(nutrition: List<IngredientNutritionEntity>)

    @Delete
    suspend fun delete(nutrition: IngredientNutritionEntity)
}
