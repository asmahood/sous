package com.asmahood.sous.data.db.mapper

import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.MealSubstitutionEntity
import com.asmahood.sous.data.db.entity.PlanSlotEntity
import com.asmahood.sous.data.db.entity.PlanSlotPortionsEntity
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealSubstitution
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.SlotPortions

fun MealEntity.toModel() = Meal(
    id = id,
    status = status,
    portions = portions,
    leftoverPortions = leftoverPortions,
    cookedAt = cookedAt,
    ratingDismissed = ratingDismissed,
    createdAt = createdAt,
)

fun Meal.toEntity() = MealEntity(
    id = id,
    status = status,
    portions = portions,
    leftoverPortions = leftoverPortions,
    cookedAt = cookedAt,
    ratingDismissed = ratingDismissed,
    createdAt = createdAt,
)

fun MealDishEntity.toModel() = MealDish(
    id = id,
    mealId = mealId,
    recipeId = recipeId,
    recipeName = recipeName,
    role = role,
    rating = rating,
    ratedAt = ratedAt,
    forDishId = forDishId,
)

fun MealDish.toEntity() = MealDishEntity(
    id = id,
    mealId = mealId,
    recipeId = recipeId,
    recipeName = recipeName,
    role = role,
    rating = rating,
    ratedAt = ratedAt,
    forDishId = forDishId,
)

fun PlanSlotEntity.toModel() = PlanSlot(
    date = date,
    mealType = mealType,
    kind = kind,
    mealId = mealId,
    portions = portions,
    consumedAt = consumedAt,
)

fun PlanSlot.toEntity() = PlanSlotEntity(
    date = date,
    mealType = mealType,
    kind = kind,
    mealId = mealId,
    portions = portions,
    consumedAt = consumedAt,
)

fun MealSubstitutionEntity.toModel() = MealSubstitution(
    mealId = mealId,
    recipeIngredientId = recipeIngredientId,
    substitutionId = substitutionId,
)

fun MealSubstitution.toEntity() = MealSubstitutionEntity(
    mealId = mealId,
    recipeIngredientId = recipeIngredientId,
    substitutionId = substitutionId,
)

fun PlanSlotPortionsEntity.toModel() = SlotPortions(date = date, mealType = mealType, portions = portions)
