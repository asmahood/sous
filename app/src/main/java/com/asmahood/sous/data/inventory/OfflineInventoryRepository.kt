package com.asmahood.sous.data.inventory

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.InventoryEventEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.shelflife.OpenedEstimate
import com.asmahood.sous.engine.shelflife.ShelfLife
import com.asmahood.sous.engine.shelflife.UseByEstimate
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.UnitConverter
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** [InventoryRepository] backed by the Room database. */
@Singleton
class OfflineInventoryRepository @Inject constructor(
    private val db: SousDatabase,
    private val clock: Clock,
) : InventoryRepository {

    private val ingredientDao = db.ingredientDao()
    private val unitDao = db.ingredientUnitDao()
    private val itemDao = db.inventoryItemDao()
    private val eventDao = db.inventoryEventDao()

    override suspend fun addItem(add: InventoryAdd): AddItemResult =
        when (val result = addItems(listOf(add))) {
            is AddItemsResult.Added -> AddItemResult.Added(result.outcomes.single())
            is AddItemsResult.Invalid -> AddItemResult.Invalid(result.problems.values.single())
        }

    override suspend fun addItems(adds: List<InventoryAdd>): AddItemsResult {
        require(adds.isNotEmpty()) { "nothing to add" }
        adds.forEach { add ->
            (add.quantity as? AddQuantity.Exact)?.let {
                require(it.amount.isFinite() && it.amount > 0) { "amount must be positive, was ${it.amount}" }
            }
        }
        return db.withTransaction {
            val now = clock.instant()
            val today = LocalDate.now(clock)
            val resolved = adds.map { resolve(it, today) }
            val problems = resolved.withIndex()
                .mapNotNull { (index, r) -> (r as? Resolved.Problem)?.let { index to it.problem } }
                .toMap()
            if (problems.isNotEmpty()) return@withTransaction AddItemsResult.Invalid(problems)

            val actionId = UUID.randomUUID().toString()
            val written = resolved.map { write((it as Resolved.Ready).item, now) }
            eventDao.insertAll(written.map { it.event(now, actionId) })
            AddItemsResult.Added(written.map { it.outcome })
        }
    }

    /** The item [add] would save, before it is merged with any existing level item. */
    private suspend fun resolve(add: InventoryAdd, today: LocalDate): Resolved {
        val ingredient = ingredientDao.getById(add.ingredientId)?.toModel()
            ?: return Resolved.Problem(AddProblem.IngredientNotFound)

        var amount: Double? = null
        var level: Level? = null
        when (val quantity = add.quantity) {
            is AddQuantity.Exact -> {
                require(ingredient.trackingMode == TrackingMode.EXACT) {
                    "${ingredient.name} is level-tracked: add a level, not an amount"
                }
                val units = unitDao.getForIngredient(ingredient.id).map { it.toModel() }
                when (val converted = UnitConverter.toBase(quantity.amount, quantity.unit, ingredient, units)) {
                    is ConversionResult.Converted -> amount = converted.amount
                    is ConversionResult.NeedsConversion ->
                        return Resolved.Problem(AddProblem.NeedsConversion(converted.unit, converted.baseUnit))
                }
            }
            is AddQuantity.AtLevel -> {
                require(ingredient.trackingMode == TrackingMode.LEVEL) {
                    "${ingredient.name} is exact-tracked: add an amount, not a level"
                }
                level = quantity.level
            }
        }

        val useBy = when (val estimate = useBy(add, ingredient, today)) {
            is UseByResult.Problem -> return Resolved.Problem(estimate.problem)
            is UseByResult.Date -> estimate
        }
        return Resolved.Ready(
            NewItem(
                add = add,
                amount = amount,
                level = level,
                useBy = useBy.date,
                useByUserSet = useBy.userSet,
            ),
        )
    }

    private fun useBy(add: InventoryAdd, ingredient: Ingredient, today: LocalDate): UseByResult {
        add.useBy?.let { return UseByResult.Date(it, userSet = true) }
        val estimate = ShelfLife.onAdd(ingredient, add.location, today)
        val unopened = (estimate as? UseByEstimate.UseBy)?.date
        if (add.alreadyOpened) {
            val opened = ShelfLife.onOpen(ingredient, add.location, today, currentUseBy = unopened)
            if (opened is OpenedEstimate.Opened) return UseByResult.Date(opened.useBy, userSet = false)
        }
        return when (estimate) {
            is UseByEstimate.NotUsuallyStoredHere -> UseByResult.Problem(AddProblem.NeedsUseBy(estimate.location))
            is UseByEstimate.UseBy, UseByEstimate.NeverExpires -> UseByResult.Date(unopened, userSet = false)
        }
    }

    /** Saves [item], updating the ingredient's level item at that location if it has one. */
    private suspend fun write(item: NewItem, now: Instant): Written {
        val add = item.add
        val openedAt = if (add.alreadyOpened) now else null
        val existing = if (item.level != null) itemDao.getLevelItem(add.ingredientId, add.location) else null
        if (existing != null) {
            itemDao.update(
                existing.copy(
                    level = item.level,
                    useBy = item.useBy,
                    useByUserSet = item.useByUserSet,
                    openedAt = openedAt,
                ),
            )
            return Written(item, existing.id, before = existing)
        }
        val id = itemDao.insert(
            InventoryItemEntity(
                kind = InventoryKind.INGREDIENT,
                ingredientId = add.ingredientId,
                mealId = null,
                recipeId = null,
                name = null,
                location = add.location,
                amount = item.amount,
                level = item.level,
                useBy = item.useBy,
                useByUserSet = item.useByUserSet,
                addedAt = now,
                openedAt = openedAt,
                frozenAt = null,
            ),
        )
        return Written(item, id, before = null)
    }

    private data class NewItem(
        val add: InventoryAdd,
        val amount: Double?,
        val level: Level?,
        val useBy: LocalDate?,
        val useByUserSet: Boolean,
    )

    private sealed interface Resolved {
        data class Ready(val item: NewItem) : Resolved
        data class Problem(val problem: AddProblem) : Resolved
    }

    private sealed interface UseByResult {
        data class Date(val date: LocalDate?, val userSet: Boolean) : UseByResult
        data class Problem(val problem: AddProblem) : UseByResult
    }

    /** A saved add: the item it created, or the level item it updated and how that was before. */
    private data class Written(val item: NewItem, val itemId: Long, val before: InventoryItemEntity?) {
        val outcome: AddOutcome
            get() = if (before == null) AddOutcome.NewBatch(itemId) else AddOutcome.LevelUpdated(itemId)

        fun event(now: Instant, actionId: String) = InventoryEventEntity(
            occurredAt = now,
            type = EventType.ADD,
            inventoryItemId = itemId,
            ingredientId = item.add.ingredientId,
            mealId = null,
            amountDelta = item.amount,
            levelAfter = item.level,
            locationFrom = null,
            locationTo = item.add.location,
            discardReason = null,
            wasUseSoon = false,
            itemSnapshot = before?.toModel(),
            actionId = actionId,
        )
    }
}
