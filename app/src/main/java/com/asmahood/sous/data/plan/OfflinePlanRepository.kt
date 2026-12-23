package com.asmahood.sous.data.plan

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.MealSubstitutionEntity
import com.asmahood.sous.data.db.entity.PlanSlotEntity
import com.asmahood.sous.data.db.entity.PlanSlotPortionsEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.data.db.relation.PlanSlotWithMeal
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.kitchen.toKitchenSettings
import com.asmahood.sous.data.recipe.RecipeDefaults
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.RecipeTypes
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SeasoningRules
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.pairing.MarinadeTiming
import com.asmahood.sous.engine.pairing.SeasoningPicker
import com.asmahood.sous.engine.plan.LeftoverAllocator
import com.asmahood.sous.engine.plan.LeftoverFill
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.substitution.SubstituteChoice
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * [PlanRepository] backed by the Room database. Pre-selecting a rub or marinade reads the current
 * [KitchenStateRepository.state] (only for a rubbed or marinated main); the kitchen state reads
 * the database itself, never this repository.
 */
@Singleton
class OfflinePlanRepository @Inject constructor(
    private val db: SousDatabase,
    private val clock: Clock,
    private val settingsRepository: SettingsRepository,
    private val kitchenStateRepository: KitchenStateRepository,
) : PlanRepository {

    private val planDao = db.planDao()
    private val itemDao = db.inventoryItemDao()
    private val mealSubstitutionDao = db.mealSubstitutionDao()
    private val substitutionDao = db.substitutionDao()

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
        // Each base's pre-selected seasoning, by base recipe id: the main's and each side's.
        val picks = planDao.getRecipes(listOf(mainRecipeId)).singleOrNull()?.let { main ->
            val override = planDao.getSlotPortions(slot.date, slot.mealType)?.portions
            val cooking = portions ?: defaultPortions(main, slot.mealType, settings, override)
            (listOf(main) + planDao.getRecipes(sides)).mapNotNull { base ->
                defaultSeasoning(base, cooking)?.let { base.id to it }
            }.toMap()
        }.orEmpty()

        return db.withTransaction {
            planDao.getSlot(slot.date, slot.mealType)?.let { return@withTransaction AddMealResult.SlotTaken(it.toModel()) }
            val recipes = planDao.getRecipes(sides + mainRecipeId).associateBy { it.id }
            val main = recipes[mainRecipeId] ?: return@withTransaction AddMealResult.RecipeNotFound
            if (sides.any { it !in recipes }) return@withTransaction AddMealResult.RecipeNotFound
            recipes.values.forEach { recipe ->
                require(RecipeTypes.isPlannable(recipe.type)) {
                    "recipe ${recipe.id} is a ${recipe.type}, which can't be planned as a dish"
                }
            }

            val override = planDao.getSlotPortions(slot.date, slot.mealType)?.portions
            val cooked = portions ?: defaultPortions(main, slot.mealType, settings, override)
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
            // The picks are re-read here: they may have been deleted since.
            val picked = planDao.getRecipes(picks.values.distinct()).associateBy { it.id }
            val seasonings = picks.mapNotNull { (baseId, pick) -> picked[pick]?.let { baseId to it } }.toMap()
            planDao.insertMealDishes(mealId, main, sides.map { recipes.getValue(it) }, seasonings)
            val seasoning = seasonings[main.id]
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
            AddMealResult.Added(
                mealId = mealId,
                portions = cooked,
                seasoningId = seasoning?.id,
                tooLate = seasoning?.let { tooLate(it, main, slot, settings) },
                sideSeasoningIds = sides.mapNotNull { side -> seasonings[side]?.let { side to it.id } }.toMap(),
                sideDishIds = planDao.getDishes(mealId).filter { it.role == DishRole.SIDE && it.recipeId != null }
                    .associate { it.recipeId!! to it.id },
            )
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

    override suspend fun clearSkip(slot: SlotRef): Boolean {
        val settings = settingsRepository.settings.first()
        return db.withTransaction {
            val current = planDao.getSlot(slot.date, slot.mealType)
            if (current == null || current.kind != SlotKind.SKIP) return@withTransaction false
            keepPortions(current, settings)
            planDao.deleteSkip(slot.date, slot.mealType) > 0
        }
    }

    override suspend fun setPortions(mealId: Long, portions: Int): PlanChangeResult {
        require(portions > 0) { "portions must be positive, was $portions" }
        val settings = settingsRepository.settings.first()
        return db.withTransaction {
            val meal = planDao.getMeal(mealId) ?: return@withTransaction PlanChangeResult.NotFound
            if (meal.status != MealStatus.PLANNED) return@withTransaction PlanChangeResult.NotPlanned
            if (meal.portions == portions) return@withTransaction PlanChangeResult.Changed()
            val updated = meal.copy(portions = portions)
            planDao.updateMeal(updated)
            PlanChangeResult.Changed(clearUncovered(updated, settings))
        }
    }

    override suspend fun removeMeal(mealId: Long): RemoveMealResult {
        val settings = settingsRepository.settings.first()
        return db.withTransaction { removeMeal(mealId, settings) }
    }

    /** [removeMeal], keeping each of its slots' portions as that slot's override. Call in a transaction. */
    private suspend fun removeMeal(mealId: Long, settings: Settings): RemoveMealResult {
        val meal = planDao.getMeal(mealId) ?: return RemoveMealResult.NotFound
        if (meal.status != MealStatus.PLANNED) return RemoveMealResult.NotPlanned
        val leftoverSlots = planDao.getLeftoverSlots(mealId)
        (listOfNotNull(planDao.getCookSlot(mealId)) + leftoverSlots).forEach { keepPortions(it, settings) }
        val emptied = leftoverSlots
            .map { SlotRef(it.date, it.mealType) }
            .sortedWith(compareBy({ it.date }, { it.mealType.ordinal }))
        planDao.deleteMeal(mealId)
        return RemoveMealResult.Removed(emptied)
    }

    override suspend fun skipMeal(mealId: Long): RemoveMealResult {
        val settings = settingsRepository.settings.first()
        return db.withTransaction {
            val meal = planDao.getMeal(mealId) ?: return@withTransaction RemoveMealResult.NotFound
            if (meal.status != MealStatus.PLANNED) return@withTransaction RemoveMealResult.NotPlanned
            val cook = planDao.getCookSlot(mealId)
            val removed = removeMeal(mealId, settings)
            cook?.let { skip(SlotRef(it.date, it.mealType)) }
            removed
        }
    }

    override suspend fun setSlotPortions(slot: SlotRef, portions: Int?): SetSlotPortionsResult {
        require(portions == null || portions > 0) { "portions must be positive, was $portions" }
        val settings = settingsRepository.settings.first()
        return db.withTransaction {
            val today = today()
            if (slot.date.isBefore(today)) return@withTransaction SetSlotPortionsResult.InPast
            val current = planDao.getSlot(slot.date, slot.mealType)
            when (current?.kind) {
                null -> {
                    if (portions == null) {
                        planDao.deleteSlotPortions(slot.date, slot.mealType)
                    } else {
                        planDao.upsertSlotPortions(PlanSlotPortionsEntity(slot.date, slot.mealType, portions))
                    }
                    SetSlotPortionsResult.Set()
                }
                SlotKind.SKIP -> {
                    planDao.updateSlot(current.copy(portions = portions))
                    SetSlotPortionsResult.Set()
                }
                SlotKind.COOK -> {
                    val meal = current.mealId?.let { planDao.getMeal(it) }
                    if (meal == null || meal.status != MealStatus.PLANNED) {
                        return@withTransaction SetSlotPortionsResult.NotEditable
                    }
                    planDao.updateSlot(current.copy(portions = portions))
                    val leftovers = leftoversOf(meal, settings, today)
                    val eaten = (portions ?: settings.portionsFor(slot.mealType)) + leftovers.claims.sumOf { it.portions }
                    SetSlotPortionsResult.Set(
                        cook = CookPortions(meal.id, meal.portions, eaten),
                        uncoveredSlots = LeftoverCoverage.uncovered(leftovers.sources, leftovers.claims).map { it.slot },
                    )
                }
                SlotKind.LEFTOVERS -> {
                    val meal = current.mealId?.let { planDao.getMeal(it) }
                    if (meal == null || current.consumedAt != null) return@withTransaction SetSlotPortionsResult.NotEditable
                    planDao.updateSlot(current.copy(portions = portions))
                    val leftovers = leftoversOf(meal, settings, today)
                    val allocation = LeftoverCoverage.allocate(leftovers.sources, leftovers.claims)
                    SetSlotPortionsResult.Set(
                        leftovers = LeftoverPortions(meal.id, (allocation.remaining.sum() + EPSILON).toInt()),
                        uncoveredSlots = allocation.uncovered.map { it.slot },
                    )
                }
            }
        }
    }

    override suspend fun setSubstitution(
        mealId: Long,
        recipeIngredientId: Long,
        choice: SubstituteChoice,
    ): SetSubstitutionResult = db.withTransaction {
        val meal = planDao.getMeal(mealId) ?: return@withTransaction SetSubstitutionResult.MealNotFound
        if (meal.status != MealStatus.PLANNED) return@withTransaction SetSubstitutionResult.NotPlanned
        val line = mealSubstitutionDao.getLine(recipeIngredientId)
        if (line == null || planDao.getDishes(mealId).none { it.recipeId == line.recipeId }) {
            return@withTransaction SetSubstitutionResult.LineNotInMeal
        }
        when (choice) {
            SubstituteChoice.Auto -> mealSubstitutionDao.delete(mealId, recipeIngredientId)
            SubstituteChoice.Original -> mealSubstitutionDao.upsert(MealSubstitutionEntity(mealId, recipeIngredientId, null))
            is SubstituteChoice.Pick -> {
                val substitution = substitutionDao.get(choice.substitutionId)
                val replacesLine = substitution != null && !substitution.hidden && (
                    substitution.ingredientId == line.ingredientId ||
                        substitution.twoWay &&
                        substitutionDao.getParts(substitution.id).singleOrNull()?.ingredientId == line.ingredientId
                    )
                if (!replacesLine) return@withTransaction SetSubstitutionResult.NotApplicable
                mealSubstitutionDao.upsert(MealSubstitutionEntity(mealId, recipeIngredientId, choice.substitutionId))
            }
        }
        SetSubstitutionResult.Set
    }

    override suspend fun setSeasoning(mealId: Long, recipeId: Long?, forDishId: Long?): SetSeasoningResult {
        val settings = settingsRepository.settings.first()
        return db.withTransaction {
            val meal = planDao.getMeal(mealId) ?: return@withTransaction SetSeasoningResult.MealNotFound
            if (meal.status != MealStatus.PLANNED) return@withTransaction SetSeasoningResult.NotPlanned
            val dishes = planDao.getDishes(mealId)
            val base = if (forDishId != null) {
                dishes.firstOrNull { it.id == forDishId && (it.role == DishRole.MAIN || it.role == DishRole.SIDE) }
            } else {
                dishes.filter { it.role == DishRole.MAIN }.minByOrNull { it.id }
            }
            val current = base?.let { seasoningsOf(dishes, it) }.orEmpty()
            val recipe = recipeId?.let {
                planDao.getRecipes(listOf(it)).singleOrNull() ?: return@withTransaction SetSeasoningResult.RecipeNotFound
            }
            val baseRecipe = base?.recipeId?.let { planDao.getRecipes(listOf(it)).singleOrNull() }
            if (recipe != null) {
                val wanted = baseRecipe?.let { SeasoningRules.pairedType(it.seasoning) }
                if (wanted == null || recipe.type != wanted) return@withTransaction SetSeasoningResult.NotApplicable
            } else if (base == null) {
                return@withTransaction if (forDishId == null) SetSeasoningResult.Set() else SetSeasoningResult.NotApplicable
            }
            val cook = planDao.getCookSlot(mealId)?.let { SlotRef(it.date, it.mealType) }
            val tooLate = if (recipe != null && baseRecipe != null && cook != null) tooLate(recipe, baseRecipe, cook, settings) else null
            if (current.map { it.recipeId } == listOfNotNull(recipe?.id)) {
                return@withTransaction SetSeasoningResult.Set(tooLate = tooLate)
            }
            planDao.deleteDishes(current.map { it.id })
            recipe?.let { planDao.insertDish(mealDish(mealId, it, DishRole.SEASONING, forDishId = base.id)) }
            SetSeasoningResult.Set(clearUncovered(meal, settings), tooLate)
        }
    }

    override suspend fun swapDish(mealId: Long, dishId: Long, recipeId: Long): SwapDishResult {
        val settings = settingsRepository.settings.first()
        // The new main's or side's seasoning, picked before the transaction as addMeal does.
        val role = planDao.getDishes(mealId).firstOrNull { it.id == dishId }?.role
        val pick = if (role == DishRole.MAIN || role == DishRole.SIDE) {
            val portions = planDao.getMeal(mealId)?.portions
            val recipe = planDao.getRecipes(listOf(recipeId)).singleOrNull()
            if (portions != null && recipe != null) defaultSeasoning(recipe, portions) else null
        } else {
            null
        }
        return db.withTransaction {
            val meal = planDao.getMeal(mealId) ?: return@withTransaction SwapDishResult.NotFound
            if (meal.status != MealStatus.PLANNED) return@withTransaction SwapDishResult.NotPlanned
            val dishes = planDao.getDishes(mealId)
            val dish = dishes.firstOrNull { it.id == dishId } ?: return@withTransaction SwapDishResult.NotFound
            if (dish.recipeId == recipeId) return@withTransaction SwapDishResult.Swapped()
            val recipe = planDao.getRecipes(listOf(recipeId)).singleOrNull()
                ?: return@withTransaction SwapDishResult.RecipeNotFound
            val type = when (dish.role) {
                DishRole.MAIN -> RecipeType.MAIN
                DishRole.SIDE -> RecipeType.SIDE
                DishRole.SEASONING -> throw IllegalArgumentException("dish $dishId is a seasoning, which can't be swapped")
                // Never in a planned meal: a snack or dessert is made on its own.
                DishRole.SNACK, DishRole.DESSERT -> throw IllegalArgumentException("dish $dishId is a ${dish.role}, which can't be swapped")
            }
            require(recipe.type == type) { "recipe $recipeId is a ${recipe.type}, not a $type for a ${dish.role}" }
            require(dishes.none { it.recipeId == recipeId }) { "recipe $recipeId is already a dish of meal $mealId" }
            planDao.updateDish(dish.copy(recipeId = recipe.id, recipeName = recipe.name, rating = null, ratedAt = null))
            // The dish's own seasoning goes; the new recipe's pick takes its place.
            planDao.deleteDishes(seasoningsOf(dishes, dish).map { it.id })
            val seasoning = pick?.let { planDao.getRecipes(listOf(it)).singleOrNull() }
            seasoning?.let { planDao.insertDish(mealDish(mealId, it, DishRole.SEASONING, forDishId = dish.id)) }
            SwapDishResult.Swapped(clearUncovered(meal, settings))
        }
    }

    override suspend fun moveMeal(mealId: Long, to: SlotRef): MoveMealResult {
        val settings = settingsRepository.settings.first()
        return db.withTransaction { moveMeal(mealId, to, settings) }
    }

    private suspend fun moveMeal(mealId: Long, to: SlotRef, settings: Settings): MoveMealResult {
        val meal = planDao.getMeal(mealId) ?: return MoveMealResult.NotFound
        if (meal.status != MealStatus.PLANNED) return MoveMealResult.NotPlanned
        val cook = planDao.getCookSlot(mealId)
        if (cook != null && cook.date == to.date && cook.mealType == to.mealType) return MoveMealResult.Moved(emptyList())
        planDao.getSlot(to.date, to.mealType)?.let { return MoveMealResult.SlotTaken(it.toModel()) }
        cook?.let { planDao.deleteSlot(it.date, it.mealType) }
        planDao.insertSlot(
            (cook ?: PlanSlotEntity(to.date, to.mealType, SlotKind.COOK, mealId, portions = null, consumedAt = null))
                .copy(date = to.date, mealType = to.mealType),
        )
        return MoveMealResult.Moved(clearUncovered(meal, settings))
    }

    override suspend fun suggestLeftoverFill(mealId: Long): LeftoverFill? {
        val settings = settingsRepository.settings.first()
        return db.withTransaction { suggestLeftoverFill(mealId, settings) }
    }

    private suspend fun suggestLeftoverFill(mealId: Long, settings: Settings): LeftoverFill? {
        val meal = planDao.getMeal(mealId) ?: return null
        val today = today()
        val leftovers = leftoversOf(meal, settings, today)
        val cook = leftovers.cook ?: return LeftoverFill(emptyList(), 0)
        val allocation = LeftoverCoverage.allocate(leftovers.sources, leftovers.claims)
        val fresh = leftovers.sources.indices.filter { !leftovers.sources[it].frozen && allocation.remaining[it] > EPSILON }
        val portions = (fresh.sumOf { allocation.remaining[it] } + EPSILON).toInt()
        if (portions <= 0) return LeftoverFill(emptyList(), 0)
        val useBy = fresh.mapNotNull { leftovers.sources[it].lastDate }.minOrNull()
        val kitchen = KitchenSnapshot(
            now = clock.instant(),
            zone = clock.zone,
            settings = settings.toKitchenSettings(),
            ingredients = emptyList(),
            ingredientUnits = emptyList(),
            inventory = emptyList(),
            recipes = emptyList(),
            recipeIngredients = emptyList(),
            recipeCuisines = emptyList(),
            meals = emptyList(),
            mealDishes = emptyList(),
            planSlots = planDao.getSlotsFrom(today).map { it.toModel() },
            slotPortionOverrides = planDao.getSlotPortionsFrom(today).map { it.toModel() },
        )
        return LeftoverAllocator.suggestFill(kitchen, cook.date, cook.mealType, portions, useBy)
    }

    override suspend fun assignLeftovers(mealId: Long, slots: List<LeftoverAssignment>): AssignLeftoversResult {
        require(slots.isNotEmpty()) { "no slots to assign" }
        require(slots.map { it.slot }.distinct().size == slots.size) { "a slot is assigned twice: $slots" }
        require(slots.all { it.portions == null || it.portions > 0 }) { "portions must be positive: $slots" }
        val settings = settingsRepository.settings.first()
        return db.withTransaction {
            val meal = planDao.getMeal(mealId) ?: return@withTransaction AssignLeftoversResult.MealNotFound
            val today = today()
            val requested = slots.sortedWith(compareBy(SLOT_REF_ORDER) { it.slot })
            for (request in requested) {
                planDao.getSlot(request.slot.date, request.slot.mealType)
                    ?.let { return@withTransaction AssignLeftoversResult.SlotTaken(request.slot, it.toModel()) }
            }
            val leftovers = leftoversOf(meal, settings, today)
            requested.firstOrNull { !leftovers.allows(it.slot, today) }
                ?.let { return@withTransaction AssignLeftoversResult.NotAfterCook(it.slot) }
            val stocked = leftovers.sources.filter { it.portions > EPSILON }
            if (stocked.isNotEmpty() && stocked.none { it.lastDate == null }) {
                val lastDate = stocked.maxOf { it.lastDate!! }
                requested.firstOrNull { it.slot.date.isAfter(lastDate) }
                    ?.let { return@withTransaction AssignLeftoversResult.PastUseBy(it.slot, lastDate) }
            }

            var claims = LeftoverCoverage.covered(leftovers.sources, leftovers.claims)
            val saved = requested.map { request ->
                val portions = request.portions
                    ?: planDao.getSlotPortions(request.slot.date, request.slot.mealType)?.portions
                    ?: settings.portionsFor(request.slot.mealType)
                val claim = LeftoverClaim(request.slot, portions)
                if (LeftoverCoverage.uncovered(leftovers.sources, claims + claim).isNotEmpty()) {
                    val available = LeftoverCoverage.available(leftovers.sources, claims, request.slot)
                    return@withTransaction AssignLeftoversResult.NotEnoughPortions(request.slot, available)
                }
                claims = claims + claim
                PlanSlotEntity(
                    date = request.slot.date,
                    mealType = request.slot.mealType,
                    kind = SlotKind.LEFTOVERS,
                    mealId = mealId,
                    portions = claim.portions,
                    consumedAt = null,
                )
            }
            planDao.insertSlots(saved)
            AssignLeftoversResult.Assigned(saved.map { it.toModel() })
        }
    }

    override suspend fun unassignLeftovers(slot: SlotRef): Boolean {
        val settings = settingsRepository.settings.first()
        return db.withTransaction {
            val current = planDao.getSlot(slot.date, slot.mealType)
            if (current == null || current.kind != SlotKind.LEFTOVERS || current.consumedAt != null) return@withTransaction false
            keepPortions(current, settings)
            planDao.deleteSlot(slot.date, slot.mealType) > 0
        }
    }

    override suspend fun leftoverOptions(slot: SlotRef): List<LeftoverOption> {
        val settings = settingsRepository.settings.first()
        return db.withTransaction {
            val today = today()
            if (slot.date.isBefore(today) || planDao.getSlot(slot.date, slot.mealType) != null) {
                return@withTransaction emptyList()
            }
            val candidates = (
                planDao.getPlannedMealIdsCookedBetween(slot.date.minusDays(settings.maxLeftoverDays.toLong()), slot.date) +
                    planDao.getMealIdsWithLeftoversInStock()
                ).distinct()
            candidates.mapNotNull { mealId ->
                val meal = planDao.getMeal(mealId) ?: return@mapNotNull null
                val leftovers = leftoversOf(meal, settings, today)
                if (!leftovers.allows(slot, today)) return@mapNotNull null
                val claims = LeftoverCoverage.covered(leftovers.sources, leftovers.claims)
                val portions = LeftoverCoverage.available(leftovers.sources, claims, slot)
                if (portions <= 0) return@mapNotNull null
                val remaining = LeftoverCoverage.allocate(leftovers.sources, claims).remaining
                val drawn = leftovers.sources.indices
                    .filter { remaining[it] > EPSILON && LeftoverCoverage.goodOn(leftovers.sources[it], slot.date) }
                    .map { leftovers.sources[it] }
                LeftoverOption(
                    mealId = mealId,
                    name = leftovers.name,
                    status = meal.status,
                    portions = portions,
                    lastDate = if (drawn.any { it.lastDate == null }) {
                        drawn.mapNotNull { it.lastDate }.minOrNull()
                    } else {
                        drawn.minOf { it.lastDate!! }
                    },
                    frozen = drawn.any { it.frozen },
                )
            }.sortedWith(compareBy<LeftoverOption, LocalDate?>(nullsLast()) { it.lastDate }.thenBy { it.mealId })
        }
    }

    override suspend fun uncoveredLeftoverSlots(from: LocalDate): List<PlanSlot> {
        val settings = settingsRepository.settings.first()
        return db.withTransaction {
            val today = today()
            planDao.getMealIdsWithLeftoverSlotsFrom(from).flatMap { mealId ->
                val meal = planDao.getMeal(mealId) ?: return@flatMap emptyList()
                val leftovers = leftoversOf(meal, settings, today, claimsFrom = from)
                val uncovered = LeftoverCoverage.uncovered(leftovers.sources, leftovers.claims).map { it.slot }.toSet()
                leftovers.slots.filter { SlotRef(it.date, it.mealType) in uncovered }
            }.map { it.toModel() }.sortedWith(compareBy({ it.date }, { it.mealType.ordinal }))
        }
    }

    /**
     * Deletes planned [meal]'s LEFTOVERS slots that aren't after its cook or that its leftovers no
     * longer cover, and returns them in slot order. Call in a transaction.
     */
    private suspend fun clearUncovered(meal: MealEntity, settings: Settings): List<SlotRef> {
        val today = today()
        val leftovers = leftoversOf(meal, settings, today)
        val (kept, misplaced) = leftovers.claims.partition { leftovers.cook == null || it.slot.isAfter(leftovers.cook) }
        val cleared = (misplaced + LeftoverCoverage.uncovered(leftovers.sources, kept)).map { it.slot }
        val rows = leftovers.slots.associateBy { SlotRef(it.date, it.mealType) }
        cleared.forEach { ref ->
            rows[ref]?.let { keepPortions(it, settings) }
            planDao.deleteSlot(ref.date, ref.mealType)
        }
        return cleared.sortedWith(SLOT_REF_ORDER)
    }

    /**
     * Keeps [slot]'s portions as its override before the slot is emptied: any it sets, but a
     * LEFTOVERS slot's only when they differ from the default (assigning leftovers always saves
     * the portions). Past slots keep nothing. Call in a transaction.
     */
    private suspend fun keepPortions(slot: PlanSlotEntity, settings: Settings) {
        val portions = slot.portions ?: return
        if (slot.date.isBefore(today())) return
        if (slot.kind == SlotKind.LEFTOVERS && portions == settings.portionsFor(slot.mealType)) return
        planDao.upsertSlotPortions(PlanSlotPortionsEntity(slot.date, slot.mealType, portions))
    }

    /**
     * A meal's leftovers as [LeftoverCoverage] sees them. [cook] is the slot it is (or was) cooked
     * in; [slots] its LEFTOVERS slots that claim them: all of a planned meal's, a cooked meal's
     * uneaten ones from [claimsFrom] on.
     */
    private class MealLeftovers(
        val name: String,
        val cook: SlotRef?,
        val sources: List<LeftoverSource>,
        val slots: List<PlanSlotEntity>,
        val claims: List<LeftoverClaim>,
    ) {
        /** Whether a LEFTOVERS slot at [slot] comes after the cook and isn't in the past. */
        fun allows(slot: SlotRef, today: LocalDate) = !slot.date.isBefore(today) && (cook == null || slot.isAfter(cook))
    }

    private suspend fun leftoversOf(
        meal: MealEntity,
        settings: Settings,
        today: LocalDate,
        claimsFrom: LocalDate = today,
    ): MealLeftovers {
        val dishes = planDao.getDishes(meal.id)
        val cookSlot = planDao.getCookSlot(meal.id)
        val planned = meal.status == MealStatus.PLANNED
        val cook = cookSlot?.let { SlotRef(it.date, it.mealType) } ?: meal.cookedAt?.let { cookedAt ->
            val local = cookedAt.atZone(clock.zone)
            SlotRef(local.toLocalDate(), if (local.toLocalTime().isBefore(settings.dinnerTime)) MealType.LUNCH else MealType.DINNER)
        }
        val limit = cook?.date?.plusDays(settings.maxLeftoverDays.toLong())
        val items = if (planned) emptyList() else planDao.getLeftoverItems(meal.id)
        val sources = if (planned) {
            listOfNotNull(
                cook?.let {
                    val eaten = cookSlot?.portions ?: settings.portionsFor(it.mealType)
                    val keepDays = itemDao.getLeftoverKeepDays(meal.id) ?: RecipeDefaults.LEFTOVERS_KEEP_DAYS
                    LeftoverSource(
                        portions = (meal.portions - eaten).toDouble(),
                        lastDate = minOf(it.date.plusDays(keepDays.toLong()), limit!!),
                    )
                },
            )
        } else {
            items.map { it.toSource(limit) }
        }
        val slots = planDao.getLeftoverSlots(meal.id)
            .filter { planned || (it.consumedAt == null && !it.date.isBefore(claimsFrom)) }
        return MealLeftovers(
            name = leftoverName(dishes.map { it.role to it.recipeName }) ?: items.firstNotNullOfOrNull { it.name } ?: "",
            cook = cook,
            sources = sources,
            slots = slots,
            claims = slots.map { LeftoverClaim(SlotRef(it.date, it.mealType), it.portions ?: settings.portionsFor(it.mealType)) },
        )
    }

    private fun today(): LocalDate = LocalDate.ofInstant(clock.instant(), clock.zone)

    /**
     * The seasoning to pre-select for main or side [base] cooking [portions] (#38 AC1, #364), from
     * the current kitchen state; null for a base with [Seasoning.NONE], or with none offered. The
     * kitchen state is only read for a seasoned base.
     */
    private suspend fun defaultSeasoning(base: RecipeEntity, portions: Int): Long? {
        if (base.seasoning == Seasoning.NONE) return null
        val kitchen = kitchenStateRepository.state.filterNotNull().first()
        return SeasoningPicker.defaultPick(kitchen.snapshot, kitchen.simulation, base.id, portions)?.recipe?.id
    }

    /**
     * [seasoning]'s timing on [base] for a meal cooked at [slot] when it's already too late to
     * start it; else null. The hours are [base]'s (#387).
     */
    private fun tooLate(seasoning: RecipeEntity, base: RecipeEntity, slot: SlotRef, settings: Settings): MarinadeTiming? =
        MarinadeTiming.of(settings.toKitchenSettings(), clock.zone, slot.date, slot.mealType, seasoning.toModel(), base.toModel())
            ?.takeIf { it.tooLate(clock.instant()) }

    private companion object {
        val SLOT_ORDER: Comparator<PlanEntry> = compareBy({ it.slot.date }, { it.slot.mealType.ordinal })

        const val EPSILON = 1e-9

        /** Whether this slot comes after [other]: a later date, or dinner after lunch the same day. */
        fun SlotRef.isAfter(other: SlotRef): Boolean = SLOT_REF_ORDER.compare(this, other) > 0

        /** Mains then sides joined with " & ", as Mark as cooked names a meal's leftover item; null without either. */
        fun leftoverName(dishes: List<Pair<DishRole, String>>): String? =
            (dishes.filter { it.first == DishRole.MAIN } + dishes.filter { it.first == DishRole.SIDE })
                .takeIf { it.isNotEmpty() }
                ?.joinToString(" & ") { it.second }

        fun defaultPortions(recipe: RecipeEntity, mealType: MealType, settings: Settings, override: Int? = null): Int =
            maxOf(recipe.servings, override ?: settings.portionsFor(mealType))
    }
}

/** A leftover item as a source: good until its use-by and, unless frozen, [limit]. */
internal fun InventoryItemEntity.toSource(limit: LocalDate?): LeftoverSource {
    val frozen = location == Location.FREEZER
    val lastDate = when {
        frozen -> useBy
        useBy == null -> limit
        limit == null -> useBy
        else -> minOf(useBy, limit)
    }
    return LeftoverSource(amount ?: 0.0, lastDate, frozen)
}

/** A slot with its meal and dishes, mains first, then sides, then the rest, each in the order added. */
internal fun PlanSlotWithMeal.toEntry() = PlanEntry(
    slot = slot.toModel(),
    meal = meal?.meal?.toModel(),
    dishes = meal?.dishes.orEmpty()
        .sortedWith(compareBy({ it.role.ordinal }, { it.id }))
        .map { it.toModel() },
)

/** The portions a [mealType] slot eats unless it says otherwise. */
internal fun Settings.portionsFor(mealType: MealType): Int = when (mealType) {
    MealType.LUNCH -> lunchPortions
    MealType.DINNER -> dinnerPortions
}
