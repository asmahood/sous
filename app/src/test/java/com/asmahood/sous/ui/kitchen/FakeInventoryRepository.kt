package com.asmahood.sous.ui.kitchen

import com.asmahood.sous.data.inventory.AddItemResult
import com.asmahood.sous.data.inventory.AddItemsResult
import com.asmahood.sous.data.inventory.AddOutcome
import com.asmahood.sous.data.inventory.InventoryAdd
import com.asmahood.sous.data.inventory.InventoryEntry
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.inventory.MarkOpenedResult
import com.asmahood.sous.data.inventory.SetUseByResult
import com.asmahood.sous.engine.model.Location
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * Serves the inventory list per location from flows the test emits into. [addItem] records the
 * add in [adds] and returns what [onAdd] gives (added as a new batch by default).
 */
class FakeInventoryRepository : InventoryRepository {

    /** The locations asked for, in order; null is everywhere. */
    val requested = mutableListOf<Location?>()

    private val flows = mutableMapOf<Location?, MutableSharedFlow<List<InventoryEntry>>>()

    fun inventory(location: Location?): MutableSharedFlow<List<InventoryEntry>> =
        flows.getOrPut(location) { MutableSharedFlow(replay = 1) }

    override fun observeInventory(location: Location?, query: String): Flow<List<InventoryEntry>> {
        requested += location
        return inventory(location)
    }

    /** Calls to [addItem], in order. */
    val adds = mutableListOf<InventoryAdd>()

    /** The result of each [addItem]; throw from it to fail the save. */
    var onAdd: (InventoryAdd) -> AddItemResult = { AddItemResult.Added(AddOutcome.NewBatch(adds.size.toLong())) }

    override suspend fun addItem(add: InventoryAdd): AddItemResult {
        adds += add
        return onAdd(add)
    }

    override suspend fun addItems(adds: List<InventoryAdd>): AddItemsResult = throw NotImplementedError()

    override suspend fun setUseBy(itemId: Long, useBy: LocalDate): SetUseByResult = throw NotImplementedError()

    override suspend fun markOpened(itemId: Long, amount: Double?): MarkOpenedResult = throw NotImplementedError()
}
