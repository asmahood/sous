package com.asmahood.sous.ui.bulkadd

import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode

/** A small catalog for bulk add tests: two categories, each base unit and both tracking modes. */
internal object BulkAddFixtures {

    private fun category(id: Long, name: String) = Category(
        id = id,
        name = name,
        sortOrder = id.toInt(),
        defaultTrackingMode = TrackingMode.EXACT,
        defaultBaseUnit = BaseUnit.GRAM,
        defaultLocation = Location.PANTRY,
    )

    private fun ingredient(
        id: Long,
        name: String,
        category: Category,
        trackingMode: TrackingMode,
        baseUnit: BaseUnit,
        usualLocation: Location = Location.PANTRY,
        eachUnitName: String? = null,
        seedKey: String? = null,
    ) = Ingredient(
        id = id,
        name = name,
        categoryId = category.id,
        trackingMode = trackingMode,
        baseUnit = baseUnit,
        eachUnitName = eachUnitName,
        usualLocation = usualLocation,
        pantryDays = 365,
        fridgeDays = 7,
        shelfLifeSource = ShelfLifeSource.FOODKEEPER,
        seedKey = seedKey,
    )

    val produce = category(1, "Produce")
    val pantry = category(2, "Grains & Baking")

    val garlic = ingredient(1, "Garlic", produce, TrackingMode.EXACT, BaseUnit.EACH, eachUnitName = "bulb", seedKey = "garlic")
    val milk = ingredient(2, "Milk", produce, TrackingMode.EXACT, BaseUnit.MILLILITRE, usualLocation = Location.FRIDGE, seedKey = "milk")
    val flour = ingredient(3, "All-purpose flour", pantry, TrackingMode.LEVEL, BaseUnit.GRAM, seedKey = "all-purpose-flour")
    val rice = ingredient(4, "White rice", pantry, TrackingMode.EXACT, BaseUnit.GRAM, seedKey = "white-rice")
    val salt = ingredient(5, "Salt", pantry, TrackingMode.LEVEL, BaseUnit.GRAM, seedKey = "salt")
    val lime = ingredient(6, "Lime", produce, TrackingMode.EXACT, BaseUnit.EACH)

    val catalog = listOf(
        CategoryWithIngredients(produce, listOf(garlic, lime, milk)),
        CategoryWithIngredients(pantry, listOf(flour, salt, rice)),
    )
}
