package com.asmahood.sous.data.grocery

import com.asmahood.sous.engine.grocery.GroceryAutoItem
import com.asmahood.sous.engine.grocery.GroceryList
import com.asmahood.sous.engine.model.Category
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * The grocery list (#25, #26, #27): the auto items the plan and kitchen need,
 * with the user's manual items, ticks and dismissals applied, grouped in the
 * user's category order.
 *
 * Text is trimmed and blank text reads as none. Amounts must be finite and
 * above zero ([IllegalArgumentException] otherwise). An id that doesn't exist
 * where a row is created (ingredient, recipe, meal) fails on its foreign key.
 */
interface GroceryRepository {

    /**
     * The assembled list; null until the kitchen state and the overlays are
     * first read. Updates by itself when the plan, inventory, catalog, overlays
     * or category order change (#25 AC7).
     */
    val list: StateFlow<GroceryList?>

    // ---- Manual items (#26) ----

    /** Adds catalog ingredient [ingredientId], optionally for [recipeId]. Returns the new item's id. */
    suspend fun addIngredientItem(
        ingredientId: Long,
        amount: Double? = null,
        unit: String? = null,
        note: String? = null,
        recipeId: Long? = null,
    ): Long

    /**
     * Adds a plain text item (paper towels) that never touches inventory. Returns its id.
     * @throws IllegalArgumentException if [text] is blank.
     */
    suspend fun addTextItem(text: String, amount: Double? = null, unit: String? = null, note: String? = null): Long

    /**
     * Replaces manual item [id]'s amount, unit and note, and for a text item
     * its text when [text] isn't null. Does nothing if there's no such item.
     * @throws IllegalArgumentException if [text] is blank, or given for an ingredient item.
     */
    suspend fun updateManualItem(id: Long, amount: Double?, unit: String?, note: String?, text: String? = null)

    /** Removes manual item [id] and its ticks. */
    suspend fun removeManualItem(id: Long)

    // ---- Dismissals (#25 AC6) ----

    /**
     * Hides auto [item] until its need changes: a staple at its level now,
     * anything else at its amount now (none counts as zero).
     */
    suspend fun dismiss(item: GroceryAutoItem)

    /** Shows [ingredientId]'s auto item again. */
    suspend fun undoDismiss(ingredientId: Long)

    // ---- Cart (#27 AC3) ----

    /**
     * Ticks ingredient [ingredientId]'s row, recording [amountBought] in [unit]
     * if given. Ticking it again replaces the amount and keeps its place in
     * the cart. Returns the cart entry's id.
     */
    suspend fun tickIngredient(ingredientId: Long, amountBought: Double? = null, unit: String? = null): Long

    /** Ticks manual item [manualItemId], like [tickIngredient]. Returns the cart entry's id. */
    suspend fun tickManualItem(manualItemId: Long, amountBought: Double? = null, unit: String? = null): Long

    /** Takes ingredient [ingredientId]'s row out of the cart: its ticks and those of its manual items. */
    suspend fun untickIngredient(ingredientId: Long)

    /** Takes manual item [manualItemId] out of the cart. */
    suspend fun untickManualItem(manualItemId: Long)

    // ---- Buy the original instead (#25 AC4) ----

    /** Whether to buy [ingredientId] for planned meal [mealId] even though a substitute covers it. */
    suspend fun setBuyOriginal(mealId: Long, ingredientId: Long, buyOriginal: Boolean)

    // ---- Category order (#27 AC2) ----

    /**
     * Every category in grocery order: the saved order, then the categories it
     * doesn't name in catalog order. Emits again when either changes.
     */
    fun observeCategoryOrder(): Flow<List<Category>>

    /** Saves [categoryIds] as the store order; ids not named follow in catalog order. */
    suspend fun setCategoryOrder(categoryIds: List<Long>)

    /** Goes back to the catalog's category order. */
    suspend fun resetCategoryOrder()
}
