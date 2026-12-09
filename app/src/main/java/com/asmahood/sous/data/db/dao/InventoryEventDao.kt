package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.asmahood.sous.data.db.entity.InventoryEventEntity
import com.asmahood.sous.engine.model.EventType
import java.time.Instant
import kotlinx.coroutines.flow.Flow

@Dao
interface InventoryEventDao {
    @Insert
    suspend fun insertAll(events: List<InventoryEventEntity>): List<Long>

    @Query("SELECT * FROM inventory_event WHERE inventory_item_id = :itemId ORDER BY occurred_at, id")
    suspend fun getForItem(itemId: Long): List<InventoryEventEntity>

    /**
     * Every event of every action that touched the item with [itemId], in the order they were
     * written: the item's own events with the other items' events of the same actions.
     */
    @Query(ITEM_ACTIONS)
    fun observeForItemActions(itemId: Long): Flow<List<InventoryEventEntity>>

    /** [observeForItemActions] once. */
    @Query(ITEM_ACTIONS)
    suspend fun getForItemActions(itemId: Long): List<InventoryEventEntity>

    /** The events of one user action, in the order they were written. */
    @Query("SELECT * FROM inventory_event WHERE action_id = :actionId ORDER BY id")
    suspend fun getForAction(actionId: String): List<InventoryEventEntity>

    /** Every event written after the event with [eventId], oldest first. */
    @Query("SELECT * FROM inventory_event WHERE id > :eventId ORDER BY id")
    suspend fun getAfter(eventId: Long): List<InventoryEventEntity>

    /**
     * The action id of the cook of meal [mealId] at [cookedAt]: its COOK, OPEN and ADD events all
     * carry the meal and the cook time. Null when the cook changed nothing in the inventory.
     */
    @Query(
        "SELECT action_id FROM inventory_event WHERE meal_id = :mealId AND occurred_at = :cookedAt " +
            "AND type IN (:types) ORDER BY id LIMIT 1",
    )
    suspend fun findCookAction(mealId: Long, cookedAt: Instant, types: Collection<EventType>): String?

    /**
     * Portions of meal [mealId]'s leftovers eaten from [from] (inclusive) to [until] (exclusive),
     * leaving out actions whose id starts with [excludedActionPrefix]: minus the sum of the
     * deltas of those EAT events, 0 when there are none. Undone eats leave no events.
     */
    @Query(
        "SELECT COALESCE(-SUM(amount_delta), 0) FROM inventory_event WHERE type = 'EAT' AND meal_id = :mealId " +
            "AND occurred_at >= :from AND occurred_at < :until AND action_id NOT LIKE :excludedActionPrefix || '%'",
    )
    suspend fun portionsEaten(
        mealId: Long,
        from: Instant,
        until: Instant,
        excludedActionPrefix: String,
    ): Double

    /** Deletes the events with [ids], when what they record is reverted. */
    @Query("DELETE FROM inventory_event WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: Collection<Long>)

    /** Deletes the events of one user action, when it is undone. */
    @Query("DELETE FROM inventory_event WHERE action_id = :actionId")
    suspend fun deleteForAction(actionId: String)
}

private const val ITEM_ACTIONS =
    "SELECT * FROM inventory_event WHERE action_id IN " +
        "(SELECT action_id FROM inventory_event WHERE inventory_item_id = :itemId) ORDER BY id"
