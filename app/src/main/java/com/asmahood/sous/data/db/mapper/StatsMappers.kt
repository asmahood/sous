package com.asmahood.sous.data.db.mapper

import com.asmahood.sous.data.db.dao.CookedDishRow
import com.asmahood.sous.data.db.dao.WasteEventRow
import com.asmahood.sous.engine.stats.CookedDish
import com.asmahood.sous.engine.stats.WasteEvent

/**
 * The event as the waste stats see it. The kind comes from the item snapshot; the name is the
 * snapshot's label (leftovers and prepared items), else the catalog ingredient's name. Null when
 * the event kept no snapshot, since its kind is then unknown.
 */
fun WasteEventRow.toWasteEvent(): WasteEvent? {
    val snapshot = itemSnapshot ?: return null
    return WasteEvent(
        type = type,
        kind = snapshot.kind,
        occurredAt = occurredAt,
        inventoryItemId = inventoryItemId,
        ingredientId = ingredientId,
        name = snapshot.name ?: ingredientName.orEmpty(),
        amountDelta = amountDelta,
        discardReason = discardReason,
        wasUseSoon = wasUseSoon,
    )
}

/** One [CookedDish] per dish, with the cuisines of its rows. */
fun List<CookedDishRow>.toCookedDishes(): List<CookedDish> =
    groupBy { it.dishId }.values.map { rows ->
        val dish = rows.first()
        CookedDish(
            cookedAt = dish.cookedAt,
            recipeId = dish.recipeId,
            recipeName = dish.recipeName,
            role = dish.role,
            cuisines = rows.mapNotNullTo(mutableSetOf()) { it.cuisine },
            mainProtein = dish.mainProtein,
        )
    }
