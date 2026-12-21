package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.recipe.RecipeDefaults
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/** How much of an ingredient is added. */
sealed interface AddQuantity {

    /**
     * For exact-tracked ingredients: [amount] in any unit, stored in the ingredient's base unit.
     * A null or blank [unit] is a plain count.
     */
    data class Exact(val amount: Double, val unit: String?) : AddQuantity

    /** For level-tracked ingredients. */
    data class AtLevel(val level: Level = Level.FULL) : AddQuantity
}

/** One ingredient to add to the inventory. */
data class InventoryAdd(
    val ingredientId: Long,
    val location: Location,
    val quantity: AddQuantity,
    /** The item is already open: its use-by comes from the after-opening shelf life. */
    val alreadyOpened: Boolean = false,
    /** A use-by the user entered; overrides the estimate and is stored as user-set. */
    val useBy: LocalDate? = null,
)

/** What one saved add did. */
sealed interface AddOutcome {
    val itemId: Long

    /** A new inventory item: always for exact-tracked ingredients, or the first level item at a location. */
    data class NewBatch(override val itemId: Long) : AddOutcome

    /** The ingredient's existing level item at that location now has the added level. */
    data class LevelUpdated(override val itemId: Long) : AddOutcome
}

/** Why one add can't be saved. */
sealed interface AddProblem {

    /** The ingredient no longer exists. */
    data object IngredientNotFound : AddProblem

    /**
     * No known factor turns [unit] into the ingredient's [baseUnit]; the form asks once
     * ("1 cup ≈ ___ g"), saves the unit on the ingredient and adds again. A null [unit] is a
     * plain count.
     */
    data class NeedsConversion(val unit: String?, val baseUnit: BaseUnit) : AddProblem

    /**
     * The ingredient isn't usually stored at [location], so there is no use-by estimate; the
     * form asks for a use-by (or another location) and adds again.
     */
    data class NeedsUseBy(val location: Location) : AddProblem
}

sealed interface AddItemResult {
    /** Saved as action [actionId], which [InventoryRepository.undo] takes. */
    data class Added(val outcome: AddOutcome, val actionId: String) : AddItemResult

    /** Nothing was saved. */
    data class Invalid(val problem: AddProblem) : AddItemResult
}

sealed interface AddItemsResult {
    /** Everything was saved as one action, [actionId]; [outcomes] are in request order. */
    data class Added(val outcomes: List<AddOutcome>, val actionId: String) : AddItemsResult

    /** Nothing was saved. [problems] are keyed by index into the request list. */
    data class Invalid(val problems: Map<Int, AddProblem>) : AddItemsResult
}

sealed interface SetUseByResult {
    /**
     * The item now has the use-by, marked as set by the user, saved as action [actionId]; null when
     * it already had that user-set date and nothing was saved.
     */
    data class Updated(val actionId: String?) : SetUseByResult

    /** The item no longer exists; nothing was saved. */
    data object ItemNotFound : SetUseByResult
}

sealed interface MarkOpenedResult {

    /**
     * The opened item is [itemId], to use by [useBy]. [movedTo] is where it now is, or null if it
     * stayed where it was. [itemId] differs from the requested item when part of a batch was
     * opened (a new batch) or a level item was merged into the one already at [movedTo]. Saved as
     * action [actionId].
     */
    data class Opened(val itemId: Long, val useBy: LocalDate, val movedTo: Location?, val actionId: String) : MarkOpenedResult

    /**
     * Opening doesn't change this item: its ingredient has no after-opening shelf life or never
     * expires, or it is a leftover. Nothing was saved.
     */
    data object Unaffected : MarkOpenedResult

    /** The item was already opened. Nothing was saved. */
    data object AlreadyOpened : MarkOpenedResult

    /** The item no longer exists. Nothing was saved. */
    data object ItemNotFound : MarkOpenedResult
}

sealed interface AdjustResult {

    /**
     * Saved (or nothing to change). [removed] is true when the batch reached zero and was deleted.
     * [lowOnStock] is the item's ingredient after the change: see [isLowOnStock]. [actionId] is the
     * saved action, or null when there was nothing to change.
     */
    data class Updated(val itemId: Long, val removed: Boolean, val lowOnStock: Boolean, val actionId: String?) : AdjustResult

