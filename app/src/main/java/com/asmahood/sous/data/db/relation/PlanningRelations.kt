package com.asmahood.sous.data.db.relation

import androidx.room.Embedded
import androidx.room.Relation
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity

/** A meal with its dishes, in no particular order. */
data class MealWithDishes(
    @Embedded val meal: MealEntity,
    @Relation(parentColumn = "id", entityColumn = "meal_id")
    val dishes: List<MealDishEntity>,
)
