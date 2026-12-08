package com.asmahood.sous.data.rating

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.relation.MealWithDishes
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.Rating
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** [RatingRepository] backed by the Room database. */
@Singleton
class OfflineRatingRepository @Inject constructor(
    private val db: SousDatabase,
    private val clock: Clock,
) : RatingRepository {

    private val dao = db.ratingDao()

    override val unratedMeals: Flow<List<UnratedMeal>> =
        dao.observeUnrated().map { rows -> rows.map { it.toUnratedMeal() } }

    override suspend fun rate(mealId: Long, ratings: Map<Long, Rating?>): RateResult = db.withTransaction {
        val meal = cookedMeal(mealId) ?: return@withTransaction missing(mealId)
        val dishes = dao.getDishes(mealId).associateBy { it.id }
        ratings.keys.forEach { id ->
            val dish = requireNotNull(dishes[id]) { "dish $id is not a dish of meal $mealId" }
            require(dish.role in RATEABLE) { "dish $id is a ${dish.role} dish, which isn't rated here" }
        }
        val now = clock.instant()
        val changed = ratings.mapNotNull { (id, rating) ->
            val dish = dishes.getValue(id)
            if (dish.rating == rating) null else dish.copy(rating = rating, ratedAt = rating?.let { now })
        }
        if (changed.isNotEmpty()) dao.updateDishes(changed)
        close(meal)
        RateResult.Saved
    }

    override suspend fun dismiss(mealId: Long): RateResult = db.withTransaction {
        val meal = cookedMeal(mealId) ?: return@withTransaction missing(mealId)
        close(meal)
        RateResult.Saved
    }

    /** The meal if it exists and is cooked. */
    private suspend fun cookedMeal(mealId: Long): MealEntity? =
        dao.getMeal(mealId)?.takeIf { it.status == MealStatus.COOKED }

    private suspend fun missing(mealId: Long): RateResult =
        if (dao.getMeal(mealId) == null) RateResult.MealNotFound else RateResult.NotCooked

    private suspend fun close(meal: MealEntity) {
        if (!meal.ratingDismissed) dao.updateMeal(meal.copy(ratingDismissed = true))
    }

    private fun MealWithDishes.toUnratedMeal() = UnratedMeal(
        mealId = meal.id,
        cookedAt = meal.cookedAt,
        dishes = dishes.sortedBy { it.id }.map { RateableDish(it.id, it.recipeId, it.recipeName, it.role) },
    )

    private companion object {
        val RATEABLE = setOf(DishRole.MAIN, DishRole.SIDE)
    }
}
