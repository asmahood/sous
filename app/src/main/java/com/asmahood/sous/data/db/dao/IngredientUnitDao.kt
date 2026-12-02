package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface IngredientUnitDao {
    @Query("SELECT * FROM ingredient_unit WHERE ingredient_id = :ingredientId ORDER BY unit")
    fun observeForIngredient(ingredientId: Long): Flow<List<IngredientUnitEntity>>

    @Query("SELECT * FROM ingredient_unit WHERE ingredient_id = :ingredientId ORDER BY unit")
    suspend fun getForIngredient(ingredientId: Long): List<IngredientUnitEntity>

    @Insert
    suspend fun insert(unit: IngredientUnitEntity): Long

    @Insert
    suspend fun insertAll(units: List<IngredientUnitEntity>): List<Long>

    @Update
    suspend fun update(unit: IngredientUnitEntity)

    @Delete
    suspend fun delete(unit: IngredientUnitEntity)
}
