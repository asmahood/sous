package com.asmahood.sous.ui.kitchen

import com.asmahood.sous.data.inventory.AddItemResult
import com.asmahood.sous.data.inventory.AdjustResult
import com.asmahood.sous.data.inventory.AddItemsResult
import com.asmahood.sous.data.inventory.AddOutcome
import com.asmahood.sous.data.inventory.InventoryAdd
import com.asmahood.sous.data.inventory.InventoryEntry
import com.asmahood.sous.data.inventory.InventoryItemDetail
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.inventory.ItemHistoryEvent
import com.asmahood.sous.data.inventory.MarkOpenedResult
import com.asmahood.sous.data.inventory.MoveResult
import com.asmahood.sous.data.inventory.Refreeze
import com.asmahood.sous.data.inventory.SetUseByResult
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.data.inventory.UseSoonCount
import com.asmahood.sous.data.inventory.UseSoonList
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Serves the inventory list per location (the query is only recorded: the test emits the narrowed
 * list) and single items from flows the test emits into.
 * [addItem] records the add in [adds] and returns what [onAdd] gives (added as a new batch by
 * default); [addItems] records the list in [batches] and returns what [onAddItems] gives;
 * [setUseBy], [markOpened] and [undo] record their calls and return [onSetUseBy] / [onMarkOpened] /
 * [onUndo]; [observeHistory] serves [history]; [setAmount], [useSome], [useAll] and [setLevel] record
 * theirs in [adjusts] and return [onAdjust]; [move] records its calls in [moves] and returns
 * [onMove]; [observeUseSoon] records the days asked for in [useSoonDays] and serves [useSoon], which
 * the test emits into.
 */
class FakeInventoryRepository : InventoryRepository {

    /** The locations asked for, in order; null is everywhere. */
    val requested = mutableListOf<Location?>()

    /** The search queries asked for, in the same order as [requested]. */
    val requestedQueries = mutableListOf<String>()

    private val flows = mutableMapOf<Location?, MutableSharedFlow<List<InventoryEntry>>>()

    fun inventory(location: Location?): MutableSharedFlow<List<InventoryEntry>> =
        flows.getOrPut(location) { MutableSharedFlow(replay = 1) }

    override fun observeInventory(location: Location?, query: String): Flow<List<InventoryEntry>> {
        requested += location
        requestedQueries += query
        return inventory(location)
    }

    /** Calls to [addItem], in order. */
    val adds = mutableListOf<InventoryAdd>()

    /** The result of each [addItem]; throw from it to fail the save. */
    var onAdd: (InventoryAdd) -> AddItemResult = { AddItemResult.Added(AddOutcome.NewBatch(adds.size.toLong()), ACTION_ID) }

    override suspend fun addItem(add: InventoryAdd): AddItemResult {
        adds += add
        return onAdd(add)
    }

    /** Calls to [addItems], in order. */
    val batches = mutableListOf<List<InventoryAdd>>()

    /** The result of each [addItems]; throw from it to fail the save. */
    var onAddItems: (List<InventoryAdd>) -> AddItemsResult = { list ->
        AddItemsResult.Added(list.indices.map { AddOutcome.NewBatch(it + 1L) }, ACTION_ID)
    }

    override suspend fun addItems(adds: List<InventoryAdd>): AddItemsResult {
        batches += adds
        return onAddItems(adds)
    }

    private val items = mutableMapOf<Long, MutableSharedFlow<InventoryItemDetail?>>()

    /** The item with [itemId]; emit into it (null: the item is gone). Nothing is emitted until the test does. */
    fun item(itemId: Long): MutableSharedFlow<InventoryItemDetail?> = items.getOrPut(itemId) { MutableSharedFlow(replay = 1) }

    override fun observeItem(itemId: Long): Flow<InventoryItemDetail?> = item(itemId)

    private val histories = mutableMapOf<Long, MutableStateFlow<List<ItemHistoryEvent>>>()

    /** The history of [itemId]; set its value. Empty until the test sets one. */
    fun history(itemId: Long): MutableStateFlow<List<ItemHistoryEvent>> = histories.getOrPut(itemId) { MutableStateFlow(emptyList()) }

    override fun observeHistory(itemId: Long): Flow<List<ItemHistoryEvent>> = history(itemId)

    /** Calls to [setUseBy], in order. */
    val useBys = mutableListOf<Pair<Long, LocalDate>>()

    var onSetUseBy: (Long, LocalDate) -> SetUseByResult = { _, _ -> SetUseByResult.Updated(ACTION_ID) }

    override suspend fun setUseBy(itemId: Long, useBy: LocalDate): SetUseByResult {
        useBys += itemId to useBy
        return onSetUseBy(itemId, useBy)
    }

    /** Calls to [markOpened] as item id and amount, in order. */
    val opens = mutableListOf<Pair<Long, Double?>>()

    var onMarkOpened: (Long, Double?) -> MarkOpenedResult = { _, _ -> MarkOpenedResult.Unaffected }

