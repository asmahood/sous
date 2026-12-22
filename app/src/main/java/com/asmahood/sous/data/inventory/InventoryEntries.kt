package com.asmahood.sous.data.inventory

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.TrackingMode
import java.time.Instant
import java.time.LocalDate

/** One row of the inventory list: an ingredient at one location, a leftover or a prepared item. */
sealed interface InventoryEntry {
    val location: Location

    /** The ingredient's name, or the leftover's or prepared item's label. */
    val name: String

    /** The earliest use-by of the entry's batches; null when nothing in it expires. */
    val earliestUseBy: LocalDate?

    /**
     * Every in-stock batch of one ingredient at one [location], with their total. An ingredient
     * kept in more than one location has one entry per location.
     */
    data class Ingredient(
        val ingredientId: Long,
        override val name: String,
        val category: CategoryRef,
        override val location: Location,
        val baseUnit: BaseUnit,
        /** Name of one [BaseUnit.EACH] unit ("egg"); null for other base units. */
        val eachUnitName: String?,
        val stock: Stock,
        /** Earliest use-by first (never-expiring last), then oldest first. */
        val batches: List<InventoryBatch>,
        /**
         * The ingredient is kept stocked and its stock across every location is below the minimum;
         * the same on each of its entries. See [isLowOnStock].
         */
        val lowOnStock: Boolean = false,
        /** The ingredient is always on hand (water): these batches are listed but don't count. */
        val alwaysOnHand: Boolean = false,
    ) : InventoryEntry {
        override val earliestUseBy: LocalDate? get() = batches.mapNotNull { it.useBy }.minOrNull()
    }

    /** Portions left over from a meal; each leftover is its own entry. */
    data class Leftover(
        val itemId: Long,
        /** Null once the meal has been deleted; [name] keeps its label. */
        val mealId: Long?,
        override val name: String,
        override val location: Location,
        val portions: Double,
        val useBy: LocalDate?,
        val useByUserSet: Boolean,
        val addedAt: Instant,
        val openedAt: Instant?,
    ) : InventoryEntry {
        override val earliestUseBy: LocalDate? get() = useBy
    }

    /**
     * Something made from a recipe; each is its own entry. A rub, marinade, glaze or dressing made
     * ahead is at a [level]; a batch of a snack or dessert is counted in [servings] (#368).
     * Exactly one of the two is set.
     */
    data class Prepared(
        val itemId: Long,
        /** Null once the recipe has been deleted; [name] keeps its label. */
        val recipeId: Long?,
        override val name: String,
        override val location: Location,
        val level: Level?,
        val servings: Double? = null,
        val useBy: LocalDate?,
        val useByUserSet: Boolean,
        val addedAt: Instant,
    ) : InventoryEntry {
        override val earliestUseBy: LocalDate? get() = useBy
    }
}

/** How much of an ingredient an [InventoryEntry.Ingredient] holds. */
sealed interface Stock {
    /** Exact-tracked: the batches' total, in the ingredient's base unit. */
    data class Amount(val total: Double) : Stock

    /** Level-tracked: the item's level; Out is still listed. */
    data class AtLevel(val level: Level) : Stock
}

/** One inventory item of an ingredient. Exactly one of [amount] (base units) and [level] is set. */
data class InventoryBatch(
    val itemId: Long,
    val amount: Double?,
    val level: Level?,
    /** Null when the ingredient never expires. */
    val useBy: LocalDate?,
    val useByUserSet: Boolean,
    val addedAt: Instant,
    /** When it was opened; null while unopened. */
    val openedAt: Instant?,
    val frozenAt: Instant?,
)

/** The category an ingredient belongs to, with its store-section [sortOrder] for sorting. */
data class CategoryRef(val id: Long, val name: String, val sortOrder: Int)

/**
 * One inventory item with its catalog [ingredient]; [ingredient] is null for leftovers and prepared
 * items. [lowOnStock] is whether the ingredient is below its keep-stocked minimum (see [isLowOnStock]).
 * [preparedType] is the recipe type of a prepared item ([RecipeType.SPICE_RUB] or
 * [RecipeType.MARINADE]); null for other kinds and once the recipe has been deleted.
 * [thawedAt] is when it last came out of the freezer (null when never) and [refreeze] whether it may
 * go back in.
 */
data class InventoryItemDetail(
    val item: InventoryItem,
    val ingredient: Ingredient?,
    val lowOnStock: Boolean = false,
    val preparedType: RecipeType? = null,
    val thawedAt: Instant? = null,
    val refreeze: Refreeze = Refreeze.OK,
)

/**
 * The keep-stocked rule: an ingredient is low on stock when it is exact-tracked, has a
 * [Ingredient.keepStockedMin], and [total] (the sum of all its batches at every location, in base
 * units) is below that minimum. Nothing is stored: it clears as soon as the total is back at the
 * minimum, the minimum is removed or lowered, or the ingredient becomes level-tracked.
 */
fun isLowOnStock(trackingMode: TrackingMode, keepStockedMin: Double?, total: Double): Boolean =
    trackingMode == TrackingMode.EXACT && keepStockedMin != null && total < keepStockedMin
