package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.engine.model.Location
import kotlinx.coroutines.flow.Flow

@Dao
interface InventoryItemDao {
    /** The in-stock batches of the ingredient with [ingredientId], oldest first. */
    @Query("SELECT * FROM inventory_item WHERE kind = 'INGREDIENT' AND ingredient_id = :ingredientId ORDER BY added_at, id")
    fun observeForIngredient(ingredientId: Long): Flow<List<InventoryItemEntity>>

    /** The in-stock batches of the ingredient with [ingredientId], oldest first. */
    @Query("SELECT * FROM inventory_item WHERE kind = 'INGREDIENT' AND ingredient_id = :ingredientId ORDER BY added_at, id")
    suspend fun getForIngredient(ingredientId: Long): List<InventoryItemEntity>

    /**
     * The oldest level-tracked batch of the ingredient with [ingredientId] at [location], or null.
     * Adding a level-tracked ingredient updates this item instead of making a second one.
     */
    @Query(
        "SELECT * FROM inventory_item WHERE kind = 'INGREDIENT' AND ingredient_id = :ingredientId " +
            "AND location = :location AND level IS NOT NULL ORDER BY added_at, id LIMIT 1",
    )
    suspend fun getLevelItem(ingredientId: Long, location: Location): InventoryItemEntity?

    @Insert
    suspend fun insert(item: InventoryItemEntity): Long

    @Update
    suspend fun update(item: InventoryItemEntity)
}
