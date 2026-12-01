package com.asmahood.sous.data.db.mapper

import com.asmahood.sous.data.db.entity.InventoryEventEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.engine.model.InventoryEvent
import com.asmahood.sous.engine.model.InventoryItem

fun InventoryItemEntity.toModel() = InventoryItem(
    id = id,
    kind = kind,
    ingredientId = ingredientId,
    mealId = mealId,
    recipeId = recipeId,
    name = name,
    location = location,
    amount = amount,
    level = level,
    useBy = useBy,
    useByUserSet = useByUserSet,
    addedAt = addedAt,
    openedAt = openedAt,
    frozenAt = frozenAt,
)

fun InventoryItem.toEntity() = InventoryItemEntity(
    id = id,
    kind = kind,
    ingredientId = ingredientId,
    mealId = mealId,
    recipeId = recipeId,
    name = name,
    location = location,
    amount = amount,
    level = level,
    useBy = useBy,
    useByUserSet = useByUserSet,
    addedAt = addedAt,
    openedAt = openedAt,
    frozenAt = frozenAt,
)

fun InventoryEventEntity.toModel() = InventoryEvent(
    id = id,
    occurredAt = occurredAt,
    type = type,
    inventoryItemId = inventoryItemId,
    ingredientId = ingredientId,
    mealId = mealId,
    amountDelta = amountDelta,
    levelAfter = levelAfter,
    locationFrom = locationFrom,
    locationTo = locationTo,
    discardReason = discardReason,
    wasUseSoon = wasUseSoon,
    itemSnapshot = itemSnapshot,
    actionId = actionId,
)

fun InventoryEvent.toEntity() = InventoryEventEntity(
    id = id,
    occurredAt = occurredAt,
    type = type,
    inventoryItemId = inventoryItemId,
    ingredientId = ingredientId,
    mealId = mealId,
    amountDelta = amountDelta,
    levelAfter = levelAfter,
    locationFrom = locationFrom,
    locationTo = locationTo,
    discardReason = discardReason,
    wasUseSoon = wasUseSoon,
    itemSnapshot = itemSnapshot,
    actionId = actionId,
)