    override suspend fun markOpened(itemId: Long, amount: Double?): MarkOpenedResult {
        opens += itemId to amount
        return onMarkOpened(itemId, amount)
    }

    /** Calls to [undo], in order. */
    val undos = mutableListOf<String>()

    var onUndo: (String) -> UndoResult = { UndoResult.Undone }

    override suspend fun undo(actionId: String): UndoResult {
        undos += actionId
        return onUndo(actionId)
    }

    /** Calls to [setAmount], [useSome], [useAll], [setLevel], [throwOut] and [eatPortions], in order. */
    val adjusts = mutableListOf<Adjust>()

    /** The result of each adjust call; throw from it to fail the save. */
    var onAdjust: (Adjust) -> AdjustResult = {
        val removed = it is Adjust.UseAll || (it is Adjust.ThrowOut && it.amount == null)
        AdjustResult.Updated(it.itemId, removed = removed, lowOnStock = false, actionId = ACTION_ID)
    }

    private fun adjust(call: Adjust): AdjustResult {
        adjusts += call
        return onAdjust(call)
    }

    override suspend fun setAmount(itemId: Long, amount: Double, unit: String?): AdjustResult = adjust(Adjust.SetAmount(itemId, amount, unit))
    override suspend fun useSome(itemId: Long, amount: Double, unit: String?): AdjustResult = adjust(Adjust.UseSome(itemId, amount, unit))
    override suspend fun useAll(itemId: Long): AdjustResult = adjust(Adjust.UseAll(itemId))
    override suspend fun setLevel(itemId: Long, level: Level): AdjustResult = adjust(Adjust.SetLevel(itemId, level))
    override suspend fun throwOut(itemId: Long, reason: DiscardReason, amount: Double?, unit: String?): AdjustResult =
        adjust(Adjust.ThrowOut(itemId, reason, amount, unit))
    override suspend fun eatPortions(itemId: Long, portions: Double, actionId: String?): AdjustResult =
        adjust(Adjust.EatPortions(itemId, portions))

    /** One adjust call. */
    sealed interface Adjust {
        val itemId: Long

        data class SetAmount(override val itemId: Long, val amount: Double, val unit: String?) : Adjust
        data class UseSome(override val itemId: Long, val amount: Double, val unit: String?) : Adjust
        data class UseAll(override val itemId: Long) : Adjust
        data class SetLevel(override val itemId: Long, val level: Level) : Adjust
        data class ThrowOut(override val itemId: Long, val reason: DiscardReason, val amount: Double?, val unit: String?) : Adjust
        data class EatPortions(override val itemId: Long, val portions: Double) : Adjust
    }

    /** Calls to [move], in order. */
    val moves = mutableListOf<Move>()

    /** The result of each [move]; throw from it to fail the save. Moves the item whole, keeping its id, by default. */
    var onMove: (Move) -> MoveResult = { MoveResult.Moved(it.itemId, useBy = null, wasPastUseBy = false, actionId = ACTION_ID) }

    override suspend fun move(itemId: Long, to: Location, amount: Double?, unit: String?, useBy: LocalDate?): MoveResult {
        val call = Move(itemId, to, amount, unit, useBy)
        moves += call
        return onMove(call)
    }

    /** One [move] call. */
    data class Move(val itemId: Long, val to: Location, val amount: Double?, val unit: String?, val useBy: LocalDate?)

    /** The days [observeUseSoon] was asked for, in order. */
    val useSoonDays = mutableListOf<LocalDate>()

    private val useSoonFlows = mutableMapOf<LocalDate, MutableSharedFlow<UseSoonList>>()

    /** The use-soon list on [today]; emit into it. Nothing is emitted until the test does. */
    fun useSoon(today: LocalDate): MutableSharedFlow<UseSoonList> = useSoonFlows.getOrPut(today) { MutableSharedFlow(replay = 1) }

    override fun observeUseSoon(today: LocalDate): Flow<UseSoonList> {
        useSoonDays += today
        return useSoon(today)
    }

    /** The days [observeUseSoonCount] was asked for, in order. */
    val useSoonCountDays = mutableListOf<LocalDate>()

    /** The sizes of [useSoon] on [today], as the repository counts them. */
    override fun observeUseSoonCount(today: LocalDate): Flow<UseSoonCount> {
        useSoonCountDays += today
        return useSoon(today).map { UseSoonCount(it.useSoon.size, it.pastUseBy.size) }.distinctUntilChanged()
    }

    /** Thawed items for [observeRefreeze]; set its value. None until the test sets some. */
    val refreeze = MutableStateFlow<Map<Long, Refreeze>>(emptyMap())

    override fun observeRefreeze(): Flow<Map<Long, Refreeze>> = refreeze

    private fun unused(): Nothing = throw UnsupportedOperationException("not used by these tests")

    companion object {
        /** The action id of every saved result by default. */
        const val ACTION_ID = "action-1"
    }
}
