package com.asmahood.sous.data.db.relation

import androidx.room.Embedded
import androidx.room.Relation
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.PlanSlotEntity

/** A meal with its dishes, in no particular order. */
data class MealWithDishes(
    @Embedded val meal: MealEntity,
    @Relation(parentColumn = "id", entityColumn = "meal_id")
    val dishes: List<MealDishEntity>,
)

/** A plan slot with the meal it cooks or eats the leftovers of (none for a Skip). */
data class PlanSlotWithMeal(
    @Embedded val slot: PlanSlotEntity,
    @Relation(entity = MealEntity::class, parentColumn = "meal_id", entityColumn = "id")
    val meal: MealWithDishes?,
)
