package com.asmahood.sous.data.inventory

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.InventoryEventEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.data.db.relation.InventoryListRow
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.search.IngredientQuery
import com.asmahood.sous.engine.shelflife.OpenedEstimate
import com.asmahood.sous.engine.shelflife.ShelfLife
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.engine.shelflife.UseByEstimate
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.UnitConverter
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** [InventoryRepository] backed by the Room database. */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class OfflineInventoryRepository @Inject constructor(
    private val db: SousDatabase,
    private val clock: Clock,
    private val settingsRepository: SettingsRepository,
) : InventoryRepository {

    private val ingredientDao = db.ingredientDao()
    private val unitDao = db.ingredientUnitDao()
    private val itemDao = db.inventoryItemDao()
    private val eventDao = db.inventoryEventDao()

    override fun observeInventory(location: Location?, query: String): Flow<List<InventoryEntry>> {
        val parsed = IngredientQuery.parse(query)
        return itemDao.observeInStock(location, parsed.matchExpressions()).map { rows ->
            val leftovers = rows.filter { it.item.kind == InventoryKind.LEFTOVER }
                .filter { parsed.isEmpty || parsed.nameRank(it.item.name.orEmpty()) < NAME_RANK_ALIAS }
                .map { it.toLeftover() }
            val ingredients = rows.filter { it.item.kind == InventoryKind.INGREDIENT }
                .groupBy { it.item.ingredientId to it.item.location }
                .values
                .map { it.toIngredientEntry() }
            (ingredients + leftovers).sortedWith(ENTRY_ORDER)
        }
    }

    override fun observeItem(itemId: Long): Flow<InventoryItemDetail?> =
        itemDao.observeById(itemId).distinctUntilChanged().flatMapLatest { item ->
            val ingredientId = item?.ingredientId
            when {
                item == null -> flowOf(null)
                ingredientId == null -> flowOf(InventoryItemDetail(item.toModel(), ingredient = null))
                // The ingredient can't be deleted while it is in stock; null only in a race with the item's deletion.
                else -> combine(
                    ingredientDao.observeById(ingredientId),
                    itemDao.observeForIngredient(ingredientId),
                ) { entity, batches ->
                    entity?.toModel()?.let { ingredient ->
                        InventoryItemDetail(item.toModel(), ingredient, lowOnStock(ingredient, batches))
                    }
                }
            }
        }.distinctUntilChanged()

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

    override suspend fun setUseBy(itemId: Long, useBy: LocalDate): SetUseByResult = db.withTransaction {
        val item = itemDao.getById(itemId) ?: return@withTransaction SetUseByResult.ItemNotFound
        if (item.useBy == useBy && item.useByUserSet) return@withTransaction SetUseByResult.Updated
        val now = clock.instant()
        val updated = item.copy(useBy = useBy, useByUserSet = true)
        itemDao.update(updated)
        eventDao.insertAll(listOf(updated.event(EventType.ADJUST, now, newActionId(), before = item)))
        SetUseByResult.Updated
    }

    override suspend fun markOpened(itemId: Long, amount: Double?): MarkOpenedResult {
        amount?.let { require(it.isFinite() && it > 0) { "amount must be positive, was $it" } }
        return db.withTransaction {
            val item = itemDao.getById(itemId) ?: return@withTransaction MarkOpenedResult.ItemNotFound
            if (item.kind != InventoryKind.INGREDIENT) return@withTransaction MarkOpenedResult.Unaffected
            if (item.openedAt != null) return@withTransaction MarkOpenedResult.AlreadyOpened
            val ingredient = ingredientDao.getById(checkNotNull(item.ingredientId))?.toModel()
                ?: return@withTransaction MarkOpenedResult.ItemNotFound
            val now = clock.instant()
            val estimate = ShelfLife.onOpen(ingredient, item.location, LocalDate.now(clock), currentUseBy = item.useBy)
            if (estimate !is OpenedEstimate.Opened) return@withTransaction MarkOpenedResult.Unaffected

            val moveTo = estimate.moveTo
            val opened = item.copy(
                location = moveTo ?: item.location,
                useBy = estimate.useBy,
                useByUserSet = false,
                openedAt = now,
            )
            val actionId = newActionId()
            val batchAmount = item.amount
            when {
                item.level != null && moveTo != null ->
                    itemDao.getLevelItem(checkNotNull(item.ingredientId), moveTo)
                        ?.let { target -> return@withTransaction mergeLevel(item, opened, target, now, actionId) }
                amount != null && batchAmount != null && amount < batchAmount ->
                    return@withTransaction openPart(item, opened, amount, now, actionId)
            }
            itemDao.update(opened)
            eventDao.insertAll(listOf(opened.event(EventType.OPEN, now, actionId, before = item)))
            MarkOpenedResult.Opened(item.id, estimate.useBy, moveTo)
        }
    }

    override suspend fun setAmount(itemId: Long, amount: Double, unit: String?): AdjustResult {
        require(amount.isFinite() && amount >= 0) { "amount must be zero or more, was $amount" }
        return adjust(itemId, EventType.ADJUST) { item, ingredient ->
            requireExact(item)
            if (amount == 0.0) return@adjust Change.To(item.copy(amount = 0.0))
            when (val converted = toBase(amount, unit, checkNotNull(ingredient))) {
                is ConversionResult.Converted -> Change.To(item.copy(amount = converted.amount))
                is ConversionResult.NeedsConversion -> Change.Problem(converted.unit, converted.baseUnit)
            }
        }
    }

    override suspend fun useSome(itemId: Long, amount: Double, unit: String?): AdjustResult {
        require(amount.isFinite() && amount > 0) { "amount must be positive, was $amount" }
        return adjust(itemId, EventType.USE) { item, ingredient ->
            val batchAmount = requireExact(item)
            when (val converted = toBase(amount, unit, checkNotNull(ingredient))) {
                is ConversionResult.Converted -> Change.To(item.copy(amount = (batchAmount - converted.amount).coerceAtLeast(0.0)))
                is ConversionResult.NeedsConversion -> Change.Problem(converted.unit, converted.baseUnit)
            }
        }
    }

    override suspend fun useAll(itemId: Long): AdjustResult = adjust(itemId, EventType.USE) { item, _ ->
        requireExact(item)
        Change.To(item.copy(amount = 0.0))
    }

    override suspend fun setLevel(itemId: Long, level: Level): AdjustResult = adjust(itemId, EventType.ADJUST) { item, _ ->
        require(item.level != null) { "item ${item.id} is exact-tracked: set an amount, not a level" }
        Change.To(item.copy(level = level))
    }

    override suspend fun throwOut(itemId: Long, reason: DiscardReason, amount: Double?, unit: String?): AdjustResult {
        require(amount == null || (amount.isFinite() && amount > 0)) { "amount must be positive, was $amount" }
        return adjust(itemId, EventType.DISCARD, discardReason = reason, allowLeftover = true) { item, ingredient ->
            when {
                item.level != null -> {
                    require(amount == null) { "item ${item.id} is level-tracked: it is thrown out whole" }
                    Change.To(item.copy(level = Level.OUT))
                }
                amount == null -> Change.To(item.copy(amount = 0.0))
                ingredient == null -> {
                    require(unit == null) { "leftover ${item.id} is thrown out in portions, not $unit" }
                    Change.To(item.copy(amount = (checkNotNull(item.amount) - amount).coerceAtLeast(0.0)))
                }
                else -> when (val converted = toBase(amount, unit, ingredient)) {
                    is ConversionResult.Converted ->
                        Change.To(item.copy(amount = (checkNotNull(item.amount) - converted.amount).coerceAtLeast(0.0)))
                    is ConversionResult.NeedsConversion -> Change.Problem(converted.unit, converted.baseUnit)
                }
            }
        }
    }

    /**
     * Applies [change] to ingredient item [itemId] as one action: one transaction, a new action id
     * and one [type] event with the item as it was, whether it was in the use-soon window and
     * [discardReason]. An item left at (about) zero amount is removed. A change that leaves the
     * item as it is saves nothing. With [allowLeftover], [itemId] may also be a leftover, which
     * has no ingredient and is never low on stock.
     */
    private suspend fun adjust(
        itemId: Long,
        type: EventType,
        discardReason: DiscardReason? = null,
        allowLeftover: Boolean = false,
        change: suspend (item: InventoryItemEntity, ingredient: Ingredient?) -> Change,
    ): AdjustResult {
        val useSoonWindowDays = settingsRepository.settings.first().useSoonWindowDays
        return db.withTransaction {
            val item = itemDao.getById(itemId) ?: return@withTransaction AdjustResult.ItemNotFound
            val leftover = allowLeftover && item.kind == InventoryKind.LEFTOVER
            require(item.kind == InventoryKind.INGREDIENT || leftover) { "item $itemId is a ${item.kind}, not an ingredient item" }
            val ingredient = if (leftover) {
                null
            } else {
                ingredientDao.getById(checkNotNull(item.ingredientId))?.toModel()
                    ?: return@withTransaction AdjustResult.ItemNotFound
            }
            val after = when (val result = change(item, ingredient)) {
                is Change.Problem -> return@withTransaction AdjustResult.NeedsConversion(result.unit, result.baseUnit)
                is Change.To -> result.item.let { if (it.amount != null && it.amount < EMPTY) it.copy(amount = 0.0) else it }
            }
            if (after == item) {
                return@withTransaction AdjustResult.Updated(item.id, removed = false, lowOnStock = ingredient?.let { lowOnStock(it) } ?: false)
            }
            val now = clock.instant()
            val wasUseSoon = UseByStatus.of(item.useBy, LocalDate.now(clock), useSoonWindowDays) == UseByStatus.USE_SOON
            val amountDelta = item.amount?.let { checkNotNull(after.amount) - it }
            eventDao.insertAll(
                listOf(
                    after.event(
                        type,
                        now,
                        newActionId(),
                        before = item,
                        amountDelta = amountDelta,
                        wasUseSoon = wasUseSoon,
                        discardReason = discardReason,
                    ),
                ),
            )
            val removed = after.amount == 0.0
            if (removed) itemDao.delete(item) else itemDao.update(after)
            AdjustResult.Updated(item.id, removed, ingredient?.let { lowOnStock(it) } ?: false)
        }
    }

    /** The batch's amount; fails for level items. */
    private fun requireExact(item: InventoryItemEntity): Double =
        requireNotNull(item.amount) { "item ${item.id} is level-tracked: set a level, not an amount" }

    private suspend fun toBase(amount: Double, unit: String?, ingredient: Ingredient): ConversionResult =
        UnitConverter.toBase(amount, unit, ingredient, unitDao.getForIngredient(ingredient.id).map { it.toModel() })

    private suspend fun lowOnStock(ingredient: Ingredient): Boolean =
        lowOnStock(ingredient, itemDao.getForIngredient(ingredient.id))

    private fun lowOnStock(ingredient: Ingredient, batches: List<InventoryItemEntity>): Boolean =
        isLowOnStock(ingredient.trackingMode, ingredient.keepStockedMin, batches.sumOf { it.amount ?: 0.0 })

    /** Opens [amount] of exact batch [item] as a new batch; the rest stays as it was. */
    private suspend fun openPart(
        item: InventoryItemEntity,
        opened: InventoryItemEntity,
        amount: Double,
        now: Instant,
        actionId: String,
    ): MarkOpenedResult {
        val rest = item.copy(amount = checkNotNull(item.amount) - amount)
        itemDao.update(rest)
        val part = opened.copy(id = 0, amount = amount)
        val partId = itemDao.insert(part)
        eventDao.insertAll(
            listOf(
                rest.event(EventType.ADJUST, now, actionId, before = item, amountDelta = -amount),
                part.copy(id = partId).event(EventType.OPEN, now, actionId, before = null, from = item, amountDelta = amount),
            ),
        )
        return MarkOpenedResult.Opened(partId, checkNotNull(opened.useBy), opened.location.takeIf { it != item.location })
    }

    /**
     * Merges opened level [item] into [target], the ingredient's level item where it moves to, so
     * there stays one level item per location: [target] takes the level, the earlier use-by and is
     * opened; [item] is deleted.
     */
    private suspend fun mergeLevel(
        item: InventoryItemEntity,
        opened: InventoryItemEntity,
        target: InventoryItemEntity,
        now: Instant,
        actionId: String,
    ): MarkOpenedResult {
        val openedUseBy = checkNotNull(opened.useBy)
        val keepTargetUseBy = target.useBy != null && target.useBy < openedUseBy
        val merged = target.copy(
            level = item.level,
            useBy = if (keepTargetUseBy) target.useBy else openedUseBy,
            useByUserSet = keepTargetUseBy && target.useByUserSet,
            openedAt = now,
        )
        itemDao.update(merged)
        eventDao.insertAll(
            listOf(
                opened.event(EventType.OPEN, now, actionId, before = item),
                merged.event(EventType.ADJUST, now, actionId, before = target),
            ),
        )
        itemDao.delete(item)
        return MarkOpenedResult.Opened(target.id, checkNotNull(merged.useBy), target.location)
    }

    /**
     * An event for this item as it is after the change. [before] is the item before it (null if
     * the change created it); [from] is where it was, for the event's locations (defaults to
     * [before]). The locations are set only when the item moved.
     */
    private fun InventoryItemEntity.event(
        type: EventType,
        now: Instant,
        actionId: String,
        before: InventoryItemEntity?,
        from: InventoryItemEntity? = before,
        amountDelta: Double? = null,
        wasUseSoon: Boolean = false,
        discardReason: DiscardReason? = null,
    ): InventoryEventEntity {
        val moved = from != null && from.location != location
        return InventoryEventEntity(
            occurredAt = now,
            type = type,
            inventoryItemId = id,
            ingredientId = ingredientId,
            mealId = mealId,
            amountDelta = amountDelta,
            levelAfter = level,
            locationFrom = if (moved) from?.location else null,
            locationTo = if (moved) location else null,
            discardReason = discardReason,
            wasUseSoon = wasUseSoon,
            itemSnapshot = before?.toModel(),
            actionId = actionId,
        )
    }

    private fun newActionId() = UUID.randomUUID().toString()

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

    private fun InventoryListRow.toLeftover() = InventoryEntry.Leftover(
        itemId = item.id,
        mealId = item.mealId,
        name = checkNotNull(item.name) { "leftover ${item.id} has no name" },
        location = item.location,
        portions = checkNotNull(item.amount) { "leftover ${item.id} has no portions" },
        useBy = item.useBy,
        useByUserSet = item.useByUserSet,
        addedAt = item.addedAt,
        openedAt = item.openedAt,
    )

    /** One ingredient's rows at one location. */
    private fun List<InventoryListRow>.toIngredientEntry(): InventoryEntry.Ingredient {
        val row = first()
        val batches = map {
            InventoryBatch(
                itemId = it.item.id,
                amount = it.item.amount,
                level = it.item.level,
                useBy = it.item.useBy,
                useByUserSet = it.item.useByUserSet,
                addedAt = it.item.addedAt,
                openedAt = it.item.openedAt,
                frozenAt = it.item.frozenAt,
            )
        }.sortedWith(BATCH_ORDER)
        // Level ordinals run FULL, LOW, OUT: the lowest ordinal is the most stock.
        val level = batches.mapNotNull { it.level }.minOrNull()
        return InventoryEntry.Ingredient(
            ingredientId = checkNotNull(row.item.ingredientId),
            name = checkNotNull(row.ingredientName),
            category = CategoryRef(
                id = checkNotNull(row.categoryId),
                name = checkNotNull(row.categoryName),
                sortOrder = checkNotNull(row.categorySortOrder),
            ),
            location = row.item.location,
            baseUnit = checkNotNull(row.baseUnit),
            eachUnitName = row.eachUnitName,
            stock = if (level != null) Stock.AtLevel(level) else Stock.Amount(batches.sumOf { it.amount ?: 0.0 }),
            batches = batches,
            lowOnStock = isLowOnStock(checkNotNull(row.trackingMode), row.keepStockedMin, row.ingredientTotal ?: 0.0),
        )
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

    /** What an adjustment does to an item: [To] the item after it, or a unit it can't convert. */
    private sealed interface Change {
        data class To(val item: InventoryItemEntity) : Change
        data class Problem(val unit: String?, val baseUnit: BaseUnit) : Change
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

    private companion object {
        /** [IngredientQuery.nameRank] at or above this means only an alias matched. */
        const val NAME_RANK_ALIAS = 2

        /** An exact batch below this many base units is empty: rounding left over from unit factors (3 × 0.1 bulb). */
        const val EMPTY = 1e-6

        val BATCH_ORDER = compareBy<InventoryBatch, LocalDate?>(nullsLast()) { it.useBy }
            .thenBy { it.addedAt }
            .thenBy { it.itemId }

        val ENTRY_ORDER = compareBy<InventoryEntry, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
            .thenBy { it.location }
            .thenBy {
                when (it) {
                    is InventoryEntry.Ingredient -> it.ingredientId
                    is InventoryEntry.Leftover -> it.itemId
                }
            }
    }
}
