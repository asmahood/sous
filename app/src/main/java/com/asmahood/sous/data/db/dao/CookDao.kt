package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.PlanSlotEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.engine.model.MealType
import java.time.LocalDate

/** Meal, dish and plan-slot writes for marking a meal cooked (#164) and undoing it (#165). */
@Dao
interface CookDao {
    @Query("SELECT * FROM meal WHERE id = :mealId")
    suspend fun getMeal(mealId: Long): MealEntity?

    @Insert
    suspend fun insertMeal(meal: MealEntity): Long

    @Update
    suspend fun updateMeal(meal: MealEntity)

    /** Deletes [meal] with its dishes and plan slots (their foreign keys cascade). */
    @Delete
    suspend fun deleteMeal(meal: MealEntity)

    @Insert
    suspend fun insertDishes(dishes: List<MealDishEntity>): List<Long>

    @Query("SELECT * FROM meal_dish WHERE meal_id = :mealId ORDER BY id")
    suspend fun getDishes(mealId: Long): List<MealDishEntity>

    @Query("SELECT COUNT(*) FROM meal_dish WHERE meal_id = :mealId AND (rating IS NOT NULL OR rated_at IS NOT NULL)")
    suspend fun countRatedDishes(mealId: Long): Int

    @Query("SELECT * FROM plan_slot WHERE date = :date AND meal_type = :mealType")
    suspend fun getSlot(date: LocalDate, mealType: MealType): PlanSlotEntity?

    @Insert
    suspend fun insertSlot(slot: PlanSlotEntity)

    @Query("SELECT * FROM recipe WHERE id IN (:ids)")
    suspend fun getRecipes(ids: Collection<Long>): List<RecipeEntity>
}
