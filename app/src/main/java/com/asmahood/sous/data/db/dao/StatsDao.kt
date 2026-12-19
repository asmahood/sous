package com.asmahood.sous.data.db.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Protein
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/** Reads for the waste and variety stats (#48). */
@Dao
interface StatsDao {

    /**
     * Inventory events of [types] from [from] on, oldest first, each with its catalog
     * ingredient's name (null for leftovers and prepared items, or once the ingredient is deleted).
     */
    @Query(
        """
        SELECT e.id, e.type, e.occurred_at, e.inventory_item_id, e.ingredient_id, e.amount_delta,
               e.discard_reason, e.was_use_soon, e.item_snapshot, i.name AS ingredient_name
        FROM inventory_event e LEFT JOIN ingredient i ON i.id = e.ingredient_id
        WHERE e.type IN (:types) AND e.occurred_at >= :from
        ORDER BY e.occurred_at, e.id
        """,
    )
    fun observeWasteEvents(from: Instant, types: Collection<EventType>): Flow<List<WasteEventRow>>

    /**
     * Dishes of meals cooked from [from] on, one row per dish and recipe cuisine (one row with a
     * null cuisine when the recipe has none or is deleted), in dish order. One query, so the
     * dishes and their cuisines are always read together.
     */
    @Query(
        """
        SELECT d.id AS dish_id, m.cooked_at, d.recipe_id, d.recipe_name, d.role,
               r.main_protein, c.name AS cuisine
        FROM meal_dish d
        JOIN meal m ON m.id = d.meal_id
        LEFT JOIN recipe r ON r.id = d.recipe_id
        LEFT JOIN recipe_cuisine rc ON rc.recipe_id = d.recipe_id
        LEFT JOIN cuisine c ON c.id = rc.cuisine_id
        WHERE m.status = 'COOKED' AND m.cooked_at IS NOT NULL AND m.cooked_at >= :from
        ORDER BY d.id
        """,
    )
    fun observeCookedDishes(from: Instant): Flow<List<CookedDishRow>>
}

/** An inventory event with what the waste stats need from its item snapshot and ingredient. */
data class WasteEventRow(
    val id: Long,
    val type: EventType,
    @ColumnInfo(name = "occurred_at") val occurredAt: Instant,
    @ColumnInfo(name = "inventory_item_id") val inventoryItemId: Long?,
    @ColumnInfo(name = "ingredient_id") val ingredientId: Long?,
    @ColumnInfo(name = "amount_delta") val amountDelta: Double?,
    @ColumnInfo(name = "discard_reason") val discardReason: DiscardReason?,
    @ColumnInfo(name = "was_use_soon") val wasUseSoon: Boolean,
    @ColumnInfo(name = "item_snapshot") val itemSnapshot: InventoryItem?,
    @ColumnInfo(name = "ingredient_name") val ingredientName: String?,
)

/** One cooked dish with one of its recipe's cuisines. */
data class CookedDishRow(
    @ColumnInfo(name = "dish_id") val dishId: Long,
    @ColumnInfo(name = "cooked_at") val cookedAt: Instant,
    @ColumnInfo(name = "recipe_id") val recipeId: Long?,
    @ColumnInfo(name = "recipe_name") val recipeName: String,
    val role: DishRole,
    @ColumnInfo(name = "main_protein") val mainProtein: Protein?,
    val cuisine: String?,
)
