package com.asmahood.sous.data.grocery

import com.asmahood.sous.data.inventory.UndoResult

/**
 * Put away (#28 AC2-AC7): turns the grocery cart into inventory. See [PutAwayDraft] for the rows
 * and their edits.
 */
interface PutAwayRepository {

    /**
     * A draft of the current In cart rows (AC2-AC4), on today's date:
     * - An ingredient row per amount: the amount bought if one was entered, else the needed amount
     *   (amounts in units that don't combine, "1.2 kg + 2 cups", are a row each); no amount when
     *   neither is known. Level-tracked ingredients go away Full. Location is the ingredient's usual
     *   one, with the use-by estimated there.
     * - A text row per plain text item: listed, never added to the inventory.
     * - None for an always-on-hand ingredient (water): it leaves the list, but isn't put away.
     * - The planned meals that need each ingredient, for the freezer suggestion and thaw flag.
     */
    suspend fun prepare(): PutAwayDraft

    /**
     * [draft] with an off-list row for ingredient [ingredientId] (AC5): [amount] in [unit] (none
     * yet when null), at its usual location. Returns null if there's no such ingredient, and
     * [draft] unchanged for an always-on-hand one (nothing goes in the kitchen).
     * @throws IllegalArgumentException if [amount] isn't positive and finite
     */
    suspend fun addOffList(draft: PutAwayDraft, ingredientId: Long, amount: Double? = null, unit: String? = null): PutAwayDraft?

    /**
     * Saves [draft] in one transaction (AC6, AC7):
     * - Every ingredient row is added to the inventory, all as one action
     *   ([com.asmahood.sous.data.inventory.InventoryRepository.addItems]: the #18 rules, ADD events).
     * - The cart entries the draft was made from are removed, with the manual items of those
     *   ingredient rows and the plain text items in the cart. Auto items aren't stored, so they
     *   recalculate from the new stock: anything still short stays on the list.
     * - Unticked items, and anything ticked after the draft was made, stay.
     *
     * If any row has a problem nothing is saved and every problem is returned.
     */
    suspend fun confirm(draft: PutAwayDraft): PutAwayResult

    /**
     * Takes back the put-away [receipt] in one transaction: the inventory action is undone
     * ([com.asmahood.sous.data.inventory.InventoryRepository.undo]), then the grocery rows it
     * cleared come back under their ids (rows whose ingredient has gone stay gone). If the
     * inventory undo is [UndoResult.Superseded] or [UndoResult.NotFound], nothing changes. A
     * receipt with no inventory action only brings the grocery rows back; undoing a receipt
     * twice is [UndoResult.NotFound].
     */
    suspend fun undo(receipt: PutAwayReceipt): UndoResult
}
