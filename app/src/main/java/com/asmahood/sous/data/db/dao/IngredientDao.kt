package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.relation.IngredientDetailRow
import kotlinx.coroutines.flow.Flow

@Dao
interface IngredientDao {
    @Query("SELECT * FROM ingredient ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<IngredientEntity>>

    @Query("SELECT * FROM ingredient WHERE category_id = :categoryId ORDER BY name COLLATE NOCASE")
    fun observeByCategory(categoryId: Long): Flow<List<IngredientEntity>>

    @Query("SELECT * FROM ingredient WHERE id = :id")
    fun observeById(id: Long): Flow<IngredientEntity?>

    @Transaction
    @Query("SELECT * FROM ingredient WHERE id = :id")
    fun observeDetailById(id: Long): Flow<IngredientDetailRow?>

    @Query("SELECT * FROM ingredient WHERE id = :id")
    suspend fun getById(id: Long): IngredientEntity?

    @Query("SELECT * FROM ingredient")
    suspend fun getAll(): List<IngredientEntity>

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

    @Query("DELETE FROM ingredient WHERE id = :id")
    suspend fun deleteById(id: Long)

    /**
     * Marks the ingredient with [id] user-modified if it's seeded, so it shows as edited, offers
     * Reset to default and seed updates leave it alone. Custom ingredients are left as they are.
     * Returns the rows changed.
     */
    @Query("UPDATE ingredient SET user_modified = 1 WHERE id = :id AND seed_key IS NOT NULL")
    suspend fun markUserModified(id: Long): Int
}
