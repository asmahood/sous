package com.asmahood.sous.ui.kitchen

import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import java.time.LocalDate

/** The ingredient being added, with what the form needs to know about it. */
data class AddItemIngredient(
    val ingredient: Ingredient,
    val categoryName: String,
    /** The units an amount can be entered in, base unit first; see [addItemUnits]. */
    val units: List<String?>,
) {
    val isExact: Boolean get() = ingredient.trackingMode == TrackingMode.EXACT

    /** Always on hand (water): not tracked, so there's nothing to add. */
    val alwaysOnHand: Boolean get() = ingredient.alwaysOnHand

    /** Opening matters: it has an after-opening shelf life. */
    val canOpen: Boolean get() = ingredient.openedDays != null && !ingredient.neverExpires
}

/**
 * The Add item screen. While [searching] (always, until an ingredient is picked) it shows the
 * ingredient search; otherwise the form for [picked].
 */
data class AddItemUiState(
    val query: String = "",
    val results: List<IngredientPickerRow> = emptyList(),
    val searching: Boolean = true,
    val picked: AddItemIngredient? = null,
    /** The amount as typed, for exact-tracked ingredients. */
    val amount: String = "",
    /** The unit the amount is in; null is a plain count. */
    val unit: String? = null,
    /** A save couldn't convert the amount; the unit field says so until the unit changes. */
    val conversionFailed: Boolean = false,
    /** The unit that couldn't be converted, when [conversionFailed]; null is a plain count. */
    val unconvertibleUnit: String? = null,
    val level: Level = Level.FULL,
    val alreadyOpened: Boolean = false,
    val location: Location = Location.PANTRY,
    /** The user picked the location; ticking Already opened no longer moves it. */
    val locationChosen: Boolean = false,
    /** The ingredient isn't usually kept at [location]: a [useBy] is needed (or another location). */
    val needsUseBy: Boolean = false,
    /** The use-by the user picked, saved as set by them; null uses [estimatedUseBy]. */
    val useBy: LocalDate? = null,
    /** The use-by Sous estimates here; null when it [neverExpires] or [needsUseBy]. */
    val estimatedUseBy: LocalDate? = null,
    /** The ingredient doesn't expire, so there's no estimate (the user can still pick a date). */
    val neverExpires: Boolean = false,
    val isSaving: Boolean = false,
    val saved: Boolean = false,
) {
    /** The use-by the item gets: the picked one, else the estimate. */
    val shownUseBy: LocalDate? get() = useBy ?: estimatedUseBy

    /** True for an amount that's a positive number. */
    val amountValid: Boolean get() = parseAmount(amount) != null

    val canSave: Boolean
        get() {
            val picked = picked ?: return false
            if (searching || isSaving || saved || picked.alwaysOnHand) return false
            if (picked.isExact && !amountValid) return false
            return !needsUseBy || useBy != null
        }

    /** Leaving now would lose what was entered. */
    val isDirty: Boolean get() = picked != null && !saved
}

/** One-off messages the screen shows as a snackbar. */
enum class AddItemMessage {
    /** The database refused the save; nothing was saved. */
    SAVE_FAILED,

    /** The picked ingredient was deleted before the save; pick another. */
    INGREDIENT_GONE,
}
