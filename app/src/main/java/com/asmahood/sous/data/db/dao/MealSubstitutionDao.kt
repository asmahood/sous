package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import com.asmahood.sous.data.db.entity.MealSubstitutionEntity
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity

/**
 * The substitution chosen per recipe line of a meal (#30 AC3): a planned meal's choices
 * ([com.asmahood.sous.data.plan.PlanRepository.setSubstitution]) and what a cooked meal used
 * ([com.asmahood.sous.data.cook.CookRepository.markCooked]).
 */
@Dao
interface MealSubstitutionDao {
    @Query("SELECT * FROM meal_substitution WHERE meal_id = :mealId ORDER BY recipe_ingredient_id")
    suspend fun getForMeal(mealId: Long): List<MealSubstitutionEntity>

    /** Adds the row, or replaces the meal's choice for the line. */
    @Upsert
    suspend fun upsert(row: MealSubstitutionEntity)

    @Insert
    suspend fun insertAll(rows: List<MealSubstitutionEntity>)

    @Query("DELETE FROM meal_substitution WHERE meal_id = :mealId AND recipe_ingredient_id = :recipeIngredientId")
    suspend fun delete(mealId: Long, recipeIngredientId: Long): Int

    @Query("DELETE FROM meal_substitution WHERE meal_id = :mealId")
    suspend fun deleteForMeal(mealId: Long): Int

    /**
     * Deletes planned meals' choices of substitution [substitutionId], before it is deleted, so
     * those lines go back to the in-stock default rather than to the original (a NULL row). Cooked
     * meals keep theirs (the foreign key sets them NULL).
     */
    @Query(
        """
        DELETE FROM meal_substitution WHERE substitution_id = :substitutionId
            AND meal_id IN (SELECT id FROM meal WHERE status = 'PLANNED')
        """,
    )
    suspend fun deletePlannedFor(substitutionId: Long): Int

    @Query("SELECT id FROM substitution WHERE id IN (:ids)")
    suspend fun existingSubstitutionIds(ids: Collection<Long>): List<Long>

    @Query("SELECT id FROM recipe_ingredient WHERE id IN (:ids)")
    suspend fun existingLineIds(ids: Collection<Long>): List<Long>

    @Query("SELECT * FROM recipe_ingredient WHERE id = :id")
    suspend fun getLine(id: Long): RecipeIngredientEntity?
}
