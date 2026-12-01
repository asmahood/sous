package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.asmahood.sous.data.db.entity.CategoryEntity
import com.asmahood.sous.data.db.relation.CategoryWithIngredientsRow
import kotlinx.coroutines.flow.Flow

@Dao
interface CategoryDao {
    /** In store-section order. */
    @Query("SELECT * FROM category ORDER BY sort_order, id")
    fun observeAll(): Flow<List<CategoryEntity>>

    /** In store-section order, each with its ingredients (unsorted). */
    @Transaction
    @Query("SELECT * FROM category ORDER BY sort_order, id")
    fun observeAllWithIngredients(): Flow<List<CategoryWithIngredientsRow>>

    @Query("SELECT * FROM category WHERE id = :id")
    fun observeById(id: Long): Flow<CategoryEntity?>

    @Insert
    suspend fun insertAll(categories: List<CategoryEntity>): List<Long>

    @Update
    suspend fun updateAll(categories: List<CategoryEntity>)
}
