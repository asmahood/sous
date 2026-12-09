package com.asmahood.sous.data.grocery

import com.asmahood.sous.data.db.entity.GroceryCartEntryEntity
import com.asmahood.sous.data.db.entity.GroceryManualItemEntity
import com.asmahood.sous.engine.grocery.GroceryMealSource
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.shelflife.ShelfLife
import com.asmahood.sous.engine.shelflife.UseByEstimate
import java.time.LocalDate

/*
 * Put away (#28 AC2-AC7): the In cart rows turned into inventory. The screen
 * holds a [PutAwayDraft] from [PutAwayRepository.prepare], edits it with the
 * draft's own methods (nothing is saved), and saves it with
 * [PutAwayRepository.confirm].
 */

/** How much of a row goes into the inventory. */
sealed interface PutAwayQuantity {

    /** Exact-tracked: [amount] in [unit] (null is a plain count). A null [amount] isn't known yet. */
    data class Amount(val amount: Double?, val unit: String?) : PutAwayQuantity

    /** Level-tracked: put away Full, with no amount (AC4). */
    data object Full : PutAwayQuantity
}

/** One row of the put-away screen. [key] is unique within its draft and stays put across edits. */
sealed interface PutAwayRow {
    val key: Int

    /**
     * A catalog ingredient, added as a new batch on confirm (#18 rules).
     *
     * The use-by is the user's [useByOverride] if set, else [estimate]: [addedOn] plus the shelf
     * life at [location], the same estimate [com.asmahood.sous.data.inventory.InventoryRepository.addItems]
     * makes. [meals] are the planned meals that need it (from its auto item), which drive the
     * freezer suggestion and the thaw flag.
     */
    data class IngredientRow(
        override val key: Int,
        val ingredient: Ingredient,
        val quantity: PutAwayQuantity,
        val location: Location,
        val useByOverride: LocalDate?,
        val meals: List<GroceryMealSource>,
        /** Added during put away, not from the cart (AC5). */
        val offList: Boolean,
        val addedOn: LocalDate,
    ) : PutAwayRow {

        /** The shelf-life estimate at [location]. */
        val estimate: UseByEstimate get() = ShelfLife.onAdd(ingredient, location, addedOn)

        /** The use-by the batch gets; null when it never expires or none can be estimated here. */
        val useBy: LocalDate? get() = useByOverride ?: (estimate as? UseByEstimate.UseBy)?.date

        /** The ingredient isn't usually stored at [location]: confirm needs a use-by from the user. */
        val needsUseBy: Boolean get() = useByOverride == null && estimate is UseByEstimate.NotUsuallyStoredHere

        /** An exact row with no amount yet: confirm needs one. */
        val needsAmount: Boolean get() = quantity is PutAwayQuantity.Amount && quantity.amount == null

        /**
         * Set when the row is in the fridge but a planned meal needs it after its fridge use-by and
         * it keeps in the freezer (AC3): the first such meal. The location stays the usual one; the
         * screen offers to move it.
         */
        val freezerSuggestion: FreezerSuggestion?
            get() {
                if (location != Location.FRIDGE || ingredient.freezerDays == null || ingredient.neverExpires) return null
                val fridgeUseBy = useBy ?: return null
                val meal = meals.filter { it.date > fridgeUseBy }.minByOrNull { it.date } ?: return null
                return FreezerSuggestion(fridgeUseBy, meal)
            }

        /**
         * The thaw-reminder flag: when the row goes in the freezer and a planned meal needs it, the
         * day before the earliest such meal (never before [addedOn]). The reminder itself is #52's.
         */
        val thawOn: LocalDate?
            get() {
                if (location != Location.FREEZER) return null
                val meal = meals.filter { it.date >= addedOn }.minOfOrNull { it.date } ?: return null
                return maxOf(meal.minusDays(1), addedOn)
            }
    }

    /** A plain text item: listed so the user sees it, but it never touches the inventory. */
    data class TextRow(
        override val key: Int,
        val text: String,
        val amount: Double?,
        val unit: String?,
    ) : PutAwayRow
}

/** Freeze it: planned [meal] is after the fridge use-by [fridgeUseBy]. */
data class FreezerSuggestion(val fridgeUseBy: LocalDate, val meal: GroceryMealSource)

/**
 * A put-away in progress: the [rows] the user sees, on [today]. Edits return a new draft; rows
 * are addressed by [PutAwayRow.key].
 */
