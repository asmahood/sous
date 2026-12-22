package com.asmahood.sous.ui.kitchen

import androidx.annotation.StringRes
import com.asmahood.sous.R
import com.asmahood.sous.data.inventory.UseSoonCount
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import java.time.LocalDate

/** What the Kitchen tab shows. */
data class KitchenUiState(
    /** False until the selected tab's inventory has loaded. */
    val isLoaded: Boolean = false,
    val selected: KitchenTab = KitchenTab.ALL,
    val sort: KitchenSort = KitchenSort.CATEGORY,
    /** True while the top bar shows the search field. */
    val searching: Boolean = false,
    /** The trimmed search the shown list was loaded for; blank when not narrowed. */
    val query: String = "",
    /** The list in [sort] order: one section per category (Leftovers, then Made ahead, first), or a single headerless one. */
    val sections: List<KitchenSection> = emptyList(),
    /** The whole kitchen's use-soon count for the banner; null hides it (nothing due, or not loaded yet). */
    val useSoon: UseSoonCount? = null,
) {
    /** Every row in display order. */
    val rows: List<KitchenRow> get() = sections.flatMap { it.rows }
}

/** How the list is ordered. */
enum class KitchenSort {
    /** Grouped under category headers in store-section order, Leftovers and Made ahead first. */
    CATEGORY,

    /** Soonest use-by first, then items that never expire, then Out staples. */
    USE_BY,
}

/** A run of rows, under [header] unless it is null. */
data class KitchenSection(val key: String, val header: SectionHeader?, val rows: List<KitchenRow>)

sealed interface SectionHeader {
    data class Category(val name: String) : SectionHeader

    data object Leftovers : SectionHeader

    /** Prepared items: spice rubs and marinades made ahead. */
    data object MadeAhead : SectionHeader
}

/** The location switch: one tab per location, and All. */
enum class KitchenTab(val location: Location?) {
    PANTRY(Location.PANTRY),
    FRIDGE(Location.FRIDGE),
    FREEZER(Location.FREEZER),
    ALL(null),
}

/** One row of the inventory list. */
sealed interface KitchenRow {
    /** Stable across emissions and tabs, for list keys and expanding. */
    val key: String
    val name: String

    /** Shown under the name on the All tab; null on a single location's tab. */
    val location: Location?

    /** The (earliest) use-by; null when nothing expires or the item is Out. */
    val useBy: UseByDisplay?

    /** An ingredient at one location; with several [batches] it expands to list them. */
    data class Ingredient(
        override val key: String,
        override val name: String,
        override val location: Location?,
        /** The batches' total, or the level. */
        val quantity: Quantity,
        override val useBy: UseByDisplay?,
        /** Only listed when there is more than one. */
        val batches: List<BatchRow>,
        val expanded: Boolean,
        /** The one item, which opens its detail; null when there are several [batches], which expand instead. */
        val itemId: Long? = null,
        /** True when the one item is opened. */
        val opened: Boolean = false,
        /** The ingredient is kept stocked and its total across the kitchen is below the minimum. */
        val lowOnStock: Boolean = false,
        /** What planned meals hold of these batches; null when none do. */
        val reserved: ReservedSummary? = null,
        /** The ingredient is always on hand: listed so it can be removed, but not counted. */
        val alwaysOnHand: Boolean = false,
    ) : KitchenRow {
        val expandable: Boolean get() = batches.size > 1
    }

    /** Portions left over from a meal. */
    data class Leftover(
        override val key: String,
        override val name: String,
        override val location: Location?,
        /** Formatted like a count: "2", "1½". */
        val portions: String,
        override val useBy: UseByDisplay?,
        val itemId: Long,
    ) : KitchenRow {
        /** Whether [portions] reads as one portion, for the singular wording. */
        val singlePortion: Boolean get() = portions == "1"
    }

    /** A spice rub or marinade made ahead, at a level. */
    data class Prepared(
        override val key: String,
        override val name: String,
        override val location: Location?,
        val level: Level,
        override val useBy: UseByDisplay?,
        val itemId: Long,
    ) : KitchenRow
}

/** One batch inside an expanded ingredient row. */
data class BatchRow(
    val itemId: Long,
    val quantity: Quantity,
    val useBy: UseByDisplay?,
    val opened: Boolean,
    /** What planned meals hold of this batch; null when none do. */
    val reserved: ReservedSummary? = null,
)

/** Stock held for planned meals (#40): [amount] in all ("300 g"). */
sealed interface ReservedSummary {
    val amount: String

    /** Held for one meal, cooked on [date]: "300 g reserved for Thu" ([today] for the day's wording). */
    data class OneMeal(override val amount: String, val date: LocalDate, val today: LocalDate) : ReservedSummary

    /** Held for [meals] meals: "450 g reserved for 2 meals". */
    data class SeveralMeals(override val amount: String, val meals: Int) : ReservedSummary
}

/** How much there is: a formatted amount ("1.5 kg", "6 egg") or a level. */
sealed interface Quantity {
    data class Amount(val text: String) : Quantity

    data class AtLevel(val level: Level) : Quantity
}

/** A use-by as the list shows it: its status colour and relative label. */
data class UseByDisplay(val status: UseByStatus, val label: UseByLabel)

@get:StringRes
internal val KitchenTab.label: Int
    get() = when (this) {
        KitchenTab.PANTRY -> R.string.location_pantry
        KitchenTab.FRIDGE -> R.string.location_fridge
        KitchenTab.FREEZER -> R.string.location_freezer
        KitchenTab.ALL -> R.string.kitchen_tab_all
    }

@get:StringRes
internal val Level.label: Int
    get() = when (this) {
        Level.FULL -> R.string.level_full
        Level.LOW -> R.string.level_low
        Level.OUT -> R.string.level_out
    }
