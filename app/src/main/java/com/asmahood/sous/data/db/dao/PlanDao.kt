package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.PlanSlotEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.relation.PlanSlotWithMeal
import com.asmahood.sous.engine.model.MealType
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/** Meal, dish and plan-slot reads and writes for the meal planner (#178). */
@Dao
interface PlanDao {
    /** Slots from [from] to [to] inclusive with their meals and dishes, in no particular order. */
    @Transaction
    @Query("SELECT * FROM plan_slot WHERE date BETWEEN :from AND :to")
    fun observeSlots(from: LocalDate, to: LocalDate): Flow<List<PlanSlotWithMeal>>

    @Query("SELECT * FROM plan_slot WHERE date = :date AND meal_type = :mealType")
    suspend fun getSlot(date: LocalDate, mealType: MealType): PlanSlotEntity?

    @Query("SELECT * FROM plan_slot WHERE meal_id = :mealId AND kind = 'LEFTOVERS'")
    suspend fun getLeftoverSlots(mealId: Long): List<PlanSlotEntity>

    @Insert
    suspend fun insertSlot(slot: PlanSlotEntity)

    /** Deletes the SKIP slot at [mealType] on [date]; returns the rows deleted (0 or 1). */
    @Query("DELETE FROM plan_slot WHERE date = :date AND meal_type = :mealType AND kind = 'SKIP'")
    suspend fun deleteSkip(date: LocalDate, mealType: MealType): Int

    @Query("SELECT * FROM meal WHERE id = :mealId")
    suspend fun getMeal(mealId: Long): MealEntity?

    @Insert
    suspend fun insertMeal(meal: MealEntity): Long

    @Update
    suspend fun updateMeal(meal: MealEntity)

    /** Deletes meal [mealId]; its dishes and plan slots go with it (their foreign keys cascade). */
    @Query("DELETE FROM meal WHERE id = :mealId")
    suspend fun deleteMeal(mealId: Long)

    @Insert
    suspend fun insertDishes(dishes: List<MealDishEntity>)

    @Query("SELECT * FROM recipe WHERE id IN (:ids)")
    suspend fun getRecipes(ids: Collection<Long>): List<RecipeEntity>
}
