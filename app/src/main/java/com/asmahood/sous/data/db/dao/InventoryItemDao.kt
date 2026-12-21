package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Update
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.asmahood.sous.data.db.entity.CategoryEntity
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientFtsEntity
import com.asmahood.sous.data.db.entity.InventoryEventEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.relation.InventoryListRow
import com.asmahood.sous.data.db.relation.RefreezeFacts
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.RecipeType
import kotlinx.coroutines.flow.Flow

@Dao
interface InventoryItemDao {
    /** The in-stock batches of the ingredient with [ingredientId], oldest first. */
    @Query("SELECT * FROM inventory_item WHERE kind = 'INGREDIENT' AND ingredient_id = :ingredientId ORDER BY added_at, id")
    fun observeForIngredient(ingredientId: Long): Flow<List<InventoryItemEntity>>

    /** The in-stock batches of the ingredient with [ingredientId], oldest first. */
    @Query("SELECT * FROM inventory_item WHERE kind = 'INGREDIENT' AND ingredient_id = :ingredientId ORDER BY added_at, id")
    suspend fun getForIngredient(ingredientId: Long): List<InventoryItemEntity>

    /**
     * The oldest level-tracked batch of the ingredient with [ingredientId] at [location], or null.
     * Adding a level-tracked ingredient updates this item instead of making a second one.
     */
    @Query(
        "SELECT * FROM inventory_item WHERE kind = 'INGREDIENT' AND ingredient_id = :ingredientId " +
            "AND location = :location AND level IS NOT NULL ORDER BY added_at, id LIMIT 1",
    )
    suspend fun getLevelItem(ingredientId: Long, location: Location): InventoryItemEntity?

    /**
     * Days the leftovers of meal [mealId] keep in the fridge: the lowest "leftovers keep" days of
     * its dishes' recipes. Null when the meal has no dish with a recipe that sets one.
     */
    @Query(
        "SELECT MIN(r.leftovers_keep_days) FROM meal_dish md JOIN recipe r ON r.id = md.recipe_id " +
            "WHERE md.meal_id = :mealId",
    )
    suspend fun getLeftoverKeepDays(mealId: Long): Int?

    /**
     * Ingredient batches, leftovers and prepared items that are in stock, at [location] or
     * anywhere when null, in no particular order. Exact batches and leftovers at zero are left
     * out; level items are kept at any level, Out included. With [matchExpressions] (FTS4 MATCH
     * syntax, one per typed word) only ingredient batches whose ingredient matches every
     * expression by name or alias are kept; leftovers and prepared items are always returned and
     * narrowed by the caller. Re-emits when items,
     * ingredients, categories, aliases or the search index change. Each ingredient row carries the
     * ingredient's total across every location, whatever [location] is, for the keep-stocked rule.
     */
    fun observeInStock(location: Location?, matchExpressions: List<String>): Flow<List<InventoryListRow>> {
        val args = mutableListOf<Any>()
        val sql = StringBuilder(
            """
            SELECT it.*, ing.name AS ingredient_name, ing.base_unit AS ingredient_base_unit,
                ing.each_unit_name AS ingredient_each_unit_name, c.id AS category_id,
                c.name AS category_name, c.sort_order AS category_sort_order,
                ing.tracking_mode AS ingredient_tracking_mode, ing.keep_stocked_min AS ingredient_keep_stocked_min,
                (SELECT SUM(b.amount) FROM inventory_item b WHERE b.kind = 'INGREDIENT'
                    AND b.ingredient_id = it.ingredient_id) AS ingredient_total,
                ($THAWED_AT_SQL) AS thawed_at
            FROM inventory_item it
            LEFT JOIN ingredient ing ON ing.id = it.ingredient_id
            LEFT JOIN category c ON c.id = ing.category_id
            WHERE it.kind IN ('INGREDIENT', 'LEFTOVER', 'PREPARED') AND (it.amount IS NULL OR it.amount > 0)
            """.trimIndent(),
        )
        if (location != null) {
            sql.append(" AND it.location = ?")
            args += location.name
        }
        if (matchExpressions.isNotEmpty()) {
            sql.append(" AND (it.kind IN ('LEFTOVER', 'PREPARED')")
            matchExpressions.forEachIndexed { index, expression ->
                sql.append(if (index == 0) " OR (" else " AND ")
                sql.append("it.ingredient_id IN (SELECT rowid FROM ingredient_fts WHERE ingredient_fts MATCH ?)")
                args += expression
            }
            sql.append("))")
        }
        return observeInStockRaw(SimpleSQLiteQuery(sql.toString(), args.toTypedArray()))
    }

    @RawQuery(
        observedEntities = [
            InventoryItemEntity::class,
            IngredientEntity::class,
            CategoryEntity::class,
            IngredientAliasEntity::class,
            IngredientFtsEntity::class,
            InventoryEventEntity::class,
        ],
    )
    fun observeInStockRaw(query: SupportSQLiteQuery): Flow<List<InventoryListRow>>

    /**
     * What decides whether item [itemId] may be refrozen ([com.asmahood.sous.data.inventory.Refreeze]):
     * its ingredient's category name (null for leftovers and prepared items) and when it last moved
     * out of the freezer. Null once the item is deleted.
     */
    @Query(
        "SELECT c.name AS category_name, ($THAWED_AT_SQL) AS thawed_at FROM inventory_item it " +
            "LEFT JOIN ingredient ing ON ing.id = it.ingredient_id LEFT JOIN category c ON c.id = ing.category_id " +
            "WHERE it.id = :itemId",
    )
    fun observeRefreezeFacts(itemId: Long): Flow<RefreezeFacts?>

    /** The item with [id]; null once it is deleted. */
    @Query("SELECT * FROM inventory_item WHERE id = :id")
    fun observeById(id: Long): Flow<InventoryItemEntity?>

    @Query("SELECT * FROM inventory_item WHERE id = :id")
    suspend fun getById(id: Long): InventoryItemEntity?

    /** Inserts [item]; a non-zero id is kept (undo recreates a deleted item under its id). */
    @Insert
    suspend fun insert(item: InventoryItemEntity): Long

    @Query("SELECT EXISTS(SELECT 1 FROM meal WHERE id = :mealId)")
    suspend fun mealExists(mealId: Long): Boolean

    /** The "leftovers keep" days of recipe [recipeId]; null when it sets none or is deleted. */
    @Query("SELECT leftovers_keep_days FROM recipe WHERE id = :recipeId")
    suspend fun getRecipeKeepDays(recipeId: Long): Int?

    /** The type of recipe [recipeId]; null once it is deleted. */
    @Query("SELECT type FROM recipe WHERE id = :recipeId")
    suspend fun getRecipeType(recipeId: Long): RecipeType?

    @Query("SELECT EXISTS(SELECT 1 FROM recipe WHERE id = :recipeId)")
    suspend fun recipeExists(recipeId: Long): Boolean

    @Update
    suspend fun update(item: InventoryItemEntity)

    @Delete
    suspend fun delete(item: InventoryItemEntity)
}

/** When item `it` last moved out of the freezer (a MOVE event from it); null when never. */
private const val THAWED_AT_SQL =
    "SELECT MAX(e.occurred_at) FROM inventory_event e WHERE e.inventory_item_id = it.id " +
        "AND e.type = 'MOVE' AND e.location_from = 'FREEZER'"
