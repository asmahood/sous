package com.asmahood.sous.data.seed

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import com.asmahood.sous.data.db.entity.CategoryEntity
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientNutritionEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.entity.SubstitutionEntity
import com.asmahood.sous.data.db.entity.SubstitutionPartEntity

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

    @Query("SELECT * FROM ingredient_alias")
    suspend fun aliases(): List<IngredientAliasEntity>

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

    @Query("SELECT name FROM cuisine")
    suspend fun cuisineNames(): List<String>

    /** Skips cuisines that already exist by name. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCuisines(cuisines: List<CuisineEntity>)

    /** Substitutions that came from the seed (edited and hidden ones included). */
    @Query("SELECT * FROM substitution WHERE seed_key IS NOT NULL")
    suspend fun seededSubstitutions(): List<SubstitutionEntity>

    @Insert
    suspend fun insertSubstitution(substitution: SubstitutionEntity): Long

    @Update
    suspend fun updateSubstitution(substitution: SubstitutionEntity)

    @Query("DELETE FROM substitution_part WHERE substitution_id = :substitutionId")
    suspend fun deleteSubstitutionParts(substitutionId: Long)

    @Insert
    suspend fun insertSubstitutionParts(parts: List<SubstitutionPartEntity>)
}
