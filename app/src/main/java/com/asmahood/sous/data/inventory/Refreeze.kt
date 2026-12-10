package com.asmahood.sous.data.inventory

import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import java.time.Instant

/**
 * Whether an inventory item may go (back) into the freezer. An item is thawed when it is out of
 * the freezer and a MOVE event took it (or, for a partial move, the part that became it) out of
 * the freezer. Undoing that move deletes its event, so the item no longer counts as thawed.
 *
 * Not covered: a level item moved out of the freezer that merges into the ingredient's level item
 * at the new place gets an ADJUST event, so the merged item doesn't count as thawed. Meat and
 * seafood are exact-tracked, so this doesn't come up for them.
 */
enum class Refreeze {
    /** Never thawed, or in the freezer now. */
    OK,

    /** Thawed earlier: it may go back in, with a note. */
    THAWED_EARLIER,

    /** Thawed raw meat, poultry or seafood: refreezing isn't recommended, so it isn't offered. */
    NOT_ADVISED,

    ;

    companion object {
        /** The seeded categories of raw meat, poultry and seafood. Categories are a fixed set. */
        val RAW_MEAT_CATEGORIES = setOf("Meat & Poultry", "Seafood")

        /**
         * The advice for an item of [kind] in category [categoryName] (null for leftovers and
         * prepared items), at [location], last moved out of the freezer at [thawedAt] (null when
         * never).
         */
        fun of(kind: InventoryKind, categoryName: String?, location: Location, thawedAt: Instant?): Refreeze = when {
            thawedAt == null || location == Location.FREEZER -> OK
            kind == InventoryKind.INGREDIENT && categoryName in RAW_MEAT_CATEGORIES -> NOT_ADVISED
            else -> THAWED_EARLIER
        }
    }
}
