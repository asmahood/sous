package com.asmahood.sous.engine.grocery

import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.GroceryCartEntry
import com.asmahood.sous.engine.model.GroceryManualItem
import com.asmahood.sous.engine.model.Ingredient

/*
 * The grocery list the Grocery tab shows: auto items with the user's manual
 * items, ticks and dismissals applied. Built by [GroceryListAssembler.assemble].
 */

/** The assembled grocery list. */
data class GroceryList(
    /** What's still to buy, by category in store order; empty groups are left out. */
    val groups: List<GroceryGroup>,
    /** Ticked items, for the In cart section at the bottom (#27 AC3). */
    val inCart: List<GroceryListItem>,
    /** Planned needs covered by a substitute, from the auto items (#25 AC4). */
    val substitutions: List<GrocerySubstitution>,
    /**
     * Ingredient ids whose dismissal no longer applies (the need changed, or
     * there's no auto item any more); the repository clears them.
     */
    val staleDismissals: List<Long>,
    /** Cart entries whose manual item or ingredient no longer exists; the repository clears them. */
    val staleCartEntryIds: List<Long>,
) {
    companion object {
        val EMPTY = GroceryList(
            groups = emptyList(),
            inCart = emptyList(),
            substitutions = emptyList(),
            staleDismissals = emptyList(),
            staleCartEntryIds = emptyList(),
        )
    }
}

/**
 * The items to buy in one store section. [category] is null for the trailing
 * group of ingredients whose category isn't known, and of plain text items
 * when there's no Other category.
 */
data class GroceryGroup(
    val category: Category?,
    val items: List<GroceryListItem>,
)

/** One row of the grocery list. */
sealed interface GroceryListItem {

    /** What to buy, combined: see [GroceryListAssembler]. Empty when no amount is known. */
    val amounts: List<GroceryAmount>

    /** The ticks that put it in the cart; empty while it's still to buy. */
    val cartEntries: List<GroceryCartEntry>

    /** The amount bought, combined like [amounts]; empty when none was entered. */
    val bought: List<GroceryAmount>

    val inCart: Boolean get() = cartEntries.isNotEmpty()

    /**
     * A catalog ingredient: its auto item, if there is one and it isn't
     * dismissed, and every manual item for it, as one row.
     */
    data class IngredientItem(
        val ingredient: Ingredient,
        /** Why the plan or kitchen needs it (meals, staple level, keep stocked); null if not needed or dismissed. */
        val auto: GroceryAutoItem?,
        /** What the user added, with notes and recipes; by when added, then id. */
        val manualItems: List<GroceryManualItem>,
        override val amounts: List<GroceryAmount>,
        override val cartEntries: List<GroceryCartEntry>,
        override val bought: List<GroceryAmount>,
    ) : GroceryListItem

    /** A plain text item (paper towels): stands alone and never touches inventory. */
    data class TextItem(
        val manualItem: GroceryManualItem,
        override val amounts: List<GroceryAmount>,
        override val cartEntries: List<GroceryCartEntry>,
        override val bought: List<GroceryAmount>,
    ) : GroceryListItem
}

/**
 * [amount] [unit] and how it reads ([display]). An ingredient's amount in its
 * base unit has [unit] "g", "ml" or [com.asmahood.sous.engine.units.UnitConverter.PLAIN_COUNT_UNIT];
 * other units are normalised as written; null is a plain count.
 */
data class GroceryAmount(
    val amount: Double,
    val unit: String?,
    val display: String,
)
