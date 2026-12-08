package com.asmahood.sous.data.inventory

import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryEvent

/**
 * One event in an item's history: [event] is about the item (or, when [inherited], about the batch
 * it was split off, before the split); [related] are the other items' events of the same action,
 * which say what a split or level merge did.
 */
data class ItemHistoryEvent(
    val event: InventoryEvent,
    val related: List<InventoryEvent> = emptyList(),
    val inherited: Boolean = false,
)

/**
 * The history of item [itemId], oldest first, from [actionEvents] (every event of every action
 * that touched it, as [com.asmahood.sous.data.db.dao.InventoryEventDao.getForItemActions] reads
 * them). A batch split off another (its first event an OPEN or MOVE that created it) also gets
 * that batch's events from before the split (not its side of the split), read with [loadActions],
 * back to the first batch.
 */
internal suspend fun itemHistory(
    itemId: Long,
    actionEvents: List<InventoryEvent>,
    loadActions: suspend (itemId: Long) -> List<InventoryEvent>,
): List<ItemHistoryEvent> {
    val history = mutableListOf<ItemHistoryEvent>()
    val visited = mutableSetOf<Long>()
    var currentId = itemId
    var events = actionEvents
    var beforeEventId = Long.MAX_VALUE
    var splitActionId: String? = null
    var inherited = false
    while (visited.add(currentId)) {
        val byAction = events.groupBy { it.actionId }
        // The original's side of the split (its ADJUST) is told by the part's own split event.
        val own = events.filter { it.inventoryItemId == currentId && it.id < beforeEventId && it.actionId != splitActionId }
        history.addAll(
            0,
            own.map { event ->
                ItemHistoryEvent(event, byAction[event.actionId].orEmpty().filter { it.inventoryItemId != currentId }, inherited)
            },
        )
        val first = own.firstOrNull() ?: break
        if (first.itemSnapshot != null || first.type !in SPLIT_TYPES) break
        val originalId = byAction[first.actionId].orEmpty()
            .firstOrNull { it.type == EventType.ADJUST && it.inventoryItemId != currentId }
            ?.inventoryItemId ?: break
        beforeEventId = first.id
        splitActionId = first.actionId
        currentId = originalId
        events = loadActions(originalId)
        inherited = true
    }
    return history
}

/** The event types that can create an item by splitting it off another. */
private val SPLIT_TYPES = setOf(EventType.OPEN, EventType.MOVE)
