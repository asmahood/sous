package com.asmahood.sous.ui.ingredient

import com.asmahood.sous.data.catalog.DuplicateIngredient
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode

/**
 * The New ingredient form as entered. Shelf-life fields hold the typed digits; blank means the
 * ingredient isn't stored there.
 */
data class NewIngredientForm(
    val name: String = "",
    /** Null until a category is picked; the rest of the form shows once one is. */
    val categoryId: Long? = null,
    val trackingMode: TrackingMode = TrackingMode.EXACT,
    val baseUnit: BaseUnit = BaseUnit.GRAM,
    /** Name of one unit for [BaseUnit.EACH] ("bulb"); ignored for other units. */
    val eachUnitName: String = "",
    val pantryDays: String = "",
    val fridgeDays: String = "",
    val freezerDays: String = "",
) {
    fun daysText(location: Location): String = when (location) {
        Location.PANTRY -> pantryDays
        Location.FRIDGE -> fridgeDays
        Location.FREEZER -> freezerDays
    }

    fun withDaysText(location: Location, text: String): NewIngredientForm = when (location) {
        Location.PANTRY -> copy(pantryDays = text)
        Location.FRIDGE -> copy(fridgeDays = text)
        Location.FREEZER -> copy(freezerDays = text)
    }

    /** Shelf life at [location] in days; null when blank (not stored there) or not a whole number. */
    fun days(location: Location): Int? = daysText(location).toIntOrNull()

    /** True when [location]'s shelf life is filled in but isn't at least one day. */
    fun hasDaysError(location: Location): Boolean = daysText(location).isNotEmpty() && (days(location) ?: 0) < 1
}

/** What the New ingredient screen shows. */
data class NewIngredientUiState(
    val form: NewIngredientForm = NewIngredientForm(),
    /** Every category in store-section order. */
    val categories: List<Category> = emptyList(),
    /** The existing ingredient the name duplicates; saving is blocked while there is one. */
    val duplicate: DuplicateIngredient? = null,
    /** True once anything differs from how the form opened; closing then asks to discard. */
    val isDirty: Boolean = false,
    val isSaving: Boolean = false,
    /** Set once the screen is done; the caller navigates and calls back to clear it. */
    val result: NewIngredientResult? = null,
) {
    val category: Category? get() = categories.find { it.id == form.categoryId }

    val canSave: Boolean
        get() = form.name.isNotBlank() &&
            category != null &&
            duplicate == null &&
            !isSaving &&
            result == null &&
            Location.entries.none { form.hasDaysError(it) }
}

/** How the New ingredient screen finished: the ingredient the calling flow should select. */
sealed interface NewIngredientResult {
    val ingredientId: Long

    /** A new ingredient was saved. */
    data class Saved(override val ingredientId: Long) : NewIngredientResult

    /** The user picked the existing ingredient the name duplicated. */
    data class UseExisting(override val ingredientId: Long) : NewIngredientResult
}
