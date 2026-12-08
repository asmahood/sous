package com.asmahood.sous.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import java.time.Instant
import java.time.LocalDate

/**
 * At most one of ingredient_id / meal_id / recipe_id is set, by [kind].
 * Deleting an ingredient still in stock is blocked (RESTRICT). Leftovers and
 * prepared items outlive their meal or recipe (SET NULL) and keep [name] as
 * their label, so stock is never removed without an inventory event.
 */
@Entity(
    tableName = "inventory_item",
    foreignKeys = [
        ForeignKey(
            entity = IngredientEntity::class,
            parentColumns = ["id"],
            childColumns = ["ingredient_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = MealEntity::class,
            parentColumns = ["id"],
            childColumns = ["meal_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
        ForeignKey(
            entity = RecipeEntity::class,
            parentColumns = ["id"],
            childColumns = ["recipe_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["ingredient_id"]),
        Index(value = ["meal_id"]),
        Index(value = ["recipe_id"]),
        Index(value = ["use_by"]),
    ],
)
data class InventoryItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: InventoryKind,
    @ColumnInfo(name = "ingredient_id") val ingredientId: Long?,
    @ColumnInfo(name = "meal_id") val mealId: Long?,
    /** Set for PREPARED items, which are used from release 1.1. */
    @ColumnInfo(name = "recipe_id") val recipeId: Long?,
    /** Label of a leftover or prepared item; null for ingredient batches. */
    val name: String?,
    val location: Location,
    /** ≥ 0; base units, or portions for leftovers. */
    val amount: Double?,
    val level: Level?,
    /** Null only if the item never expires. */
    @ColumnInfo(name = "use_by") val useBy: LocalDate?,
    @ColumnInfo(name = "use_by_user_set") val useByUserSet: Boolean,
    @ColumnInfo(name = "added_at") val addedAt: Instant,
    @ColumnInfo(name = "opened_at") val openedAt: Instant?,
    @ColumnInfo(name = "frozen_at") val frozenAt: Instant?,
)

/**
 * Events outlive the item, ingredient and meal they mention. [inventoryItemId] has no foreign key
 * (since schema version 2), so it keeps pointing at a deleted item: item ids are never reused, and
 * undo recreates a deleted item under its id, which links its history back up. Events are only
 * ever deleted by undoing their action.
 */
@Entity(
    tableName = "inventory_event",
    foreignKeys = [
        ForeignKey(
            entity = IngredientEntity::class,
            parentColumns = ["id"],
            childColumns = ["ingredient_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
        ForeignKey(
            entity = MealEntity::class,
            parentColumns = ["id"],
            childColumns = ["meal_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["inventory_item_id"]),
        Index(value = ["ingredient_id"]),
        Index(value = ["meal_id"]),
        Index(value = ["action_id"]),
    ],
)
data class InventoryEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "occurred_at") val occurredAt: Instant,
    val type: EventType,
    /** Kept after the item is deleted; null only for events written before schema version 2 whose item was deleted. */
    @ColumnInfo(name = "inventory_item_id") val inventoryItemId: Long?,
    @ColumnInfo(name = "ingredient_id") val ingredientId: Long?,
    @ColumnInfo(name = "meal_id") val mealId: Long?,
    @ColumnInfo(name = "amount_delta") val amountDelta: Double?,
    @ColumnInfo(name = "level_after") val levelAfter: Level?,
    @ColumnInfo(name = "location_from") val locationFrom: Location?,
    @ColumnInfo(name = "location_to") val locationTo: Location?,
    @ColumnInfo(name = "discard_reason") val discardReason: DiscardReason?,
    @ColumnInfo(name = "was_use_soon") val wasUseSoon: Boolean,
    /** JSON of the item before the change, for undo. */
    @ColumnInfo(name = "item_snapshot") val itemSnapshot: InventoryItem?,
    /** Groups the events of one user action. */
    @ColumnInfo(name = "action_id") val actionId: String,
)
