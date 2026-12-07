package com.asmahood.sous.data.inventory

import com.asmahood.sous.engine.model.BaseUnit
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
    data class Added(val outcome: AddOutcome) : AddItemResult

    /** Nothing was saved. */
    data class Invalid(val problem: AddProblem) : AddItemResult
}

sealed interface AddItemsResult {
    /** Everything was saved; [outcomes] are in request order. */
    data class Added(val outcomes: List<AddOutcome>) : AddItemsResult

    /** Nothing was saved. [problems] are keyed by index into the request list. */
    data class Invalid(val problems: Map<Int, AddProblem>) : AddItemsResult
}

/** The single entry point for inventory reads and writes. */
interface InventoryRepository {

    /**
     * What is in stock at [location], or everywhere when null, narrowed by [query] unless it is
     * blank. Re-emits when the inventory or the catalog changes.
     *
     * - Ingredient batches are grouped into one [InventoryEntry.Ingredient] per ingredient and
     *   location, with their total; each leftover is its own [InventoryEntry.Leftover].
     * - Exact batches and leftovers at zero are left out; level items stay listed when Out.
     * - The search matches the start of words, ignoring accents and singular/plural, and every
     *   typed word must match: ingredients by name or alias, leftovers by their label.
     * - Entries are ordered by name, then location (pantry, fridge, freezer).
     */
    fun observeInventory(location: Location?, query: String = ""): Flow<List<InventoryEntry>>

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
}
