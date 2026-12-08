package com.asmahood.sous.data.plan

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.PlanSlotEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.data.db.relation.PlanSlotWithMeal
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.SlotKind
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** [PlanRepository] backed by the Room database. */
@Singleton
class OfflinePlanRepository @Inject constructor(
    private val db: SousDatabase,
    private val clock: Clock,
    private val settingsRepository: SettingsRepository,
) : PlanRepository {

    private val planDao = db.planDao()

    override fun observeSlots(from: LocalDate, to: LocalDate): Flow<List<PlanEntry>> =
        planDao.observeSlots(from, to).map { rows -> rows.map { it.toEntry() }.sortedWith(SLOT_ORDER) }

    override suspend fun defaultPortions(mealType: MealType, mainRecipeId: Long): Int? {
        val recipe = planDao.getRecipes(listOf(mainRecipeId)).singleOrNull() ?: return null
        return defaultPortions(recipe, mealType, settingsRepository.settings.first())
    }

    override suspend fun addMeal(
        slot: SlotRef,
        mainRecipeId: Long,
        sideRecipeIds: List<Long>,
        portions: Int?,
    ): AddMealResult {
        require(portions == null || portions > 0) { "portions must be positive, was $portions" }
        val sides = sideRecipeIds.distinct() - mainRecipeId
        val settings = settingsRepository.settings.first()

        return db.withTransaction {
            planDao.getSlot(slot.date, slot.mealType)?.let { return@withTransaction AddMealResult.SlotTaken(it.toModel()) }
            val recipes = planDao.getRecipes(sides + mainRecipeId).associateBy { it.id }
            val main = recipes[mainRecipeId] ?: return@withTransaction AddMealResult.RecipeNotFound
            if (sides.any { it !in recipes }) return@withTransaction AddMealResult.RecipeNotFound
            recipes.values.forEach { recipe ->
                require(recipe.type == RecipeType.MAIN || recipe.type == RecipeType.SIDE) {
                    "recipe ${recipe.id} is a ${recipe.type}, which can't be planned as a dish"
                }
            }

            val cooked = portions ?: defaultPortions(main, slot.mealType, settings)
            val mealId = planDao.insertMeal(
                MealEntity(
                    status = MealStatus.PLANNED,
                    portions = cooked,
                    leftoverPortions = null,
                    cookedAt = null,
                    ratingDismissed = false,
                    createdAt = clock.instant().truncatedTo(ChronoUnit.MILLIS),
                ),
            )
            planDao.insertDishes(
                listOf(dish(mealId, main, DishRole.MAIN)) + sides.map { dish(mealId, recipes.getValue(it), DishRole.SIDE) },
            )
            planDao.insertSlot(
                PlanSlotEntity(
                    date = slot.date,
                    mealType = slot.mealType,
                    kind = SlotKind.COOK,
                    mealId = mealId,
                    portions = null,
                    consumedAt = null,
                ),
            )
            AddMealResult.Added(mealId, cooked)
        }
    }

    override suspend fun skip(slot: SlotRef): SkipResult = db.withTransaction {
        val current = planDao.getSlot(slot.date, slot.mealType)
        when {
            current == null -> {
                planDao.insertSlot(
                    PlanSlotEntity(
                        date = slot.date,
                        mealType = slot.mealType,
                        kind = SlotKind.SKIP,
                        mealId = null,
                        portions = null,
                        consumedAt = null,
                    ),
                )
                SkipResult.Skipped
            }
            current.kind == SlotKind.SKIP -> SkipResult.Skipped
            else -> SkipResult.SlotTaken(current.toModel())
        }
    }

    override suspend fun clearSkip(slot: SlotRef): Boolean = planDao.deleteSkip(slot.date, slot.mealType) > 0

    override suspend fun setPortions(mealId: Long, portions: Int): PlanChangeResult {
        require(portions > 0) { "portions must be positive, was $portions" }
        return db.withTransaction {
            val meal = planDao.getMeal(mealId) ?: return@withTransaction PlanChangeResult.NotFound
            if (meal.status != MealStatus.PLANNED) return@withTransaction PlanChangeResult.NotPlanned
            if (meal.portions != portions) planDao.updateMeal(meal.copy(portions = portions))
            PlanChangeResult.Changed
        }
    }

    override suspend fun removeMeal(mealId: Long): RemoveMealResult = db.withTransaction {
        val meal = planDao.getMeal(mealId) ?: return@withTransaction RemoveMealResult.NotFound
        if (meal.status != MealStatus.PLANNED) return@withTransaction RemoveMealResult.NotPlanned
        val emptied = planDao.getLeftoverSlots(mealId)
            .map { SlotRef(it.date, it.mealType) }
            .sortedWith(compareBy({ it.date }, { it.mealType.ordinal }))
        planDao.deleteMeal(mealId)
        RemoveMealResult.Removed(emptied)
    }

    private fun dish(mealId: Long, recipe: RecipeEntity, role: DishRole) = MealDishEntity(
        mealId = mealId,
        recipeId = recipe.id,
        recipeName = recipe.name,
        role = role,
        rating = null,
        ratedAt = null,
    )

    private companion object {
        val SLOT_ORDER: Comparator<PlanEntry> = compareBy({ it.slot.date }, { it.slot.mealType.ordinal })

        fun defaultPortions(recipe: RecipeEntity, mealType: MealType, settings: Settings): Int {
            val slotPortions = when (mealType) {
                MealType.LUNCH -> settings.lunchPortions
                MealType.DINNER -> settings.dinnerPortions
            }
            return maxOf(recipe.servings, slotPortions)
        }

        fun PlanSlotWithMeal.toEntry() = PlanEntry(
            slot = slot.toModel(),
            meal = meal?.meal?.toModel(),
            dishes = meal?.dishes.orEmpty()
                .sortedWith(compareBy({ it.role.ordinal }, { it.id }))
                .map { it.toModel() },
        )
    }
}
