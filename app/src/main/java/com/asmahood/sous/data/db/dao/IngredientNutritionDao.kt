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

    /** The ids of every ingredient with nutrition. */
    @Query("SELECT ingredient_id FROM ingredient_nutrition")
    fun observeIngredientIds(): Flow<List<Long>>

    @Upsert
    suspend fun upsert(nutrition: IngredientNutritionEntity)

    @Upsert
    suspend fun upsertAll(nutrition: List<IngredientNutritionEntity>)

    @Delete
    suspend fun delete(nutrition: IngredientNutritionEntity)

    /** Deletes the nutrition of the ingredient with [ingredientId]. Returns the rows deleted. */
    @Query("DELETE FROM ingredient_nutrition WHERE ingredient_id = :ingredientId")
    suspend fun deleteFor(ingredientId: Long): Int
}