    /**
     * No known factor turns [unit] into the ingredient's [baseUnit]; the form asks once, saves the
     * unit on the ingredient and tries again. A null [unit] is a plain count. Nothing was saved.
     */
    data class NeedsConversion(val unit: String?, val baseUnit: BaseUnit) : AdjustResult

    /** The item no longer exists. Nothing was saved. */
    data object ItemNotFound : AdjustResult
}

sealed interface MoveResult {

    /**
     * Saved. [itemId] holds the moved stock: the same item when all of it moved, a new batch when
     * part of it moved, or the level item already at the new location that it merged into.
     * [useBy] is that item's use-by (null when it never expires). [wasPastUseBy] is whether the
     * item was already past its use-by before the move, so the screen can warn that freezing
     * won't make it safe. Saved as action [actionId].
     */
    data class Moved(val itemId: Long, val useBy: LocalDate?, val wasPastUseBy: Boolean, val actionId: String) : MoveResult

    /**
     * The item isn't usually stored at [location], so there is no use-by estimate; the screen asks
     * for a use-by (or another location) and moves again. Nothing was saved.
     */
    data class NeedsUseBy(val location: Location) : MoveResult

    /**
     * No known factor turns [unit] into the ingredient's [baseUnit]; the screen asks once, saves
     * the unit on the ingredient and tries again. A null [unit] is a plain count. Nothing was saved.
     */
    data class NeedsConversion(val unit: String?, val baseUnit: BaseUnit) : MoveResult

    /** The item no longer exists. Nothing was saved. */
    data object ItemNotFound : MoveResult
}

sealed interface UndoResult {

    /** Every item the action touched is back as it was before, and the action's events are gone. */
    data object Undone : UndoResult

    /** No events have that action id: it is unknown or already undone. Nothing changed. */
    data object NotFound : UndoResult

    /**
     * A later action changed one of the items this action touched, or an item it deleted can't be
     * recreated because its ingredient is gone. Nothing changed.
     */
    data object Superseded : UndoResult
}

/** The single entry point for inventory reads and writes. */
interface InventoryRepository {

    /**
     * What is in stock at [location], or everywhere when null, narrowed by [query] unless it is
     * blank. Re-emits when the inventory or the catalog changes.
     *
     * - Ingredient batches are grouped into one [InventoryEntry.Ingredient] per ingredient and
     *   location, with their total; each leftover is its own [InventoryEntry.Leftover] and each
     *   prepared item (a rub or marinade made ahead) its own [InventoryEntry.Prepared].
     * - Exact batches and leftovers at zero are left out; level items stay listed when Out.
     *   Prepared items are removed at Out, so they are never listed Out.
     * - The search matches the start of words, ignoring accents and singular/plural, and every
     *   typed word must match: ingredients by name or alias, leftovers and prepared items by their
     *   label.
     * - Entries are ordered by name, then location (pantry, fridge, freezer).
     */
    fun observeInventory(location: Location?, query: String = ""): Flow<List<InventoryEntry>>

    /**
     * The item with [itemId] (any kind, at any amount) with its ingredient, or for a prepared item
     * its recipe's type. Re-emits when the item or its ingredient changes; emits null once the
     * item no longer exists. [InventoryItemDetail.refreeze] says whether it may be refrozen; it
     * re-emits when that changes (a thaw, or its undo).
     */
    fun observeItem(itemId: Long): Flow<InventoryItemDetail?>

    /**
     * What happened to the item with [itemId], oldest first: its events, each with the other
     * events of its action. A batch split off another (opening one, moving part) also has that
     * batch's events from before the split, marked inherited. Undone actions leave no events.
     * Re-emits when any event is written or undone; read-only.
     */
    fun observeHistory(itemId: Long): Flow<List<ItemHistoryEvent>>

