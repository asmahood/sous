package com.asmahood.sous.ui.bulkadd

import com.asmahood.sous.data.inventory.AddQuantity
import com.asmahood.sous.ui.catalog.CategoryFilter

/**
 * One ticked ingredient as bulk add hands it on: a level ingredient at Full, or an exact amount in
 * the ingredient's base unit by name (null for a plain count), ready for an
 * [com.asmahood.sous.data.inventory.InventoryAdd].
 */
data class BulkAddPick(val ingredientId: Long, val quantity: AddQuantity)

/** What the bulk add screen shows. */
data class BulkAddUiState(
    /** False until the catalog has loaded. */
    val isLoaded: Boolean = false,
    /** Every category, in store-section order, for the filter chips. */
    val categories: List<CategoryFilter> = emptyList(),
    /** The selected filter chip's category id; null shows all categories. */
    val selectedCategoryId: Long? = null,
    val content: BulkAddContent = BulkAddContent.Browse(emptyList()),
    /** How many ingredients are ticked, in any category. */
    val tickedCount: Int = 0,
    val isSaving: Boolean = false,
    /** How many items were added once saving succeeds; the screen then closes. */
    val savedCount: Int? = null,
) {
    val canAdd: Boolean get() = tickedCount > 0 && !isSaving && savedCount == null
}

sealed interface BulkAddContent {
    /** No search: ingredients grouped by category, empty categories left out. */
    data class Browse(val sections: List<BulkAddSection>) : BulkAddContent

    /** A search for [query]: matches best first. */
    data class Results(val query: String, val rows: List<BulkAddRow>) : BulkAddContent
}

data class BulkAddSection(
    val categoryId: Long,
    val categoryName: String,
    /** Ticked ingredients in this category. */
    val tickedCount: Int,
    val rows: List<BulkAddRow>,
)

/** One ingredient row; [tick] is null when it isn't ticked. */
data class BulkAddRow(
    val id: Long,
    val name: String,
    /** Sorted; empty when the ingredient has none. */
    val aliases: List<String>,
    val tick: BulkAddTick?,
)

sealed interface BulkAddTick {
    /** A level ingredient, added as Full. */
    data object Full : BulkAddTick

    /** An exact ingredient's amount as it reads ("200 g", "2 egg"); the minus button needs [canDecrease]. */
    data class Amount(val text: String, val canDecrease: Boolean) : BulkAddTick
}

/** One-off messages for a snackbar. */
sealed interface BulkAddMessage {
    /** The staples shortcut ticked [count] more ingredients (0: they were all ticked already). */
    data class StaplesTicked(val count: Int) : BulkAddMessage

    /** Nothing was saved: these ingredients can't be added this way (no use-by estimate, or gone). */
    data class CantAdd(val names: List<String>) : BulkAddMessage

    /** Nothing was saved: the database write failed. */
    data object SaveFailed : BulkAddMessage
}
