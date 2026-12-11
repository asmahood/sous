package com.asmahood.sous.ui.ingredient

import com.asmahood.sous.data.catalog.DuplicateIngredient
import com.asmahood.sous.data.seed.CnfFood
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode

/** The New ingredient form as entered. A null shelf life means the ingredient isn't stored there. */
data class NewIngredientForm(
    val name: String = "",
    /** Null until a category is picked; the rest of the form shows once one is. */
    val categoryId: Long? = null,
    val trackingMode: TrackingMode = TrackingMode.EXACT,
    val baseUnit: BaseUnit = BaseUnit.GRAM,
    /** Name of one unit for [BaseUnit.EACH] ("bulb"); ignored for other units. */
    val eachUnitName: String = "",
    val pantryDays: Int? = null,
    val fridgeDays: Int? = null,
    val freezerDays: Int? = null,
    /** The Canadian Nutrient File food to link once the ingredient is added; null leaves it unlinked. */
    val cnfFood: CnfFood? = null,
) {
    /** True while the unit is each and one unit has no name yet; saving waits for one. */
    val eachUnitNameMissing: Boolean get() = baseUnit == BaseUnit.EACH && eachUnitName.isBlank()

    fun shelfLifeDays(location: Location): Int? = when (location) {
        Location.PANTRY -> pantryDays
        Location.FRIDGE -> fridgeDays
        Location.FREEZER -> freezerDays
    }

    fun withShelfLife(location: Location, days: Int?): NewIngredientForm = when (location) {
        Location.PANTRY -> copy(pantryDays = days)
        Location.FRIDGE -> copy(fridgeDays = days)
        Location.FREEZER -> copy(freezerDays = days)
    }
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
    /** The CNF food picker while it's open. */
    val picker: CnfPickerView? = null,
    /** Set once the screen is done; delivered to the caller once, which then leaves the screen. */
    val result: NewIngredientResult? = null,
) {
    val category: Category? get() = categories.find { it.id == form.categoryId }

    val canSave: Boolean
        get() = form.name.isNotBlank() &&
            category != null &&
            !form.eachUnitNameMissing &&
            duplicate == null &&
            !isSaving &&
            result == null
}

/** How the New ingredient screen finished: the ingredient the calling flow should select. */
sealed interface NewIngredientResult {
    val ingredientId: Long

    /** A new ingredient was saved. */
    data class Saved(override val ingredientId: Long) : NewIngredientResult

    /** The user picked the existing ingredient the name duplicated. */
    data class UseExisting(override val ingredientId: Long) : NewIngredientResult
}