    /**
     * The use-soon list on [today]: every in-stock item with a use-by, classified with
     * [com.asmahood.sous.engine.shelflife.UseByStatus] and the use-soon window setting, one row per
     * item (not grouped per ingredient). Re-emits when the inventory, the catalog or the window
     * setting changes.
     *
     * - Listed: ingredient batches with an amount, level items and prepared items that aren't Out,
     *   and leftovers with portions. Items with no use-by never appear.
     * - [UseSoonList.useSoon]: use-by from [today] through [today] plus the window.
     *   [UseSoonList.pastUseBy]: use-by before [today]. Items due later are left out.
     * - Both lists are ordered by use-by (earliest first), then name, then location (pantry,
     *   fridge, freezer).
     *
     * [today] is a parameter, not read from the clock, so the caller can switch to a new list at
     * midnight even when nothing in the database changes (`today.flatMapLatest { observeUseSoon(it) }`).
     */
    fun observeUseSoon(today: LocalDate): Flow<UseSoonList>

    /**
     * The sizes of [observeUseSoon] on [today], for the home screen; emits only when they change.
     * The number to show is [UseSoonCount.total], which includes past use-by items.
     */
    fun observeUseSoonCount(today: LocalDate): Flow<UseSoonCount>

    /**
     * Every in-stock item that was thawed ([Refreeze.THAWED_EARLIER] or [Refreeze.NOT_ADVISED]), by
     * item id; items not in the map are [Refreeze.OK]. Re-emits when the inventory, its events or
     * the catalog change.
     */
    fun observeRefreeze(): Flow<Map<Long, Refreeze>>

    /** Adds one item; see [addItems]. */
    suspend fun addItem(add: InventoryAdd): AddItemResult

    /**
     * Adds [adds] in one transaction, writing an ADD event for each, all under one action id so
     * they can be undone together. If any add has a problem nothing is saved and every problem
     * is returned.
     *
     * - Exact: the amount is converted to the ingredient's base unit (1 kg → 1000 g) and always
     *   saved as a new batch with its own use-by.
     * - Level: if the ingredient already has a level item at that location, that item takes the
     *   new level and a fresh use-by, keeping its id and added time; otherwise a new item. Adds are
     *   applied in order, so a later add can update an item an earlier one created.
     * - Use-by: the user's [InventoryAdd.useBy] if given (stored as user-set); else for an
     *   already-opened add, the after-opening use-by when opening matters for the ingredient
     *   (never later than the unopened one); else the date added plus the shelf life at that
     *   location. Never-expiring ingredients get none. With no shelf life at that location the
     *   add needs a use-by from the user ([AddProblem.NeedsUseBy]).
     * - An already-opened add is stored as opened now, at the location the user chose.
     *
     * @throws IllegalArgumentException for values the form never sends: an empty list, an amount
     *   that isn't positive and finite, or a quantity that doesn't match the ingredient's
     *   tracking mode
     */
    suspend fun addItems(adds: List<InventoryAdd>): AddItemsResult

    /**
     * Sets the use-by of the item with [itemId] (an ingredient batch, level item or leftover) to
     * [useBy], marked as set by the user so later estimates leave it alone (opening or moving the
     * item still recalculates it). Writes an ADJUST event with the item as it was. Setting the
     * user-set date the item already has saves nothing.
     */
    suspend fun setUseBy(itemId: Long, useBy: LocalDate): SetUseByResult

    /**
     * Marks the item with [itemId] opened now. Its use-by becomes today plus the ingredient's
     * after-opening shelf life, never later than its current use-by (a user-set date is replaced
     * and no longer counts as user-set), and it moves to the ingredient's after-opening location
     * if it isn't there already. Writes the events of the change under one action id, each with
     * the item as it was (or none for an item the change created), so it can be undone together.
     *
     * - [amount], in the ingredient's base unit, opens only part of an exact batch: when it is
     *   less than the batch, the opened part becomes a new batch (same added time) and the rest
     *   stays unopened with its use-by and location (an ADJUST event for the rest, an OPEN event
     *   for the new batch). Null, or at least the whole batch, opens the whole batch. The item
     *   screen passes 1 for counted ("each") ingredients and null for grams and millilitres.
     *   Level items and leftovers ignore it.
     * - A level item that moves to a location where its ingredient already has a level item is
     *   merged into that item, keeping one per location: the existing item takes the opened
     *   item's level, the earlier of the two use-bys and is marked opened (ADJUST event), and the
     *   moved item is deleted (OPEN event).
     * - Leftovers and items whose ingredient has no after-opening shelf life or never expires are
     *   [MarkOpenedResult.Unaffected]; an already opened item is
     *   [MarkOpenedResult.AlreadyOpened]. Neither saves anything.
     *
     * @throws IllegalArgumentException if [amount] isn't positive and finite
     */
    suspend fun markOpened(itemId: Long, amount: Double? = null): MarkOpenedResult

