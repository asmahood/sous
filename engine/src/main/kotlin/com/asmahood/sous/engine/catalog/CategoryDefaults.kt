package com.asmahood.sous.engine.catalog

import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode

/**
 * A new custom ingredient called [name] in this category, with the category's
 * tracking mode, unit, location and shelf lives filled in.
 */
fun Category.newIngredient(name: String): Ingredient = Ingredient(
    name = name,
    categoryId = id,
    trackingMode = defaultTrackingMode,
    baseUnit = defaultBaseUnit,
    usualLocation = defaultLocation,
    shelfLifeSource = ShelfLifeSource.CUSTOM,
).withDefaultsFrom(this)

/**
 * This ingredient moved to [category], with the category's tracking mode,
 * base unit, usual location and shelf life per location replacing its own.
 * Used when the user picks a category for a new ingredient; everything else
 * (name, protein, opened shelf life…) is kept, except what stops making
 * sense: the one-unit name when the base unit changes, and the keep-stocked
 * minimum when the category tracks by level or uses another unit.
 */
fun Ingredient.withDefaultsFrom(category: Category): Ingredient = copy(
    categoryId = category.id,
    trackingMode = category.defaultTrackingMode,
    baseUnit = category.defaultBaseUnit,
    eachUnitName = eachUnitName.takeIf { baseUnit == category.defaultBaseUnit },
    keepStockedMin = keepStockedMin.takeIf {
        category.defaultTrackingMode == TrackingMode.EXACT && baseUnit == category.defaultBaseUnit
    },
    usualLocation = category.defaultLocation,
    pantryDays = category.defaultPantryDays,
    fridgeDays = category.defaultFridgeDays,
    freezerDays = category.defaultFreezerDays,
    shelfLifeSource = ShelfLifeSource.CUSTOM,
)
