package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.relation.MealWithDishes
import kotlinx.coroutines.flow.Flow

/** Rating cooked meals' dishes and dismissing their rating prompt (#170). */
@Dao
interface RatingDao {
    @Query("SELECT * FROM meal WHERE id = :mealId")
    suspend fun getMeal(mealId: Long): MealEntity?

    @Query("SELECT * FROM meal_dish WHERE meal_id = :mealId ORDER BY id")
    suspend fun getDishes(mealId: Long): List<MealDishEntity>

    @Update
    suspend fun updateMeal(meal: MealEntity)

    @Update
    suspend fun updateDishes(dishes: List<MealDishEntity>)

    /**
     * Cooked meals whose rating prompt is still open: not dismissed, no dish rated, and at least
     * one main, side, snack or dessert to rate. Newest cooked first.
     */
    @Transaction
    @Query(
        """
        SELECT * FROM meal
        WHERE status = 'COOKED' AND rating_dismissed = 0
          AND NOT EXISTS (SELECT 1 FROM meal_dish d WHERE d.meal_id = meal.id AND d.rating IS NOT NULL)
          AND EXISTS (SELECT 1 FROM meal_dish d WHERE d.meal_id = meal.id AND d.role IN ('MAIN', 'SIDE', 'SNACK', 'DESSERT'))
        ORDER BY cooked_at DESC, id DESC
        """,
    )
    fun observeUnrated(): Flow<List<MealWithDishes>>
}
