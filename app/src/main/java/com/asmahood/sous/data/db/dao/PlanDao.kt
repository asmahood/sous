package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.PlanSlotEntity
import com.asmahood.sous.data.db.entity.PlanSlotPortionsEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.relation.PlanSlotWithMeal
import com.asmahood.sous.engine.model.MealType
import java.time.Instant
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

    @Query("SELECT * FROM plan_slot WHERE meal_id = :mealId AND kind = 'COOK'")
    suspend fun getCookSlot(mealId: Long): PlanSlotEntity?

    /** Slots from [from] on, in no particular order. */
    @Query("SELECT * FROM plan_slot WHERE date >= :from")
    suspend fun getSlotsFrom(from: LocalDate): List<PlanSlotEntity>

    /**
     * Uneaten LEFTOVERS slots dated before [before] whose meal is cooked, in no particular order:
     * the ones the day rollover eats.
     */
    @Query(
        "SELECT s.* FROM plan_slot s JOIN meal m ON m.id = s.meal_id WHERE s.kind = 'LEFTOVERS' " +
            "AND s.consumed_at IS NULL AND s.date < :before AND m.status = 'COOKED'",
    )
    suspend fun getLeftoverSlotsToRollOver(before: LocalDate): List<PlanSlotEntity>

    /** Marks the slot at [mealType] on [date] eaten at [at]. */
    @Query("UPDATE plan_slot SET consumed_at = :at WHERE date = :date AND meal_type = :mealType")
    suspend fun markConsumed(date: LocalDate, mealType: MealType, at: Instant)

    /**
     * COOK slots dated before [before] whose meal is still planned, with their meals and dishes, in
     * no particular order: meals whose day passed without being cooked.
     */
    @Transaction
    @Query(
        "SELECT s.* FROM plan_slot s JOIN meal m ON m.id = s.meal_id WHERE s.kind = 'COOK' " +
            "AND s.date < :before AND m.status = 'PLANNED'",
    )
    fun observeMissedCookSlots(before: LocalDate): Flow<List<PlanSlotWithMeal>>

    /**
     * Fills an empty slot. A [slot] without portions takes the empty slot's portions override; the
     * override row goes either way, so a filled slot's portions are only ever on its row.
     */
    @Transaction
    suspend fun insertSlot(slot: PlanSlotEntity) {
        insertSlotRow(withOverride(slot))
        deleteSlotPortions(slot.date, slot.mealType)
    }

    /** [insertSlot] for each of [slots]. */
    @Transaction
    suspend fun insertSlots(slots: List<PlanSlotEntity>) {
        insertSlotRows(slots.map { withOverride(it) })
        slots.forEach { deleteSlotPortions(it.date, it.mealType) }
    }

    @Update
    suspend fun updateSlot(slot: PlanSlotEntity)

    @Insert
    suspend fun insertSlotRow(slot: PlanSlotEntity)

    @Insert
    suspend fun insertSlotRows(slots: List<PlanSlotEntity>)

    /** The portions override of the slot at [mealType] on [date], if it is empty and has one. */
    @Query("SELECT * FROM plan_slot_portions WHERE date = :date AND meal_type = :mealType")
    suspend fun getSlotPortions(date: LocalDate, mealType: MealType): PlanSlotPortionsEntity?

    @Upsert
    suspend fun upsertSlotPortions(override: PlanSlotPortionsEntity)

    @Query("DELETE FROM plan_slot_portions WHERE date = :date AND meal_type = :mealType")
    suspend fun deleteSlotPortions(date: LocalDate, mealType: MealType): Int

    /** Overrides of empty slots from [from] on, for the plan's leftover suggestions. */
    @Query("SELECT * FROM plan_slot_portions WHERE date >= :from")
    suspend fun getSlotPortionsFrom(from: LocalDate): List<PlanSlotPortionsEntity>

    /** Deletes the slot at [mealType] on [date], whatever it holds; returns the rows deleted (0 or 1). */
    @Query("DELETE FROM plan_slot WHERE date = :date AND meal_type = :mealType")
    suspend fun deleteSlot(date: LocalDate, mealType: MealType): Int

    /** Meals with an uneaten LEFTOVERS slot from [from] on. */
    @Query("SELECT DISTINCT meal_id FROM plan_slot WHERE kind = 'LEFTOVERS' AND consumed_at IS NULL AND date >= :from")
    suspend fun getMealIdsWithLeftoverSlotsFrom(from: LocalDate): List<Long>

    /** Planned meals whose COOK slot is from [from] to [to] inclusive. */
    @Query(
        "SELECT m.id FROM meal m JOIN plan_slot s ON s.meal_id = m.id AND s.kind = 'COOK' " +
            "WHERE m.status = 'PLANNED' AND s.date BETWEEN :from AND :to",
    )
    suspend fun getPlannedMealIdsCookedBetween(from: LocalDate, to: LocalDate): List<Long>

    /** Leftover items of meal [mealId] with portions left, in no particular order. */
    @Query("SELECT * FROM inventory_item WHERE kind = 'LEFTOVER' AND meal_id = :mealId AND amount > 0")
    suspend fun getLeftoverItems(mealId: Long): List<InventoryItemEntity>

    /** Meals with a leftover item that has portions left. */
    @Query("SELECT DISTINCT meal_id FROM inventory_item WHERE kind = 'LEFTOVER' AND meal_id IS NOT NULL AND amount > 0")
    suspend fun getMealIdsWithLeftoversInStock(): List<Long>

    @Query("SELECT * FROM meal_dish WHERE meal_id = :mealId")
    suspend fun getDishes(mealId: Long): List<MealDishEntity>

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

    @Update
    suspend fun updateDish(dish: MealDishEntity)

    /** Deletes meal [mealId]'s rub or marinade dishes. */
    @Query("DELETE FROM meal_dish WHERE meal_id = :mealId AND role = 'SEASONING'")
    suspend fun deleteSeasoningDishes(mealId: Long)

    @Query("SELECT * FROM recipe WHERE id IN (:ids)")
    suspend fun getRecipes(ids: Collection<Long>): List<RecipeEntity>
}

/** [slot], taking the empty slot's portions override when it sets no portions itself. */
private suspend fun PlanDao.withOverride(slot: PlanSlotEntity): PlanSlotEntity =
    if (slot.portions != null) slot else slot.copy(portions = getSlotPortions(slot.date, slot.mealType)?.portions)
