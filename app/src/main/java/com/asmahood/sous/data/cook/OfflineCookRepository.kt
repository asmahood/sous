package com.asmahood.sous.data.cook

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.InventoryEventEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.MealSubstitutionEntity
import com.asmahood.sous.data.db.entity.PlanSlotEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.mapper.toEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.data.recipe.RecipeDefaults
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.RecipeTypes
import com.asmahood.sous.engine.model.SeasoningRules
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.shelflife.UseByStatus
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/** [CookRepository] backed by the Room database. */
@Singleton
class OfflineCookRepository @Inject constructor(
    private val db: SousDatabase,
    private val clock: Clock,
    private val settingsRepository: SettingsRepository,
    private val inventoryRepository: InventoryRepository,
) : CookRepository {

    private val cookDao = db.cookDao()
    private val itemDao = db.inventoryItemDao()
    private val eventDao = db.inventoryEventDao()
    private val ingredientDao = db.ingredientDao()
    private val mealSubstitutionDao = db.mealSubstitutionDao()

    override suspend fun markCooked(request: MarkCooked): MarkCookedResult {
        val plan = request.plan
        // Made-ahead batches standing in for a seasoning are level-tracked too: their level is set the same way.
        val stapleBatches = (plan.staples.flatMap { it.batches } + plan.madeAhead.map { it.batch }).associateBy { it.id }
        request.stapleLevels.keys.forEach { id ->
            require(id in stapleBatches) { "item $id is not one of the plan's staples or made-ahead batches" }
        }
        val settings = settingsRepository.settings.first()

        return db.withTransaction {
            // As stored (epoch millis), so the meal and items kept for undo match their rows.
            val now = clock.instant().truncatedTo(ChronoUnit.MILLIS)
            val today = LocalDate.now(clock)

            val plannedMeal = plan.mealId?.let { id ->
                val meal = cookDao.getMeal(id) ?: return@withTransaction MarkCookedResult.MealNotFound
                if (meal.status == MealStatus.COOKED) return@withTransaction MarkCookedResult.AlreadyCooked
                meal
            }

            // The plan was made from a snapshot: if any row it changes has moved on since, re-plan.
            val batches = plan.batches.map { deduction ->
                val current = itemDao.getById(deduction.batch.id)
                if (current == null || current.toModel() != deduction.batch) return@withTransaction MarkCookedResult.Stale
                current to deduction
            }
            val staples = request.stapleLevels.map { (id, level) ->
                val current = itemDao.getById(id)
                if (current == null || current.toModel() != stapleBatches.getValue(id)) {
                    return@withTransaction MarkCookedResult.Stale
                }
                current to level
            }
            val recipeIds = plan.dishes.map { it.recipeId }.distinct()
            val recipes = cookDao.getRecipes(recipeIds).associateBy { it.id }
            if (recipes.size != recipeIds.size) return@withTransaction MarkCookedResult.Stale
            if (plan.substitutions.isNotEmpty()) {
                val substitutionIds = plan.substitutions.values.toSet()
                val lineIds = plan.substitutions.keys
                if (mealSubstitutionDao.existingSubstitutionIds(substitutionIds).size != substitutionIds.size ||
                    mealSubstitutionDao.existingLineIds(lineIds).size != lineIds.size
                ) {
                    return@withTransaction MarkCookedResult.Stale
                }
            }
            val madeAhead = plan.dishes.all { recipes.getValue(it.recipeId).type in MADE_AHEAD_TYPES }
            // A snack or dessert is made on its own (#368): one dish, never a planned meal, no slot.
            val offPlan = recipes.values.singleOrNull()?.takeIf { RecipeTypes.isOffPlan(it.type) }
            require(offPlan != null || recipes.values.none { RecipeTypes.isOffPlan(it.type) }) {
                "a snack or dessert is made on its own, not with other dishes"
            }
            require(offPlan == null || plannedMeal == null) { "a snack or dessert is never a planned meal" }
            val takesSlot = !madeAhead && offPlan == null

            val mealId: Long
            val dishes: List<MealDishEntity>
            val cookedMeal: MealEntity
            if (plannedMeal != null) {
                mealId = plannedMeal.id
                dishes = cookDao.getDishes(mealId)
                requireLeftoversAllowed(request, dishes)
                cookedMeal = plannedMeal.copy(
                    status = MealStatus.COOKED,
                    portions = request.portions,
                    leftoverPortions = request.leftovers.portions,
                    cookedAt = now,
                )
                cookDao.updateMeal(cookedMeal)
            } else {
                val newDishes = plan.dishes.map { dish ->
                    val recipe = recipes.getValue(dish.recipeId)
                    MealDishEntity(
                        mealId = 0,
                        recipeId = recipe.id,
                        recipeName = recipe.name,
                        role = RecipeTypes.roleOf(recipe.type),
                        rating = null,
                        ratedAt = null,
                    )
                }
                requireLeftoversAllowed(request, newDishes)
                val mealType = request.mealType ?: defaultCookMealType(LocalTime.now(clock), settings.dinnerTime)
                if (takesSlot) {
                    cookDao.getSlot(today, mealType)?.let { slot ->
                        return@withTransaction MarkCookedResult.SlotTaken(today, mealType, slot.kind, slot.mealId)
                    }
                }
                val newMeal = MealEntity(
                    status = MealStatus.COOKED,
                    portions = request.portions,
                    leftoverPortions = request.leftovers.portions,
                    cookedAt = now,
                    ratingDismissed = false,
                    createdAt = now,
                )
                mealId = cookDao.insertMeal(newMeal)
                cookedMeal = newMeal.copy(id = mealId)
                dishes = insertUnplannedDishes(newDishes.map { it.copy(mealId = mealId) }, request.sideSeasonings)
                if (takesSlot) {
                    cookDao.insertSlot(
                        PlanSlotEntity(
                            date = today,
                            mealType = mealType,
                            kind = SlotKind.COOK,
                            mealId = mealId,
                            portions = request.portions,
                            consumedAt = null,
                        ),
                    )
                }
            }

            // The cooked meal records what it used, in place of the plan's saved choices.
            val substitutionsBefore = plannedMeal?.let { mealSubstitutionDao.getForMeal(it.id) }.orEmpty()
            if (substitutionsBefore.isNotEmpty()) mealSubstitutionDao.deleteForMeal(mealId)
            mealSubstitutionDao.insertAll(
                plan.substitutions.map { (lineId, substitutionId) -> MealSubstitutionEntity(mealId, lineId, substitutionId) },
            )

            val actionId = UUID.randomUUID().toString()
            val events = Events(now, actionId, mealId, today, settings.useSoonWindowDays)

            batches.forEach { (batch, deduction) ->
                val after = batch.copy(amount = deduction.amountAfter)
                events.add(after, EventType.COOK, before = batch, amountDelta = -deduction.deducted)
                val opened = deduction.opened
                when {
                    deduction.amountAfter < EMPTY -> itemDao.delete(batch)
                    opened == null -> itemDao.update(after)
                    else -> {
                        val openedItem = after.copy(
                            location = opened.moveTo ?: after.location,
                            useBy = opened.useBy,
                            useByUserSet = false,
                            openedAt = now,
                        )
                        itemDao.update(openedItem)
                        events.add(openedItem, EventType.OPEN, before = after)
                    }
                }
            }

            staples.filter { (item, level) -> item.level != level }.forEach { (item, level) ->
                val after = item.copy(level = level)
                itemDao.update(after)
                events.add(after, EventType.COOK, before = item)
            }

            val leftoverIds = if (offPlan != null) {
                addServings(request.leftovers, offPlan, now, today, events)
            } else {
                addLeftovers(request.leftovers, mealId, dishes, now, today, events)
            }
            val preparedIds = if (madeAhead) {
                plan.dishes.map { recipes.getValue(it.recipeId) }.distinctBy { it.id }
                    .map { addPrepared(it, now, today, events) }
            } else {
                emptyList()
            }

            eventDao.insertAll(events.written)
            val undo = CookUndo(
                cookedMeal = cookedMeal,
                plannedBefore = plannedMeal?.let { CookUndo.PlannedMeal(it.portions, it.leftoverPortions) },
                hasEvents = events.written.isNotEmpty(),
                substitutionsBefore = substitutionsBefore,
            )
            MarkCookedResult.Cooked(mealId, actionId, leftoverIds, preparedIds, undo)
        }
    }

    /**
     * Saves an unplanned cook's [dishes]: mains and sides first, then each seasoning for the side
     * [sideSeasonings] pairs it with, else for the main (forDishId null). Sides' seasonings follow
     * the main's in [dishes], so pairs are matched by recipe id from the last seasoning back, each
     * used once: a rub on both the main and a side keeps its first dish for the main. Returns the
     * dishes as saved, with their ids.
     */
    private suspend fun insertUnplannedDishes(
        dishes: List<MealDishEntity>,
        sideSeasonings: List<Pair<Long, Long>>,
    ): List<MealDishEntity> {
        val (seasonings, bases) = dishes.partition { it.role == DishRole.SEASONING }
        val savedBases = bases.zip(cookDao.insertDishes(bases)) { dish, id -> dish.copy(id = id) }
        val sideDishIds = savedBases.filter { it.role == DishRole.SIDE }.associate { it.recipeId to it.id }
        val unpaired = sideSeasonings.filter { (sideId, _) -> sideId in sideDishIds }.toMutableList()
        val forDishIds = seasonings.asReversed().map { dish ->
            unpaired.lastOrNull { (_, seasoningId) -> seasoningId == dish.recipeId }
                ?.also { unpaired.remove(it) }
                ?.let { (sideId, _) -> sideDishIds.getValue(sideId) }
        }.asReversed()
        val paired = seasonings.zip(forDishIds) { dish, forDishId -> dish.copy(forDishId = forDishId) }
        return savedBases + paired.zip(cookDao.insertDishes(paired)) { dish, id -> dish.copy(id = id) }
    }

    override suspend fun undoCook(cooked: MarkCookedResult.Cooked): UndoResult = db.withTransaction {
        val undo = cooked.undo
        val written = undo.cookedMeal
        // Every check comes before the first write, so a refusal changes nothing.
        val meal = cookDao.getMeal(cooked.mealId)
        if (meal == null || meal.status != MealStatus.COOKED || meal.cookedAt != written.cookedAt) {
            return@withTransaction UndoResult.NotFound
        }
        if (meal != written || cookDao.countRatedDishes(meal.id) > 0) return@withTransaction UndoResult.Superseded

        // Room transactions nest: the inventory undo commits or rolls back with this one.
        if (undo.hasEvents) {
            val inventory = inventoryRepository.undo(cooked.actionId)
            if (inventory != UndoResult.Undone) return@withTransaction inventory
        }

        val before = undo.plannedBefore
        if (before == null) {
            // Its dishes, slot and substitutions go with it (ON DELETE CASCADE).
            cookDao.deleteMeal(meal)
        } else {
            mealSubstitutionDao.deleteForMeal(meal.id)
            // A choice whose substitution was deleted since is left out, as the delete leaves it.
            val existing = mealSubstitutionDao.existingSubstitutionIds(undo.substitutionsBefore.mapNotNull { it.substitutionId }).toSet()
            mealSubstitutionDao.insertAll(
                undo.substitutionsBefore.filter { it.substitutionId == null || it.substitutionId in existing },
            )
            cookDao.updateMeal(
                meal.copy(
                    status = MealStatus.PLANNED,
                    portions = before.portions,
                    leftoverPortions = before.leftoverPortions,
                    cookedAt = null,
                ),
            )
        }
        UndoResult.Undone
    }

    override suspend fun deleteCook(mealId: Long, restoreInventory: Boolean): DeleteCookResult = db.withTransaction {
        val meal = cookDao.getMeal(mealId)
        if (meal == null || meal.status != MealStatus.COOKED) return@withTransaction DeleteCookResult.NotFound
        val now = clock.instant().truncatedTo(ChronoUnit.MILLIS)
        var deleted = DeleteCookResult.Deleted()
        if (restoreInventory) {
            val cookedAt = meal.cookedAt
            if (cookedAt == null || Duration.between(cookedAt, now) >= CookRepository.RESTORE_WINDOW) {
                return@withTransaction DeleteCookResult.RestoreExpired
            }
            eventDao.findCookAction(mealId, cookedAt, COOK_EVENT_TYPES)?.let { deleted = restoreInventory(it, now) }
        }
        // Its dishes (with their ratings), substitutions and slot go with it; events and leftovers lose the link.
        cookDao.deleteMeal(meal)
        deleted
    }

    /**
     * Puts back what cook action [actionId] changed, item by item, as far as later actions allow
     * (see [CookRepository.deleteCook]). Runs inside the delete's transaction.
     */
    private suspend fun restoreInventory(actionId: String, now: Instant): DeleteCookResult.Deleted {
        val events = eventDao.getForAction(actionId)
        if (events.isEmpty()) return DeleteCookResult.Deleted()
        val later = eventDao.getAfter(events.maxOf { it.id })
        val restoreActionId = UUID.randomUUID().toString()
        val reverted = mutableListOf<Long>()
        val adjustments = mutableListOf<InventoryEventEntity>()
        var restored = 0
        var leftAsIs = 0
        // Grouped in the order written: an item's first event holds it as it was before the cook.
        events.groupBy { it.inventoryItemId ?: it.itemSnapshot?.id }.forEach { (itemId, itemEvents) ->
            val touchedSince = later.any { it.inventoryItemId == itemId || it.itemSnapshot?.id == itemId }
            val putBack = when {
                // Only an event written before schema version 2 has neither: its item is long gone.
                itemId == null -> false
                !touchedSince -> revertExactly(itemId, itemEvents.first().itemSnapshot?.toEntity())
                    .also { if (it) reverted += itemEvents.map { event -> event.id } }
                else -> addBackDeducted(itemId, itemEvents, now, restoreActionId)?.also { adjustments += it } != null
            }
            if (putBack) restored++ else leftAsIs++
        }
        if (reverted.isNotEmpty()) eventDao.deleteByIds(reverted)
        if (adjustments.isNotEmpty()) eventDao.insertAll(adjustments)
        return DeleteCookResult.Deleted(restored, leftAsIs)
    }

    /**
     * Item [itemId], untouched since the cook, back to [before] (null: the cook added it, so it
     * goes), as [InventoryRepository.undo] does. False when it can't come back: a used-up batch
     * whose ingredient has since been deleted.
     */
    private suspend fun revertExactly(itemId: Long, before: InventoryItemEntity?): Boolean {
        val current = itemDao.getById(itemId)
        when {
            before == null -> current?.let { itemDao.delete(it) }
            current == null -> {
                val ingredientId = before.ingredientId
                if (ingredientId != null && ingredientDao.getById(ingredientId) == null) return false
                itemDao.insert(withExistingParents(before))
            }
            else -> itemDao.update(withExistingParents(before))
        }
        return true
    }

    /**
     * Adds what the cook deducted from batch [itemId], changed since, back to what it holds now;
     * returns the ADJUST event, or null when there is nothing to add back to (not a deducted
     * batch, or gone since).
     */
    private suspend fun addBackDeducted(
        itemId: Long,
        itemEvents: List<InventoryEventEntity>,
        now: Instant,
        restoreActionId: String,
    ): InventoryEventEntity? {
        val deducted = itemEvents.filter { it.type == EventType.COOK }.sumOf { -(it.amountDelta ?: 0.0) }
        val current = itemDao.getById(itemId) ?: return null
        val amount = current.amount ?: return null
        if (deducted <= 0.0) return null
        val after = current.copy(amount = amount + deducted)
        itemDao.update(after)
        return InventoryEventEntity(
            occurredAt = now,
            type = EventType.ADJUST,
            inventoryItemId = after.id,
            ingredientId = after.ingredientId,
            mealId = null,
            amountDelta = deducted,
            levelAfter = after.level,
            locationFrom = null,
            locationTo = null,
            discardReason = null,
            wasUseSoon = false,
            itemSnapshot = current.toModel(),
            actionId = restoreActionId,
        )
    }

    /** [item] with its meal and recipe cleared if they were deleted since, like their foreign keys do. */
    private suspend fun withExistingParents(item: InventoryItemEntity): InventoryItemEntity = item.copy(
        mealId = item.mealId?.takeIf { itemDao.mealExists(it) },
        recipeId = item.recipeId?.takeIf { itemDao.recipeExists(it) },
    )

    private suspend fun addLeftovers(
        leftovers: Leftovers,
        mealId: Long,
        dishes: List<MealDishEntity>,
        now: Instant,
        today: LocalDate,
        events: Events,
    ): List<Long> {
        if (leftovers.portions == 0) return emptyList()
        val name = dishes.filter { it.role == DishRole.MAIN }.plus(dishes.filter { it.role == DishRole.SIDE })
            .joinToString(" & ") { it.recipeName }
        val fridgeDays = itemDao.getLeftoverKeepDays(mealId) ?: RecipeDefaults.LEFTOVERS_KEEP_DAYS
        val leftover = InventoryItemEntity(
            kind = InventoryKind.LEFTOVER,
            ingredientId = null,
            mealId = mealId,
            recipeId = null,
            name = name,
            location = Location.FRIDGE,
            amount = null,
            level = null,
            useBy = null,
            useByUserSet = false,
            addedAt = now,
            openedAt = null,
            frozenAt = null,
        )
        val parts = listOfNotNull(
            (leftovers.portions - leftovers.toFreezer).takeIf { it > 0 }?.let {
                leftover.copy(amount = it.toDouble(), useBy = today.plusDays(fridgeDays.toLong()))
            },
            leftovers.toFreezer.takeIf { it > 0 }?.let {
                leftover.copy(
                    location = Location.FREEZER,
                    amount = it.toDouble(),
                    useBy = today.plusDays(RecipeDefaults.LEFTOVERS_FREEZER_DAYS.toLong()),
                    frozenAt = now,
                )
            },
        )
        return parts.map { part ->
            val added = part.copy(id = itemDao.insert(part))
            events.add(added, EventType.ADD, before = null, amountDelta = added.amount)
            added.id
        }
    }

    /**
     * The servings of snack or dessert [recipe] not eaten when made (#368): PREPARED items counted
     * in servings, in the fridge for the recipe's "leftovers keep" days (else its type's default)
     * and [Leftovers.toFreezer] of them in the freezer for
     * [RecipeDefaults.LEFTOVERS_FREEZER_DAYS], frozen now.
     */
    private suspend fun addServings(
        servings: Leftovers,
        recipe: RecipeEntity,
        now: Instant,
        today: LocalDate,
        events: Events,
    ): List<Long> {
        if (servings.portions == 0) return emptyList()
        val fridgeDays = recipe.leftoversKeepDays ?: checkNotNull(RecipeDefaults.leftoversKeepDays(recipe.type))
        val item = InventoryItemEntity(
            kind = InventoryKind.PREPARED,
            ingredientId = null,
            mealId = null,
            recipeId = recipe.id,
            name = recipe.name,
            location = Location.FRIDGE,
            amount = null,
            level = null,
            useBy = null,
            useByUserSet = false,
            addedAt = now,
            openedAt = null,
            frozenAt = null,
        )
        val parts = listOfNotNull(
            (servings.portions - servings.toFreezer).takeIf { it > 0 }?.let {
                item.copy(amount = it.toDouble(), useBy = today.plusDays(fridgeDays.toLong()))
            },
            servings.toFreezer.takeIf { it > 0 }?.let {
                item.copy(
                    location = Location.FREEZER,
                    amount = it.toDouble(),
                    useBy = today.plusDays(RecipeDefaults.LEFTOVERS_FREEZER_DAYS.toLong()),
                    frozenAt = now,
                )
            },
        )
        return parts.map { part ->
            val added = part.copy(id = itemDao.insert(part))
            events.add(added, EventType.ADD, before = null, amountDelta = added.amount)
            added.id
        }
    }

    private suspend fun addPrepared(recipe: RecipeEntity, now: Instant, today: LocalDate, events: Events): Long {
        val rub = recipe.type == RecipeType.SPICE_RUB
        val keepDays = when (recipe.type) {
            RecipeType.GLAZE -> RecipeDefaults.GLAZE_KEEP_DAYS
            RecipeType.DRESSING -> RecipeDefaults.DRESSING_KEEP_DAYS
            RecipeType.SAUCE -> RecipeDefaults.SAUCE_KEEP_DAYS
            RecipeType.MARINADE -> RecipeDefaults.MARINADE_KEEP_DAYS
            else -> RecipeDefaults.RUB_KEEP_DAYS
        }
        val item = InventoryItemEntity(
            kind = InventoryKind.PREPARED,
            ingredientId = null,
            mealId = null,
            recipeId = recipe.id,
            name = recipe.name,
            location = if (rub) Location.PANTRY else Location.FRIDGE,
            amount = null,
            level = Level.FULL,
            useBy = today.plusDays(keepDays.toLong()),
            useByUserSet = false,
            addedAt = now,
            openedAt = null,
            frozenAt = null,
        )
        val added = item.copy(id = itemDao.insert(item))
        events.add(added, EventType.ADD, before = null)
        return added.id
    }

    private fun requireLeftoversAllowed(request: MarkCooked, dishes: List<MealDishEntity>) {
        require(request.leftovers.portions == 0 || dishes.any { it.role != DishRole.SEASONING }) {
            "only a main, side, snack or dessert has leftovers"
        }
    }

    /** The events of one cook, all for meal [mealId] under [actionId], in the order written. */
    private class Events(
        private val now: Instant,
        private val actionId: String,
        private val mealId: Long,
        private val today: LocalDate,
        private val useSoonWindowDays: Int,
    ) {
        val written = mutableListOf<InventoryEventEntity>()

        /** An event for [item] as it is after the change; [before] is how it was, null if the change created it. */
        fun add(item: InventoryItemEntity, type: EventType, before: InventoryItemEntity?, amountDelta: Double? = null) {
            val moved = before != null && before.location != item.location
            written += InventoryEventEntity(
                occurredAt = now,
                type = type,
                inventoryItemId = item.id,
                ingredientId = item.ingredientId,
                mealId = mealId,
                amountDelta = amountDelta,
                levelAfter = item.level,
                locationFrom = if (moved) before.location else null,
                locationTo = if (moved || before == null) item.location else null,
                discardReason = null,
                wasUseSoon = type == EventType.COOK &&
                    UseByStatus.of(before?.useBy, today, useSoonWindowDays) == UseByStatus.USE_SOON,
                itemSnapshot = before?.toModel(),
                actionId = actionId,
            )
        }
    }

    companion object {
        /** An exact batch below this many base units is empty, as in the inventory repository. */
        private const val EMPTY = 1e-6

        /** Recipe types that, cooked on their own, are a made-ahead batch rather than a meal. */
        private val MADE_AHEAD_TYPES = SeasoningRules.SEASONING_TYPES

        /** The event types a cook writes. */
        private val COOK_EVENT_TYPES = listOf(EventType.COOK, EventType.OPEN, EventType.ADD)
    }
}
