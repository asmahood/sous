package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface IngredientAliasDao {
    @Query("SELECT * FROM ingredient_alias WHERE ingredient_id = :ingredientId ORDER BY alias")
    fun observeForIngredient(ingredientId: Long): Flow<List<IngredientAliasEntity>>

    @Query("SELECT * FROM ingredient_alias ORDER BY ingredient_id, alias")
    fun observeAll(): Flow<List<IngredientAliasEntity>>

    @Query("SELECT * FROM ingredient_alias WHERE ingredient_id = :ingredientId ORDER BY alias")
    suspend fun getForIngredient(ingredientId: Long): List<IngredientAliasEntity>

    @Insert
    suspend fun insert(alias: IngredientAliasEntity): Long

    @Insert
    suspend fun insertAll(aliases: List<IngredientAliasEntity>): List<Long>

    @Query("SELECT * FROM ingredient_alias")
    suspend fun getAll(): List<IngredientAliasEntity>

    @Query("SELECT * FROM ingredient_alias WHERE id = :id")
    suspend fun getById(id: Long): IngredientAliasEntity?

    @Delete
    suspend fun delete(alias: IngredientAliasEntity)
}
