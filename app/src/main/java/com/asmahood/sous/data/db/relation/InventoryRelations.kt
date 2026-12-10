package com.asmahood.sous.data.db.relation

import androidx.room.ColumnInfo
import androidx.room.Embedded
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.TrackingMode
import java.time.Instant

/**
 * An inventory item with what the inventory list shows about its ingredient and category.
 * The ingredient and category columns are null for leftovers.
 */
data class InventoryListRow(
    @Embedded val item: InventoryItemEntity,
    @ColumnInfo(name = "ingredient_name") val ingredientName: String?,
    @ColumnInfo(name = "ingredient_base_unit") val baseUnit: BaseUnit?,
    @ColumnInfo(name = "ingredient_each_unit_name") val eachUnitName: String?,
    @ColumnInfo(name = "category_id") val categoryId: Long?,
    @ColumnInfo(name = "category_name") val categoryName: String?,
    @ColumnInfo(name = "category_sort_order") val categorySortOrder: Int?,
    @ColumnInfo(name = "ingredient_tracking_mode") val trackingMode: TrackingMode?,
    @ColumnInfo(name = "ingredient_keep_stocked_min") val keepStockedMin: Double?,
    /** The sum of every batch of the ingredient at any location, in base units; null for leftovers. */
    @ColumnInfo(name = "ingredient_total") val ingredientTotal: Double?,
    /** When the item last moved out of the freezer; null when never. */
    @ColumnInfo(name = "thawed_at") val thawedAt: Instant?,
)

/** An item's category name (null for leftovers and prepared items) and when it last moved out of the freezer. */
data class RefreezeFacts(
    @ColumnInfo(name = "category_name") val categoryName: String?,
    @ColumnInfo(name = "thawed_at") val thawedAt: Instant?,
)
