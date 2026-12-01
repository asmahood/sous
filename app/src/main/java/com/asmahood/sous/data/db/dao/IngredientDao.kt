package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.asmahood.sous.data.db.entity.IngredientEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface IngredientDao {
    @Query("SELECT * FROM ingredient ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<IngredientEntity>>

    @Query("SELECT * FROM ingredient WHERE category_id = :categoryId ORDER BY name COLLATE NOCASE")
    fun observeByCategory(categoryId: Long): Flow<List<IngredientEntity>>

    @Query("SELECT * FROM ingredient WHERE id = :id")
    fun observeById(id: Long): Flow<IngredientEntity?>

    @Query("SELECT * FROM ingredient WHERE seed_key = :seedKey")
    fun observeBySeedKey(seedKey: String): Flow<IngredientEntity?>

    @Insert
    suspend fun insert(ingredient: IngredientEntity): Long

    @Insert
    suspend fun insertAll(ingredients: List<IngredientEntity>): List<Long>

    @Update
    suspend fun update(ingredient: IngredientEntity)

    @Delete
    suspend fun delete(ingredient: IngredientEntity)
}
