package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.asmahood.sous.data.db.entity.InventoryEventEntity

@Dao
interface InventoryEventDao {
    @Insert
    suspend fun insertAll(events: List<InventoryEventEntity>): List<Long>

    @Query("SELECT * FROM inventory_event WHERE inventory_item_id = :itemId ORDER BY occurred_at, id")
    suspend fun getForItem(itemId: Long): List<InventoryEventEntity>

    /** The events of one user action, in the order they were written. */
    @Query("SELECT * FROM inventory_event WHERE action_id = :actionId ORDER BY id")
    suspend fun getForAction(actionId: String): List<InventoryEventEntity>
}
