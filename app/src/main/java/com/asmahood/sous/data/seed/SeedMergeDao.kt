package com.asmahood.sous.data.seed

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import com.asmahood.sous.data.db.entity.CategoryEntity
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientNutritionEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity

/** Writes used only by [SeedMerger]. */
@Dao
interface SeedMergeDao {

    @Query("SELECT * FROM category")
    suspend fun categories(): List<CategoryEntity>

    @Insert
    suspend fun insertCategory(category: CategoryEntity): Long

    @Update
    suspend fun updateCategory(category: CategoryEntity)

    @Query("SELECT * FROM ingredient")
    suspend fun ingredients(): List<IngredientEntity>

    @Query("SELECT COUNT(*) FROM ingredient WHERE seed_key IS NOT NULL")
    suspend fun countSeededIngredients(): Int

    @Insert
    suspend fun insertIngredient(ingredient: IngredientEntity): Long

    @Update
    suspend fun updateIngredient(ingredient: IngredientEntity)

    @Query("DELETE FROM ingredient_alias WHERE ingredient_id = :ingredientId AND is_seeded = 1")
    suspend fun deleteSeededAliases(ingredientId: Long)

    /** Skips aliases already used by any ingredient. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAliases(aliases: List<IngredientAliasEntity>)

    @Query("DELETE FROM ingredient_unit WHERE ingredient_id = :ingredientId AND is_seeded = 1")
    suspend fun deleteSeededUnits(ingredientId: Long)

    /** Skips units the ingredient already has (e.g. ones the user added). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertUnits(units: List<IngredientUnitEntity>)

    @Query("SELECT * FROM ingredient_nutrition WHERE ingredient_id = :ingredientId")
    suspend fun nutrition(ingredientId: Long): IngredientNutritionEntity?

    @Upsert
    suspend fun upsertNutrition(nutrition: IngredientNutritionEntity)

    @Query("DELETE FROM ingredient_nutrition WHERE ingredient_id = :ingredientId")
    suspend fun deleteNutrition(ingredientId: Long)

    /** Skips cuisines that already exist by name. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCuisines(cuisines: List<CuisineEntity>)

    /**
     * Rewrites the search rows for [ingredientIds] from current data, and drops
     * rows for ids that no longer exist. Same contract as the catalog's
     * `IngredientSearchDao.rebuild`, which replaces this once it lands.
     */
    @Transaction
    suspend fun rebuildSearchRows(ingredientIds: List<Long>) {
        ingredientIds.chunked(SQL_BATCH).forEach { batch ->
            deleteSearchRows(batch)
            insertSearchRows(batch)
        }
    }

    @Query("DELETE FROM ingredient_fts WHERE rowid IN (:ingredientIds)")
    suspend fun deleteSearchRows(ingredientIds: List<Long>)

    /** One search row per ingredient: its name and its aliases joined with ", ". */
    @Query(
        "INSERT INTO ingredient_fts (rowid, name, aliases) " +
            "SELECT i.id, i.name, IFNULL((SELECT group_concat(a.alias, ', ') FROM ingredient_alias a " +
            "WHERE a.ingredient_id = i.id), '') FROM ingredient i WHERE i.id IN (:ingredientIds)",
    )
    suspend fun insertSearchRows(ingredientIds: List<Long>)
}

/** Stays well under SQLite's bound-variable limit. */
private const val SQL_BATCH = 500
