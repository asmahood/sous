package com.asmahood.sous.ui.grocery

import com.asmahood.sous.data.grocery.GroceryCategoryOrder
import com.asmahood.sous.data.grocery.GroceryRepository
import com.asmahood.sous.engine.grocery.GroceryAmount
import com.asmahood.sous.engine.grocery.GroceryAutoItem
import com.asmahood.sous.engine.grocery.GroceryList
import com.asmahood.sous.engine.grocery.GroceryListItem
import com.asmahood.sous.engine.grocery.GroceryMealSource
import com.asmahood.sous.engine.grocery.KeepStockedShortfall
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.GroceryCartEntry
import com.asmahood.sous.engine.model.GroceryManualItem
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull

val NOW: Instant = Instant.parse("2026-12-09T12:00:00Z")

/** A Wednesday. */
val TODAY: LocalDate = LocalDate.of(2026, 12, 9)

fun category(id: Long, name: String) = Category(
    id = id,
    name = name,
    sortOrder = id.toInt(),
    defaultTrackingMode = TrackingMode.EXACT,
    defaultBaseUnit = BaseUnit.GRAM,
    defaultLocation = Location.FRIDGE,
)

fun groceryIngredient(
    id: Long,
    name: String,
    baseUnit: BaseUnit = BaseUnit.GRAM,
    eachUnitName: String? = null,
    trackingMode: TrackingMode = TrackingMode.EXACT,
) = Ingredient(
    id = id,
    name = name,
    categoryId = 1,
    trackingMode = trackingMode,
    baseUnit = baseUnit,
    eachUnitName = eachUnitName,
    usualLocation = Location.FRIDGE,
    shelfLifeSource = ShelfLifeSource.SOUS_ESTIMATE,
)

fun source(mealId: Long, date: LocalDate, name: String, amount: Double? = null, type: MealType = MealType.DINNER) =
    GroceryMealSource(mealId = mealId, date = date, mealType = type, name = name, amount = amount, mealCreatedAt = NOW)

fun auto(
    ingredient: Ingredient,
    amount: Double? = null,
    display: String? = null,
    sources: List<GroceryMealSource> = emptyList(),
    stapleLevel: Level? = null,
    keepStocked: KeepStockedShortfall? = null,
) = GroceryAutoItem(
    ingredient = ingredient,
    amount = amount,
    baseUnit = ingredient.baseUnit,
    displayAmount = display,
    shortfall = amount ?: 0.0,
    sources = sources,
    stapleLevel = stapleLevel,
    keepStocked = keepStocked,
)

fun manual(id: Long, ingredientId: Long? = null, text: String? = null, amount: Double? = null, unit: String? = null, note: String? = null, recipeId: Long? = null) =
    GroceryManualItem(id = id, ingredientId = ingredientId, text = text, amount = amount, unit = unit, note = note, recipeId = recipeId, createdAt = NOW)

fun amount(value: Double, unit: String?, display: String) = GroceryAmount(value, unit, display)

fun cartEntry(id: Long, ingredientId: Long? = null, manualItemId: Long? = null, bought: Double? = null, unit: String? = null) =
    GroceryCartEntry(id = id, ingredientId = ingredientId, manualItemId = manualItemId, amountBought = bought, unit = unit, tickedAt = NOW)

fun ingredientItem(
    ingredient: Ingredient,
    auto: GroceryAutoItem? = null,
    manualItems: List<GroceryManualItem> = emptyList(),
    amounts: List<GroceryAmount> = emptyList(),
    cartEntries: List<GroceryCartEntry> = emptyList(),
    bought: List<GroceryAmount> = emptyList(),
) = GroceryListItem.IngredientItem(ingredient, auto, manualItems, amounts, cartEntries, bought)

fun textItem(manualItem: GroceryManualItem, amounts: List<GroceryAmount> = emptyList(), cartEntries: List<GroceryCartEntry> = emptyList(), bought: List<GroceryAmount> = emptyList()) =
    GroceryListItem.TextItem(manualItem, amounts, cartEntries, bought)

/** A [GroceryRepository] whose [list] a test sets, recording every call in [calls]. */
class FakeGroceryRepository : GroceryRepository {
    override val list = MutableStateFlow<GroceryList?>(null)

    val calls = mutableListOf<String>()

    /** Thrown by [updateManualItem], [addIngredientItem] and [addTextItem] when set. */
    var updateFailure: Exception? = null
    private var nextId = 100L

    override suspend fun addIngredientItem(ingredientId: Long, amount: Double?, unit: String?, note: String?, recipeId: Long?): Long {
        updateFailure?.let { throw it }
        calls += "addIngredient($ingredientId,$amount,$unit,$note,$recipeId)"
        return nextId++
    }

    override suspend fun addTextItem(text: String, amount: Double?, unit: String?, note: String?): Long {
        updateFailure?.let { throw it }
        calls += "addText($text,$amount,$unit,$note)"
        return nextId++
    }

    override suspend fun updateManualItem(id: Long, amount: Double?, unit: String?, note: String?, text: String?) {
        updateFailure?.let { throw it }
        calls += "update($id,$amount,$unit,$note,$text)"
    }

    override suspend fun removeManualItem(id: Long) {
        calls += "removeManual($id)"
    }

    override suspend fun dismiss(item: GroceryAutoItem) {
        calls += "dismiss(${item.ingredient.id})"
    }

    override suspend fun undoDismiss(ingredientId: Long) {
        calls += "undoDismiss($ingredientId)"
    }

    override suspend fun tickIngredient(ingredientId: Long, amountBought: Double?, unit: String?): Long {
        calls += "tickIngredient($ingredientId,$amountBought,$unit)"
        return nextId++
    }

    override suspend fun tickManualItem(manualItemId: Long, amountBought: Double?, unit: String?): Long {
        calls += "tickManual($manualItemId,$amountBought,$unit)"
        return nextId++
    }

    override suspend fun untickIngredient(ingredientId: Long) {
        calls += "untickIngredient($ingredientId)"
    }

    override suspend fun untickManualItem(manualItemId: Long) {
        calls += "untickManual($manualItemId)"
    }

    /** Thrown by [setBuyOriginal] when set. */
    var buyOriginalFailure: Exception? = null

    override suspend fun setBuyOriginal(mealId: Long, ingredientId: Long, buyOriginal: Boolean) {
        buyOriginalFailure?.let { throw it }
        calls += "buyOriginal($mealId,$ingredientId,$buyOriginal)"
    }

    /** The catalog's categories, in any order; null until loaded. */
    val categories = MutableStateFlow<List<Category>?>(null)

    /** The saved order; empty is the catalog's order. Saves land here when [holdSaves] is off. */
    val savedOrder = MutableStateFlow<List<Long>>(emptyList())

    /** When on, saves are recorded in [calls] but don't reach [observeCategoryOrder] yet. */
    var holdSaves = false

    override fun observeCategoryOrder(): Flow<List<Category>> =
        combine(categories.filterNotNull(), savedOrder) { all, saved -> GroceryCategoryOrder.apply(all, saved) }

    override suspend fun setCategoryOrder(categoryIds: List<Long>) {
        calls += "setOrder($categoryIds)"
        if (!holdSaves) savedOrder.value = categoryIds
    }

    override suspend fun resetCategoryOrder() {
        calls += "resetOrder"
        savedOrder.value = emptyList()
    }
}
