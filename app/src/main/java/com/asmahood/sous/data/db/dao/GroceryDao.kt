package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.asmahood.sous.data.db.entity.GroceryBuyOriginalEntity
import com.asmahood.sous.data.db.entity.GroceryCartEntryEntity
import com.asmahood.sous.data.db.entity.GroceryDismissalEntity
import com.asmahood.sous.data.db.entity.GroceryManualItemEntity
import java.time.Instant

/** Every grocery overlay row, read together. */
data class GroceryOverlayRows(
    val manualItems: List<GroceryManualItemEntity>,
    val cartEntries: List<GroceryCartEntryEntity>,
    val dismissals: List<GroceryDismissalEntity>,
    val buyOriginal: List<GroceryBuyOriginalEntity>,
)

/** The grocery list's overlays: manual items, cart entries, dismissals and buy-original choices. */
@Dao
abstract class GroceryDao {

    /** All of [GroceryOverlayRows] in one transaction, so a cascade is never seen half done. */
    @Transaction
    open suspend fun loadOverlays(): GroceryOverlayRows = GroceryOverlayRows(
        manualItems = manualItems(),
        cartEntries = cartEntries(),
        dismissals = dismissals(),
        buyOriginal = buyOriginal(),
    )

    @Query("SELECT * FROM grocery_manual_item ORDER BY id")
    protected abstract suspend fun manualItems(): List<GroceryManualItemEntity>

    @Query("SELECT * FROM grocery_cart_entry ORDER BY id")
    protected abstract suspend fun cartEntries(): List<GroceryCartEntryEntity>

    @Query("SELECT * FROM grocery_dismissal ORDER BY ingredient_id")
    protected abstract suspend fun dismissals(): List<GroceryDismissalEntity>

    @Query("SELECT * FROM grocery_buy_original ORDER BY meal_id, ingredient_id")
    protected abstract suspend fun buyOriginal(): List<GroceryBuyOriginalEntity>

    // ---- Manual items ----

    @Insert
    abstract suspend fun insertManualItem(item: GroceryManualItemEntity): Long

    @Query("SELECT * FROM grocery_manual_item WHERE id = :id")
    abstract suspend fun getManualItem(id: Long): GroceryManualItemEntity?

    @Update
    abstract suspend fun updateManualItem(item: GroceryManualItemEntity)

    @Query("DELETE FROM grocery_manual_item WHERE id = :id")
    abstract suspend fun deleteManualItem(id: Long)

    // ---- Cart ----

    @Insert
    abstract suspend fun insertCartEntry(entry: GroceryCartEntryEntity): Long

    @Update
    abstract suspend fun updateCartEntry(entry: GroceryCartEntryEntity)

    /** Entries ticking [ingredientId] itself, oldest first. */
    @Query("SELECT * FROM grocery_cart_entry WHERE ingredient_id = :ingredientId ORDER BY ticked_at, id")
    abstract suspend fun cartEntriesForIngredient(ingredientId: Long): List<GroceryCartEntryEntity>

    /** Entries ticking manual item [manualItemId], oldest first. */
    @Query("SELECT * FROM grocery_cart_entry WHERE manual_item_id = :manualItemId ORDER BY ticked_at, id")
    abstract suspend fun cartEntriesForManualItem(manualItemId: Long): List<GroceryCartEntryEntity>

    /** Removes the entries for [ingredientId] and for every manual item of it. */
    @Query(
        """
        DELETE FROM grocery_cart_entry
        WHERE ingredient_id = :ingredientId
            OR manual_item_id IN (SELECT id FROM grocery_manual_item WHERE ingredient_id = :ingredientId)
        """,
    )
    abstract suspend fun deleteCartEntriesForIngredient(ingredientId: Long)

    @Query("DELETE FROM grocery_cart_entry WHERE manual_item_id = :manualItemId")
    abstract suspend fun deleteCartEntriesForManualItem(manualItemId: Long)

    @Query("DELETE FROM grocery_cart_entry WHERE id IN (:ids)")
    abstract suspend fun deleteCartEntries(ids: List<Long>)

    /**
     * Removes those of [ids] that tick nothing that exists now: no ingredient,
     * and no manual item that is plain text or whose ingredient exists. An
     * entry the caller judged stale from an older read of the catalog is kept.
     */
    @Query(
        """
        DELETE FROM grocery_cart_entry
        WHERE id IN (:ids)
            AND NOT EXISTS (SELECT 1 FROM ingredient i WHERE i.id = grocery_cart_entry.ingredient_id)
            AND NOT EXISTS (
                SELECT 1 FROM grocery_manual_item m
                WHERE m.id = grocery_cart_entry.manual_item_id
                    AND (m.text IS NOT NULL OR EXISTS (SELECT 1 FROM ingredient i WHERE i.id = m.ingredient_id))
            )
        """,
    )
    abstract suspend fun deleteOrphanedCartEntries(ids: List<Long>)

    // ---- Put away (#28) ----

    @Query("SELECT * FROM grocery_manual_item WHERE id IN (:ids) ORDER BY id")
    abstract suspend fun getManualItems(ids: Collection<Long>): List<GroceryManualItemEntity>

    /** [ids]'s entries, and those of manual items [manualItemIds] (which go with their item). */
    @Query("SELECT * FROM grocery_cart_entry WHERE id IN (:ids) OR manual_item_id IN (:manualItemIds) ORDER BY id")
    abstract suspend fun getCartEntries(ids: Collection<Long>, manualItemIds: Collection<Long>): List<GroceryCartEntryEntity>

    @Query("DELETE FROM grocery_manual_item WHERE id IN (:ids)")
    abstract suspend fun deleteManualItems(ids: Collection<Long>)

    /** Puts a removed item back under its id (ids are never reused). */
    @Insert
    abstract suspend fun restoreManualItem(item: GroceryManualItemEntity)

    /** Puts a removed entry back under its id (ids are never reused). */
    @Insert
    abstract suspend fun restoreCartEntry(entry: GroceryCartEntryEntity)

    @Query("SELECT EXISTS (SELECT 1 FROM ingredient WHERE id = :id)")
    abstract suspend fun ingredientExists(id: Long): Boolean

    @Query("SELECT EXISTS (SELECT 1 FROM recipe WHERE id = :id)")
    abstract suspend fun recipeExists(id: Long): Boolean

    // ---- Dismissals ----

    /** Adds or replaces the dismissal for its ingredient. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertDismissal(dismissal: GroceryDismissalEntity)

    @Query("DELETE FROM grocery_dismissal WHERE ingredient_id = :ingredientId")
    abstract suspend fun deleteDismissal(ingredientId: Long)

    /**
     * Removes [ingredientId]'s dismissal only if it is still the one made at
     * [dismissedAt], so a newer dismissal isn't lost to a stale check.
     */
    @Query("DELETE FROM grocery_dismissal WHERE ingredient_id = :ingredientId AND dismissed_at = :dismissedAt")
    abstract suspend fun deleteDismissalIfUnchanged(ingredientId: Long, dismissedAt: Instant)

    // ---- Buy the original instead ----

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertBuyOriginal(row: GroceryBuyOriginalEntity)

    @Query("DELETE FROM grocery_buy_original WHERE meal_id = :mealId AND ingredient_id = :ingredientId")
    abstract suspend fun deleteBuyOriginal(mealId: Long, ingredientId: Long)

    companion object {
        /** The tables [loadOverlays] reads; a write to any of them changes the list. */
        val TABLES = arrayOf(
            "grocery_manual_item",
            "grocery_cart_entry",
            "grocery_dismissal",
            "grocery_buy_original",
        )
    }
}
