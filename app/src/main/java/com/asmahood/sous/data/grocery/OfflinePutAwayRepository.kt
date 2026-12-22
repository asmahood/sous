package com.asmahood.sous.data.grocery

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.data.inventory.AddItemsResult
import com.asmahood.sous.data.inventory.AddProblem
import com.asmahood.sous.data.inventory.AddQuantity
import com.asmahood.sous.data.inventory.InventoryAdd
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.engine.grocery.GroceryList
import com.asmahood.sous.engine.grocery.GroceryListItem
import com.asmahood.sous.engine.grocery.GroceryMealSource
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.TrackingMode
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/**
 * [PutAwayRepository] over Room: drafts come from [GroceryRepository.list], batches go in through
 * [InventoryRepository.addItems] inside this repository's own transaction, so the inventory and
 * the grocery overlays change together or not at all.
 */
@Singleton
class OfflinePutAwayRepository @Inject constructor(
    private val db: SousDatabase,
    private val clock: Clock,
    private val groceryRepository: GroceryRepository,
    private val inventoryRepository: InventoryRepository,
) : PutAwayRepository {

    private val dao = db.groceryDao()

    private suspend fun currentList(): GroceryList = groceryRepository.list.filterNotNull().first()

    override suspend fun prepare(): PutAwayDraft {
        val list = currentList()
        val today = LocalDate.now(clock)
        val rows = mutableListOf<PutAwayRow>()
        val cartEntryIds = mutableSetOf<Long>()
        val manualItemIds = mutableSetOf<Long>()
        for (item in list.inCart) {
            cartEntryIds += item.cartEntries.map { it.id }
            val amounts = item.bought.ifEmpty { item.amounts }
            when (item) {
                is GroceryListItem.IngredientItem -> {
                    manualItemIds += item.manualItems.map { it.id }
                    // Always on hand (water): cleared from the list, but nothing goes in the kitchen.
                    if (item.ingredient.alwaysOnHand) continue
                    val meals = item.auto?.sources.orEmpty()
                    val quantities = amounts.map { it.amount to it.unit }.ifEmpty { listOf(null to null) }
                    // A level-tracked ingredient goes away Full once, whatever amounts were listed.
                    val perRow = if (item.ingredient.trackingMode == TrackingMode.LEVEL) {
                        quantities.take(1)
                    } else {
                        quantities
                    }
                    for ((amount, unit) in perRow) {
                        rows += PutAwayDraft.ingredientRow(rows.size, item.ingredient, amount, unit, meals, offList = false, today)
                    }
                }
                is GroceryListItem.TextItem -> {
                    manualItemIds += item.manualItem.id
                    val amount = amounts.firstOrNull()
                    rows += PutAwayRow.TextRow(
                        key = rows.size,
                        text = checkNotNull(item.manualItem.text),
                        amount = amount?.amount,
                        unit = amount?.unit,
                    )
                }
            }
        }
        return PutAwayDraft(today, rows, cartEntryIds, manualItemIds)
    }

    override suspend fun addOffList(draft: PutAwayDraft, ingredientId: Long, amount: Double?, unit: String?): PutAwayDraft? {
        require(amount == null || (amount.isFinite() && amount > 0)) { "amount must be above zero, was $amount" }
        val ingredient = db.ingredientDao().getById(ingredientId)?.toModel() ?: return null
        if (ingredient.alwaysOnHand) return draft
        val meals = plannedMeals(ingredientId)
        return draft.withRow { key -> PutAwayDraft.ingredientRow(key, ingredient, amount, unit, meals, offList = true, draft.today) }
    }

    /** The planned meals that need [ingredientId], from its auto item on the list now. */
    private suspend fun plannedMeals(ingredientId: Long): List<GroceryMealSource> {
        val list = currentList()
        return (list.groups.flatMap { it.items } + list.inCart)
            .filterIsInstance<GroceryListItem.IngredientItem>()
            .firstOrNull { it.ingredient.id == ingredientId }
            ?.auto?.sources.orEmpty()
    }

    override suspend fun confirm(draft: PutAwayDraft): PutAwayResult {
        val rows = draft.ingredientRows
        val missingAmounts = rows.filter { it.needsAmount }.associate { it.key to PutAwayProblem.NeedsAmount }
        if (missingAmounts.isNotEmpty()) {
            val needUseBy = rows.filter { it.needsUseBy && it.key !in missingAmounts }
                .associate { it.key to PutAwayProblem.NeedsUseBy(it.location) }
            return PutAwayResult.Invalid(missingAmounts + needUseBy)
        }
        return db.withTransaction {
            var actionId: String? = null
            val thawReminders = mutableListOf<ThawReminder>()
            if (rows.isNotEmpty()) {
                when (val added = inventoryRepository.addItems(rows.map { it.toAdd() })) {
                    is AddItemsResult.Invalid -> return@withTransaction PutAwayResult.Invalid(
                        added.problems.entries.associate { (index, problem) -> rows[index].key to problem.toPutAway() },
                    )
                    is AddItemsResult.Added -> {
                        actionId = added.actionId
                        rows.zip(added.outcomes).forEach { (row, outcome) ->
                            row.thawOn?.let { thawReminders += ThawReminder(row.ingredient.id, outcome.itemId, it) }
                        }
                    }
                }
            }
            val manualItems = dao.getManualItems(draft.manualItemIds)
            val cartEntries = dao.getCartEntries(draft.cartEntryIds, draft.manualItemIds)
            if (cartEntries.isNotEmpty()) dao.deleteCartEntries(cartEntries.map { it.id })
            if (manualItems.isNotEmpty()) dao.deleteManualItems(manualItems.map { it.id })
            PutAwayResult.Done(thawReminders, PutAwayReceipt(actionId, manualItems, cartEntries))
        }
    }

    override suspend fun undo(receipt: PutAwayReceipt): UndoResult = db.withTransaction {
        if (receipt.undone) return@withTransaction UndoResult.NotFound
        receipt.actionId?.let { actionId ->
            val undone = inventoryRepository.undo(actionId)
            if (undone != UndoResult.Undone) return@withTransaction undone
        }
        // Ids are never reused (AUTOINCREMENT), so the rows go back under their own; manual items
        // first, for the entries that tick them.
        val restoredManual = mutableSetOf<Long>()
        for (item in receipt.manualItems) {
            if (item.ingredientId != null && !dao.ingredientExists(item.ingredientId)) continue
            dao.restoreManualItem(item.copy(recipeId = item.recipeId?.takeIf { dao.recipeExists(it) }))
            restoredManual += item.id
        }
        for (entry in receipt.cartEntries) {
            val ticks = entry.manualItemId?.let { it in restoredManual }
                ?: entry.ingredientId?.let { dao.ingredientExists(it) }
                ?: false
            if (ticks) dao.restoreCartEntry(entry)
        }
        receipt.undone = true
        UndoResult.Undone
    }

    private fun PutAwayRow.IngredientRow.toAdd() = InventoryAdd(
        ingredientId = ingredient.id,
        location = location,
        quantity = when (val q = quantity) {
            is PutAwayQuantity.Amount -> AddQuantity.Exact(checkNotNull(q.amount), q.unit)
            PutAwayQuantity.Full -> AddQuantity.AtLevel(Level.FULL)
        },
        useBy = useByOverride,
    )

    private fun AddProblem.toPutAway(): PutAwayProblem = when (this) {
        AddProblem.IngredientNotFound -> PutAwayProblem.IngredientNotFound
        is AddProblem.NeedsConversion -> PutAwayProblem.NeedsConversion(unit, baseUnit)
        is AddProblem.NeedsUseBy -> PutAwayProblem.NeedsUseBy(location)
    }
}
