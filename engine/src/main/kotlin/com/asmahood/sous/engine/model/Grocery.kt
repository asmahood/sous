package com.asmahood.sous.engine.model

import java.time.Instant

/*
 * Grocery list overlays. Auto items (shortfalls for planned meals, low staples)
 * are calculated; only what the user adds, ticks or dismisses is stored.
 */

/** An item the user added: either a catalog ingredient or free [text]. */
data class GroceryManualItem(
    val id: Long = 0,
    val ingredientId: Long? = null,
    val text: String? = null,
    val amount: Double? = null,
    val unit: String? = null,
    val note: String? = null,
    /** The recipe it was added for; null if none or since deleted. */
    val recipeId: Long? = null,
    val createdAt: Instant,
) {
    init {
        require((ingredientId == null) != (text == null)) { "needs exactly one of an ingredient or text" }
    }
}

/** Something ticked off as bought: either an ingredient's auto item or a [GroceryManualItem]. */
data class GroceryCartEntry(
    val id: Long = 0,
    val ingredientId: Long? = null,
    val manualItemId: Long? = null,
    val amountBought: Double? = null,
    val unit: String? = null,
    val tickedAt: Instant,
) {
    init {
        require((ingredientId == null) != (manualItemId == null)) { "needs exactly one of an ingredient or manual item" }
    }
}

/**
 * The user dismissed an ingredient's auto item, either at a shortfall of
 * [dismissedShortfall] base units or at [dismissedLevel].
 */
data class GroceryDismissal(
    val ingredientId: Long,
    val dismissedShortfall: Double? = null,
    val dismissedLevel: Level? = null,
    val dismissedAt: Instant,
) {
    init {
        require((dismissedShortfall == null) != (dismissedLevel == null)) {
            "exactly one of dismissedShortfall and dismissedLevel must be set"
        }
    }
}