    /**
     * Sets the exact batch [itemId] to [amount] in [unit], converted to the ingredient's base unit
     * like [addItems] (a null or blank [unit] is a plain count). At zero the batch is removed.
     * Writes an ADJUST event (amount delta, the item as it was, whether it was in the use-soon
     * window) under a new action id. Setting the amount it already has saves nothing.
     *
     * @throws IllegalArgumentException if [amount] is negative or not finite, or the item isn't an
     *   exact ingredient batch
     */
    suspend fun setAmount(itemId: Long, amount: Double, unit: String?): AdjustResult

    /**
     * Subtracts [amount] in [unit] (converted like [setAmount]) from the exact batch [itemId].
     * Using at least what the batch holds empties it, and a batch that reaches zero is removed.
     * Writes a USE event with the amount actually taken off, the item as it was and whether it was
     * in the use-soon window, under a new action id.
     *
     * @throws IllegalArgumentException if [amount] isn't positive and finite, or the item isn't an
     *   exact ingredient batch
     */
    suspend fun useSome(itemId: Long, amount: Double, unit: String?): AdjustResult

    /**
     * Uses all of item [itemId]. Writes a USE event like [useSome] (the item as it was, whether it
     * was in the use-soon window) under a new action id, so [undo] restores it.
     *
     * - Exact ingredient batch: removed; the delta is minus its amount.
     * - Leftover: all its portions eaten, so it is removed; the delta is minus its portions.
     *   [AdjustResult.Updated.lowOnStock] is always false.
     * - Level ingredient item: set to Out and stays listed; the event has no amount delta and a
     *   level after of Out. An item already Out saves nothing.
     * - Prepared item: used up, so it is removed; the event has no amount delta and a level after
     *   of Out. [AdjustResult.Updated.lowOnStock] is always false.
     */
    suspend fun useAll(itemId: Long): AdjustResult

    /**
     * Sets the level item [itemId] to [level]; an Out item stays listed. Writes an ADJUST event
     * like [setAmount]. Setting the level it already has saves nothing.
     *
     * A prepared item set to Out is used up instead: it is removed and the event is a USE, like
     * [useAll]. Full and Low are an ADJUST like any level item.
     *
     * @throws IllegalArgumentException if the item isn't a level-tracked ingredient item or a
     *   prepared item
     */
    suspend fun setLevel(itemId: Long, level: Level): AdjustResult

    /**
     * Throws out all or part of item [itemId] for [reason]: all of it when [amount] is null.
     * Writes one DISCARD event (the waste record) under a new action id: the reason, the amount
     * delta, the item as it was and whether it was in the use-soon window.
     *
     * - Exact ingredient batch: [amount] in [unit], converted like [useSome]. Throwing out at least
     *   what the batch holds empties it, and a batch that reaches zero is removed. The delta is
     *   minus the base units actually thrown out.
     * - Level ingredient item: always whole; it is set to Out and stays listed. The event has no
     *   amount delta and a level after of Out. An item already Out saves nothing.
     * - Leftover: [amount] in portions ([unit] must be null); at zero it is removed. The delta is
     *   minus the portions thrown out. [AdjustResult.Updated.lowOnStock] is always false.
     * - Prepared item at a level: always whole; it is removed. The event has no amount delta and a
     *   level after of Out. [AdjustResult.Updated.lowOnStock] is always false.
     * - Prepared item in servings (a snack or dessert, #368): like a leftover, in servings.
     *
     * @throws IllegalArgumentException if [amount] isn't positive and finite, an [amount] is given
     *   for a level item, or a [unit] for a leftover or servings
     */
    suspend fun throwOut(itemId: Long, reason: DiscardReason, amount: Double? = null, unit: String? = null): AdjustResult

