package com.asmahood.sous.data.db.mapper

import com.asmahood.sous.data.db.entity.GroceryBuyOriginalEntity
import com.asmahood.sous.data.db.entity.GroceryCartEntryEntity
import com.asmahood.sous.data.db.entity.GroceryDismissalEntity
import com.asmahood.sous.data.db.entity.GroceryManualItemEntity
import com.asmahood.sous.engine.grocery.BuyOriginal
import com.asmahood.sous.engine.model.GroceryCartEntry
import com.asmahood.sous.engine.model.GroceryDismissal
import com.asmahood.sous.engine.model.GroceryManualItem

fun GroceryManualItemEntity.toModel() = GroceryManualItem(
    id = id,
    ingredientId = ingredientId,
    text = text,
    amount = amount,
    unit = unit,
    note = note,
    recipeId = recipeId,
    createdAt = createdAt,
)

fun GroceryManualItem.toEntity() = GroceryManualItemEntity(
    id = id,
    ingredientId = ingredientId,
    text = text,
    amount = amount,
    unit = unit,
    note = note,
    recipeId = recipeId,
    createdAt = createdAt,
)

fun GroceryCartEntryEntity.toModel() = GroceryCartEntry(
    id = id,
    ingredientId = ingredientId,
    manualItemId = manualItemId,
    amountBought = amountBought,
    unit = unit,
    tickedAt = tickedAt,
)

fun GroceryCartEntry.toEntity() = GroceryCartEntryEntity(
    id = id,
    ingredientId = ingredientId,
    manualItemId = manualItemId,
    amountBought = amountBought,
    unit = unit,
    tickedAt = tickedAt,
)

fun GroceryDismissalEntity.toModel() = GroceryDismissal(
    ingredientId = ingredientId,
    dismissedShortfall = dismissedShortfall,
    dismissedLevel = dismissedLevel,
    dismissedAt = dismissedAt,
)

fun GroceryDismissal.toEntity() = GroceryDismissalEntity(
    ingredientId = ingredientId,
    dismissedShortfall = dismissedShortfall,
    dismissedLevel = dismissedLevel,
    dismissedAt = dismissedAt,
)

fun GroceryBuyOriginalEntity.toModel() = BuyOriginal(mealId = mealId, ingredientId = ingredientId)

fun BuyOriginal.toEntity() = GroceryBuyOriginalEntity(mealId = mealId, ingredientId = ingredientId)
