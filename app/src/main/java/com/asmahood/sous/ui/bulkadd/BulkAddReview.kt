package com.asmahood.sous.ui.bulkadd

import com.asmahood.sous.data.inventory.AddQuantity
import com.asmahood.sous.data.inventory.InventoryAdd
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.shelflife.ShelfLife
import com.asmahood.sous.engine.shelflife.UseByEstimate
import com.asmahood.sous.ui.kitchen.addItemUnits
import com.asmahood.sous.ui.kitchen.baseUnitName
import com.asmahood.sous.ui.kitchen.parseAmount
import java.math.BigDecimal
import java.time.LocalDate
import kotlinx.serialization.Serializable

// Bulk add's review step (#19 AC4): each ticked ingredient with where it goes and how much, all
// editable before saving them together. A review row is the defaults (the usual location, the
// browse amount in the base unit, or Full) overlaid with what the user changed ([ReviewEdit]).

/**
 * What the user changed on one review row; null fields keep the default. Saved with the ticks, so
 * it survives process death.
 */
@Serializable
internal data class ReviewEdit(
    val location: Location? = null,
    /** The amount as typed; null keeps the browse amount. */
    val amount: String? = null,
    /** The unit chose for [amount]; only read when [unitChosen] (null is a plain count). */
    val unit: String? = null,
    val unitChosen: Boolean = false,
    val level: Level? = null,
    /** A use-by the user picked, as an epoch day; null uses the estimate (or needs one where there's none). */
    val useByEpochDay: Long? = null,
    /** The last save couldn't convert [unconvertibleUnit]; cleared when the unit changes. */
    val conversionFailed: Boolean = false,
    val unconvertibleUnit: String? = null,
    /** The last save asked for a use-by here though the estimate didn't; cleared when the location changes. */
    val useByRequired: Boolean = false,
) {
    val useBy: LocalDate? get() = useByEpochDay?.let(LocalDate::ofEpochDay)

    /** True once the amount or unit differs from the browse stepper's. */
    val hasAmount: Boolean get() = amount != null || unitChosen
}

/** What's wrong with a review row, stopping Save all. */
enum class ReviewProblem {
    /** Not usually kept at its location: needs a use-by date (or another location). */
    NEEDS_USE_BY,

    /** The amount isn't a positive number. */
    AMOUNT,

    /** The unit doesn't convert to the ingredient's base unit; pick another. */
    CONVERSION,
}

/** One item on the review screen. */
data class BulkAddReviewRow(
    val ingredientId: Long,
    val name: String,
    val isExact: Boolean,
    val location: Location,
    /** For exact ingredients: the amount as typed, in [unit] (null is a plain count). */
    val amount: String = "",
    val unit: String? = null,
    /** The units [amount] can be in, base unit first. */
    val units: List<String?> = emptyList(),
    val baseUnitName: String? = null,
    val level: Level = Level.FULL,
    val needsUseBy: Boolean = false,
    /** The use-by the user picked, saved as set by them; null uses [estimatedUseBy]. */
    val useBy: LocalDate? = null,
    /** The use-by Sous estimates at [location]; null when it [neverExpires] or [needsUseBy]. */
    val estimatedUseBy: LocalDate? = null,
    val neverExpires: Boolean = false,
    val conversionFailed: Boolean = false,
    val unconvertibleUnit: String? = null,
    val expanded: Boolean = false,
) {
    val problem: ReviewProblem?
        get() = when {
            isExact && conversionFailed -> ReviewProblem.CONVERSION
            isExact && parseAmount(amount) == null -> ReviewProblem.AMOUNT
            needsUseBy && useBy == null -> ReviewProblem.NEEDS_USE_BY
            else -> null
        }

    /** What Save all adds for this row; only valid without a [problem]. */
    fun toAdd(): InventoryAdd = InventoryAdd(
        ingredientId = ingredientId,
        location = location,
        quantity = if (isExact) AddQuantity.Exact(checkNotNull(parseAmount(amount)), unit) else AddQuantity.AtLevel(level),
        useBy = useBy,
    )
}

/** The review screen. */
data class BulkAddReviewUiState(
    /** False until the catalog has loaded. */
    val isLoaded: Boolean = false,
    /** The ticked ingredients in catalog order (category, then name). */
    val rows: List<BulkAddReviewRow> = emptyList(),
    val isSaving: Boolean = false,
    /** How many items were added once Save all succeeds; the screen then closes. */
    val savedCount: Int? = null,
) {
    val canSave: Boolean get() = rows.isNotEmpty() && rows.all { it.problem == null } && !isSaving && savedCount == null
}

/**
 * The review row for [ingredient], ticked with [baseAmount] (exact ingredients) and changed by
 * [edit]. [units] are the ingredient's own units, for the unit choices. The use-by starts at
 * [ShelfLife.onAdd]'s estimate on [today] (#385); one is needed where there's no estimate, as
 * [com.asmahood.sous.data.inventory.InventoryRepository.addItems] decides.
 */
internal fun reviewRow(
    ingredient: Ingredient,
    baseAmount: Double,
    edit: ReviewEdit?,
    units: List<IngredientUnit>,
    today: LocalDate,
    expanded: Boolean = false,
): BulkAddReviewRow {
    val location = edit?.location ?: ingredient.usualLocation
    val isExact = ingredient.trackingMode == TrackingMode.EXACT
    val base = baseUnitName(ingredient)
    val estimate = ShelfLife.onAdd(ingredient, location, today)
    val needsUseBy = edit?.useByRequired == true || estimate is UseByEstimate.NotUsuallyStoredHere
    return BulkAddReviewRow(
        ingredientId = ingredient.id,
        name = ingredient.name,
        isExact = isExact,
        location = location,
        amount = if (isExact) edit?.amount ?: plainNumber(baseAmount) else "",
        unit = when {
            !isExact -> null
            edit?.unitChosen == true -> edit.unit
            else -> base
        },
        units = if (isExact) addItemUnits(ingredient, units) else emptyList(),
        baseUnitName = base.takeIf { isExact },
        level = edit?.level ?: Level.FULL,
        needsUseBy = needsUseBy,
        useBy = edit?.useBy,
        estimatedUseBy = (estimate as? UseByEstimate.UseBy)?.date?.takeIf { !needsUseBy },
        neverExpires = estimate == UseByEstimate.NeverExpires && !needsUseBy,
        conversionFailed = edit?.conversionFailed == true,
        unconvertibleUnit = edit?.unconvertibleUnit,
        expanded = expanded,
    )
}

/** [value] without a trailing ".0" ("100", "1.5"). */
internal fun plainNumber(value: Double): String = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
