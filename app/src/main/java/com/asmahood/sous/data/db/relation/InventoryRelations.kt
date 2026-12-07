package com.asmahood.sous.data.db.relation

import androidx.room.ColumnInfo
import androidx.room.Embedded
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.engine.model.BaseUnit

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
)