data class PutAwayDraft(
    val today: LocalDate,
    val rows: List<PutAwayRow>,
    /** The cart entries confirm clears: those of the In cart rows when the draft was made. */
    internal val cartEntryIds: Set<Long>,
    /** The manual items confirm clears: text items in the cart and those of ticked ingredient rows. */
    internal val manualItemIds: Set<Long>,
) {
    val ingredientRows: List<PutAwayRow.IngredientRow> get() = rows.filterIsInstance<PutAwayRow.IngredientRow>()

    /**
     * Sets exact row [key]'s amount bought.
     * @throws IllegalArgumentException if [amount] isn't positive and finite, or the row isn't an
     *   exact ingredient row
     */
    fun setAmount(key: Int, amount: Double, unit: String?): PutAwayDraft {
        require(amount.isFinite() && amount > 0) { "amount must be above zero, was $amount" }
        return update(key) { row ->
            require(row.quantity is PutAwayQuantity.Amount) { "${row.ingredient.name} is level-tracked: it goes away Full" }
            row.copy(quantity = PutAwayQuantity.Amount(amount, cleanUnit(unit)))
        }
    }

    /**
     * Puts row [key] at [location]: the use-by is estimated again there (a use-by the user set is
     * dropped, like moving stock), and so are the freezer suggestion and thaw flag.
     */
    fun setLocation(key: Int, location: Location): PutAwayDraft = update(key) { row ->
        if (row.location == location) row else row.copy(location = location, useByOverride = null)
    }

    /** Sets row [key]'s use-by to [useBy]; null goes back to the estimate. */
    fun setUseBy(key: Int, useBy: LocalDate?): PutAwayDraft = update(key) { it.copy(useByOverride = useBy) }

    /**
     * Removes off-list row [key]. Cart rows can't be removed: the user unticks them instead.
     * @throws IllegalArgumentException if the row isn't an off-list row
     */
    fun remove(key: Int): PutAwayDraft {
        val row = rowFor(key)
        require(row is PutAwayRow.IngredientRow && row.offList) { "only off-list rows can be removed" }
        return copy(rows = rows - row)
    }

    internal fun withRow(row: (key: Int) -> PutAwayRow): PutAwayDraft =
        copy(rows = rows + row((rows.maxOfOrNull { it.key } ?: -1) + 1))

    private fun rowFor(key: Int): PutAwayRow =
        rows.firstOrNull { it.key == key } ?: throw IllegalArgumentException("no row $key")

    private fun update(key: Int, change: (PutAwayRow.IngredientRow) -> PutAwayRow.IngredientRow): PutAwayDraft {
        val row = rowFor(key)
        require(row is PutAwayRow.IngredientRow) { "row $key is a text item" }
        val changed = change(row)
        return copy(rows = rows.map { if (it.key == key) changed else it })
    }

    internal companion object {
        fun cleanUnit(unit: String?): String? = unit?.trim()?.takeIf { it.isNotEmpty() }

        /** A row for [ingredient] at its usual location: Full when level-tracked, else [amount] [unit]. */
        fun ingredientRow(
            key: Int,
            ingredient: Ingredient,
            amount: Double?,
            unit: String?,
            meals: List<GroceryMealSource>,
            offList: Boolean,
            today: LocalDate,
        ) = PutAwayRow.IngredientRow(
            key = key,
            ingredient = ingredient,
            quantity = if (ingredient.trackingMode == TrackingMode.LEVEL) {
                PutAwayQuantity.Full
            } else {
                PutAwayQuantity.Amount(amount, cleanUnit(unit))
            },
            location = ingredient.usualLocation,
            useByOverride = null,
            meals = meals,
            offList = offList,
            addedOn = today,
        )
    }
}

/** Why a row can't be put away; confirm saved nothing. */
sealed interface PutAwayProblem {

    /** An exact row with no amount. */
    data object NeedsAmount : PutAwayProblem

    /** The ingredient was deleted since the row was made. */
    data object IngredientNotFound : PutAwayProblem

    /** No known factor turns [unit] into the ingredient's [baseUnit]; ask once, save the unit and confirm again. */
    data class NeedsConversion(val unit: String?, val baseUnit: BaseUnit) : PutAwayProblem

    /** The ingredient isn't usually stored at [location]: the row needs a use-by (or another location). */
    data class NeedsUseBy(val location: Location) : PutAwayProblem
}

/** A batch put away with a thaw-reminder flag, for the reminders of #52. */
data class ThawReminder(val ingredientId: Long, val itemId: Long, val thawOn: LocalDate)

sealed interface PutAwayResult {

    /**
     * Saved. The ingredient rows were added to the inventory as action [receipt]'s action id
     * (none when there were only text rows); [thawReminders] are the flagged batches.
     * [receipt] takes it back with [PutAwayRepository.undo].
     */
    data class Done(val thawReminders: List<ThawReminder>, val receipt: PutAwayReceipt) : PutAwayResult

    /** Nothing was saved. [problems] are keyed by [PutAwayRow.key]. */
    data class Invalid(val problems: Map<Int, PutAwayProblem>) : PutAwayResult
}

/**
 * What a confirmed put-away did, for [PutAwayRepository.undo]: the inventory action and the
 * grocery rows it cleared. Held in memory, like the screen's undo snackbar.
 */
class PutAwayReceipt internal constructor(
    /** The inventory action of the added batches; null when only text rows were put away. */
    val actionId: String?,
    internal val manualItems: List<GroceryManualItemEntity>,
    internal val cartEntries: List<GroceryCartEntryEntity>,
) {
    /** Set once undone, so a second undo doesn't bring the grocery rows back twice. */
    @Volatile
    internal var undone: Boolean = false
}