    /**
     * Eats [portions] of leftover [itemId], or servings of a snack or dessert batch (a prepared item
     * counted in servings, #368), fractions allowed. Eating at least the portions left empties it,
     * and an item that reaches zero is removed. Writes an EAT event under a new
     * action id, so [undo] restores it: the delta is minus the portions actually eaten, with the
     * leftover as it was and whether it was in the use-soon window.
     * [AdjustResult.Updated.lowOnStock] is always false.
     *
     * [actionId] saves the event under that action instead of a new one, so several eats (the
     * day rollover eating one slot from more than one leftover) are undone together.
     *
     * @throws IllegalArgumentException if [portions] isn't positive and finite, or the item isn't a
     *   leftover or counted in servings
     */
    suspend fun eatPortions(itemId: Long, portions: Double = 1.0, actionId: String? = null): AdjustResult

    /**
     * Moves all or part of item [itemId] (an ingredient batch, level item, leftover or prepared
     * item) to [to] as one action: one transaction and one action id, with each event holding the
     * item as it was (or none for an item the move created), so it can be undone together.
     *
     * - Use-by of the moved stock: the user's [useBy] if given (stored as user-set); else for an
     *   ingredient, today plus its shelf life at [to] (a user-set use-by is replaced; never-expiring
     *   ingredients get none), and for an opened item moved to the pantry or fridge never later
     *   than today plus its after-opening shelf life. With no shelf life at [to] the move needs a
     *   use-by from the user ([MoveResult.NeedsUseBy]). Leftovers keep in the fridge for the
     *   lowest "leftovers keep" days of their meal's recipes ([RecipeDefaults.LEFTOVERS_KEEP_DAYS]
     *   when unknown), in the freezer for [RecipeDefaults.LEFTOVERS_FREEZER_DAYS], and need a
     *   use-by in the pantry. Prepared items keep as [PreparedShelfLife.days] says.
     * - Frozen date: moving into the freezer sets it to now; moving out of it clears it.
     * - Exact batch: [amount] in [unit], converted like [useSome]. Null, or at least the whole
     *   batch, moves the whole batch (a MOVE event). Less splits it: the moved part becomes a new
     *   batch (same added and opened time; a MOVE event) and the rest stays where it was with its
     *   use-by (an ADJUST event).
     * - Leftover: [amount] in portions ([unit] must be null), split the same way.
     * - Level item: always whole. If its ingredient already has a level item at [to], the two
     *   merge so there stays one per location: the existing item takes the moved item's level,
     *   the earlier use-by and the earlier opened time (ADJUST event), and the moved item is
     *   deleted (MOVE event).
     * - Prepared item: at a level, always whole (a MOVE event); in servings (a snack or dessert,
     *   #368), split like a leftover. It never merges with another.
     *
     * @throws IllegalArgumentException if [to] is where the item already is, [amount] isn't
     *   positive and finite, an [amount] is given for a level item (a prepared one included), or a
     *   [unit] for a leftover or servings
     */
    suspend fun move(
        itemId: Long,
        to: Location,
        amount: Double? = null,
        unit: String? = null,
        useBy: LocalDate? = null,
    ): MoveResult

    /**
     * Undoes the action [actionId] (from a saved result) completely, in one transaction, using the
     * item snapshots in its events: items it changed get their earlier values back, items it
     * deleted are recreated under their original id (so screens, events and history that refer to
     * them stay valid), and items it created (added batches, the new batch of a split) are
     * deleted. Then the action's events are deleted, so an undone throw-out leaves no waste record
     * and an undone action leaves no history.
     *
     * Only the latest change to an item can be undone: if any later action touched one of the
     * items this action touched, nothing changes and the result is [UndoResult.Superseded].
     * Actions on other items in between don't matter.
     */
    suspend fun undo(actionId: String): UndoResult
}
