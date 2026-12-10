package com.asmahood.sous.data.grocery

import android.util.Log
import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.dao.GroceryDao
import com.asmahood.sous.data.db.dao.GroceryOverlayRows
import com.asmahood.sous.data.db.entity.GroceryBuyOriginalEntity
import com.asmahood.sous.data.db.entity.GroceryCartEntryEntity
import com.asmahood.sous.data.db.entity.GroceryDismissalEntity
import com.asmahood.sous.data.db.entity.GroceryManualItemEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.di.ApplicationScope
import com.asmahood.sous.di.DefaultDispatcher
import com.asmahood.sous.engine.grocery.GroceryAutoItem
import com.asmahood.sous.engine.grocery.GroceryAutoItemBuilder
import com.asmahood.sous.engine.grocery.GroceryList
import com.asmahood.sous.engine.grocery.GroceryListAssembler
import com.asmahood.sous.engine.model.Category
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext

/**
 * [GroceryRepository] over Room.
 *
 * The list combines the shared kitchen state (which already follows the plan,
 * inventory, catalog and the day), the overlay tables ([GroceryDao.TABLES],
 * read in one transaction) and the category order. Each change runs
 * [GroceryAutoItemBuilder] and [GroceryListAssembler] on [dispatcher]; a newer
 * change cancels a run still going. A failed run is logged and the last list
 * kept. Substitute covers come from the kitchen state's plan simulation, which
 * already honours the buy-original choices.
 *
 * After each list, the overlays it reports stale are cleared: a dismissal only
 * if it's still the one the list saw, a cart entry only if what it ticks is
 * really gone from the database (not just from an older kitchen read). The
 * clear rereads the overlays once, finds nothing stale and writes nothing, so
 * it can't loop.
 *
 * The list is shared on the app scope while collected, and for [STOP_TIMEOUT] after.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class OfflineGroceryRepository @Inject constructor(
    private val db: SousDatabase,
    private val clock: Clock,
    kitchenStateRepository: KitchenStateRepository,
    private val settingsRepository: SettingsRepository,
    @ApplicationScope scope: CoroutineScope,
    @DefaultDispatcher private val dispatcher: CoroutineDispatcher,
) : GroceryRepository {

    private val dao = db.groceryDao()

    private val overlays: Flow<GroceryOverlayRows> =
        db.invalidationTracker.createFlow(*GroceryDao.TABLES).map { dao.loadOverlays() }

    private val categoryOrder: Flow<List<Category>> =
        combine(
            db.categoryDao().observeAll(),
            settingsRepository.settings.map { it.groceryCategoryOrder }.distinctUntilChanged(),
        ) { categories, saved -> GroceryCategoryOrder.apply(categories.map { it.toModel() }, saved) }
            .distinctUntilChanged()

    override val list: StateFlow<GroceryList?> =
        combine(kitchenStateRepository.state.filterNotNull(), overlays, categoryOrder, ::Inputs)
            .transformLatest { inputs ->
                val list = try {
                    withContext(dispatcher) { assemble(inputs) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Keep the last good list; the next change tries again.
                    Log.e(TAG, "Grocery list computation failed", e)
                    return@transformLatest
                }
                emit(list)
                clearStale(inputs.overlays, list)
            }
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT.inWholeMilliseconds), null)

    private class Inputs(val kitchen: KitchenState, val overlays: GroceryOverlayRows, val categories: List<Category>)

    private fun assemble(inputs: Inputs): GroceryList {
        val snapshot = inputs.kitchen.snapshot
        val overlays = inputs.overlays
        val auto = GroceryAutoItemBuilder.build(
            kitchen = snapshot,
            simulation = inputs.kitchen.simulation,
            covers = inputs.kitchen.simulation.covers,
            buyOriginal = overlays.buyOriginal.map { it.toModel() }.toSet(),
        )
        return GroceryListAssembler.assemble(
            auto = auto,
            manualItems = overlays.manualItems.map { it.toModel() },
            cartEntries = overlays.cartEntries.map { it.toModel() },
            dismissals = overlays.dismissals.map { it.toModel() },
            categories = inputs.categories,
            ingredients = snapshot.ingredients,
            units = snapshot.ingredientUnits.groupBy { it.ingredientId },
        )
    }

    private suspend fun clearStale(overlays: GroceryOverlayRows, list: GroceryList) {
        if (list.staleDismissals.isEmpty() && list.staleCartEntryIds.isEmpty()) return
        try {
            val dismissedAt = overlays.dismissals.associate { it.ingredientId to it.dismissedAt }
            db.withTransaction {
                for (ingredientId in list.staleDismissals) {
                    val at = dismissedAt[ingredientId] ?: continue
                    dao.deleteDismissalIfUnchanged(ingredientId, at)
                }
                if (list.staleCartEntryIds.isNotEmpty()) dao.deleteOrphanedCartEntries(list.staleCartEntryIds)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Stale rows change nothing shown; the next list tries again.
            Log.e(TAG, "Clearing stale grocery overlays failed", e)
        }
    }

    // ---- Manual items ----

    override suspend fun addIngredientItem(
        ingredientId: Long,
        amount: Double?,
        unit: String?,
        note: String?,
        recipeId: Long?,
    ): Long = dao.insertManualItem(
        GroceryManualItemEntity(
            ingredientId = ingredientId,
            text = null,
            amount = checkAmount(amount),
            unit = clean(unit),
            note = clean(note),
            recipeId = recipeId,
            createdAt = clock.instant(),
        ),
    )

    override suspend fun addTextItem(text: String, amount: Double?, unit: String?, note: String?): Long =
        dao.insertManualItem(
            GroceryManualItemEntity(
                ingredientId = null,
                text = requireText(text),
                amount = checkAmount(amount),
                unit = clean(unit),
                note = clean(note),
                recipeId = null,
                createdAt = clock.instant(),
            ),
        )

    override suspend fun updateManualItem(id: Long, amount: Double?, unit: String?, note: String?, text: String?) {
        checkAmount(amount)
        val newText = text?.let(::requireText)
        db.withTransaction {
            val item = dao.getManualItem(id) ?: return@withTransaction
            require(newText == null || item.text != null) { "an ingredient item has no text" }
            dao.updateManualItem(
                item.copy(amount = amount, unit = clean(unit), note = clean(note), text = newText ?: item.text),
            )
        }
    }

    override suspend fun removeManualItem(id: Long) = dao.deleteManualItem(id)

    // ---- Dismissals ----

    override suspend fun dismiss(item: GroceryAutoItem) {
        val level = item.stapleLevel
        dao.upsertDismissal(
            GroceryDismissalEntity(
                ingredientId = item.ingredient.id,
                dismissedShortfall = if (level == null) item.amount ?: 0.0 else null,
                dismissedLevel = level,
                dismissedAt = clock.instant(),
            ),
        )
    }

    override suspend fun undoDismiss(ingredientId: Long) = dao.deleteDismissal(ingredientId)

    // ---- Cart ----

    override suspend fun tickIngredient(ingredientId: Long, amountBought: Double?, unit: String?): Long =
        tick(amountBought, unit, { dao.cartEntriesForIngredient(ingredientId) }) { now ->
            GroceryCartEntryEntity(
                ingredientId = ingredientId,
                manualItemId = null,
                amountBought = amountBought,
                unit = clean(unit),
                tickedAt = now,
            )
        }

    override suspend fun tickManualItem(manualItemId: Long, amountBought: Double?, unit: String?): Long =
        tick(amountBought, unit, { dao.cartEntriesForManualItem(manualItemId) }) { now ->
            GroceryCartEntryEntity(
                ingredientId = null,
                manualItemId = manualItemId,
                amountBought = amountBought,
                unit = clean(unit),
                tickedAt = now,
            )
        }

    /** Updates the oldest of [existing]'s entries (dropping any others) or inserts [new]. */
    private suspend fun tick(
        amountBought: Double?,
        unit: String?,
        existing: suspend () -> List<GroceryCartEntryEntity>,
        new: (Instant) -> GroceryCartEntryEntity,
    ): Long {
        checkAmount(amountBought)
        return db.withTransaction {
            val entries = existing()
            val first = entries.firstOrNull() ?: return@withTransaction dao.insertCartEntry(new(clock.instant()))
            dao.updateCartEntry(first.copy(amountBought = amountBought, unit = clean(unit)))
            if (entries.size > 1) dao.deleteCartEntries(entries.drop(1).map { it.id })
            first.id
        }
    }

    override suspend fun untickIngredient(ingredientId: Long) = dao.deleteCartEntriesForIngredient(ingredientId)

    override suspend fun untickManualItem(manualItemId: Long) = dao.deleteCartEntriesForManualItem(manualItemId)

    // ---- Buy the original instead ----

    override suspend fun setBuyOriginal(mealId: Long, ingredientId: Long, buyOriginal: Boolean) {
        if (buyOriginal) {
            dao.insertBuyOriginal(GroceryBuyOriginalEntity(mealId = mealId, ingredientId = ingredientId))
        } else {
            dao.deleteBuyOriginal(mealId, ingredientId)
        }
    }

    // ---- Category order ----

    override fun observeCategoryOrder(): Flow<List<Category>> = categoryOrder

    override suspend fun setCategoryOrder(categoryIds: List<Long>) =
        settingsRepository.setGroceryCategoryOrder(categoryIds)

    override suspend fun resetCategoryOrder() = settingsRepository.setGroceryCategoryOrder(emptyList())

    private fun clean(text: String?): String? = text?.trim()?.takeIf { it.isNotEmpty() }

    private fun requireText(text: String): String =
        requireNotNull(clean(text)) { "text can't be blank" }

    private fun checkAmount(amount: Double?): Double? {
        require(amount == null || (amount.isFinite() && amount > 0)) { "amount must be above zero, was $amount" }
        return amount
    }

    companion object {
        val STOP_TIMEOUT = 5.seconds
        private const val TAG = "GroceryList"
    }
}
