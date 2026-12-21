package com.asmahood.sous.data.plan

import com.asmahood.sous.data.db.dao.PlanDao
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.baseOf

/** A new dish of meal [mealId] for [recipe] (name copied, no rating), going with dish [forDishId] if a seasoning. */
internal fun mealDish(mealId: Long, recipe: RecipeEntity, role: DishRole, forDishId: Long? = null) = MealDishEntity(
    mealId = mealId,
    recipeId = recipe.id,
    recipeName = recipe.name,
    role = role,
    rating = null,
    ratedAt = null,
    forDishId = forDishId,
)

/**
 * Inserts a new meal's dishes (#364): [main], each of [sides] in order, then the seasoning of
 * each that has one in [seasonings] (by base recipe id), the main's first, each going with its
 * base's dish ([MealDishEntity.forDishId]). Call in a transaction.
 */
internal suspend fun PlanDao.insertMealDishes(
    mealId: Long,
    main: RecipeEntity,
    sides: List<RecipeEntity>,
    seasonings: Map<Long, RecipeEntity>,
) {
    val bases = listOf(main to insertDish(mealDish(mealId, main, DishRole.MAIN))) +
        sides.map { it to insertDish(mealDish(mealId, it, DishRole.SIDE)) }
    for ((base, dishId) in bases) {
        seasonings[base.id]?.let { insertDish(mealDish(mealId, it, DishRole.SEASONING, forDishId = dishId)) }
    }
}

/** The SEASONING dishes of [dishes] (one meal's) that go with dish [base] ([baseOf]). */
internal fun seasoningsOf(dishes: List<MealDishEntity>, base: MealDishEntity): List<MealDishEntity> {
    val models = dishes.map { it.toModel() }
    return dishes.filterIndexed { i, dish ->
        dish.role == DishRole.SEASONING && baseOf(models[i], models)?.id == base.id
    }
}
