package com.asmahood.sous.engine.catalog

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class CategoryDefaultsTest {

    private val produce = Category(
        id = 3,
        name = "Produce",
        sortOrder = 1,
        defaultTrackingMode = TrackingMode.EXACT,
        defaultBaseUnit = BaseUnit.EACH,
        defaultLocation = Location.FRIDGE,
        defaultPantryDays = null,
        defaultFridgeDays = 5,
        defaultFreezerDays = 240,
    )

    private val spices = Category(
        id = 7,
        name = "Spices",
        sortOrder = 9,
        defaultTrackingMode = TrackingMode.LEVEL,
        defaultBaseUnit = BaseUnit.GRAM,
        defaultLocation = Location.PANTRY,
        defaultPantryDays = 1095,
    )

    @Test
    fun `a new ingredient takes the category's tracking, unit, location and shelf lives`() {
        val ingredient = produce.newIngredient("Romanesco")

        ingredient.name shouldBe "Romanesco"
        ingredient.id shouldBe 0
        ingredient.categoryId shouldBe 3
        ingredient.trackingMode shouldBe TrackingMode.EXACT
        ingredient.baseUnit shouldBe BaseUnit.EACH
        ingredient.usualLocation shouldBe Location.FRIDGE
        ingredient.pantryDays shouldBe null
        ingredient.fridgeDays shouldBe 5
        ingredient.freezerDays shouldBe 240
        ingredient.shelfLifeSource shouldBe ShelfLifeSource.CUSTOM
        ingredient.seedKey shouldBe null
        ingredient.isSeeded shouldBe false
    }

    @Test
    fun `picking another category replaces the defaults and keeps the rest`() {
        val edited = produce.newIngredient("Sumac").copy(protein = Protein.TOFU, openedDays = 30, fridgeDays = 9)

        val moved = edited.withDefaultsFrom(spices)

        moved.name shouldBe "Sumac"
        moved.protein shouldBe Protein.TOFU
        moved.openedDays shouldBe 30
        moved.categoryId shouldBe 7
        moved.trackingMode shouldBe TrackingMode.LEVEL
        moved.baseUnit shouldBe BaseUnit.GRAM
        moved.usualLocation shouldBe Location.PANTRY
        moved.pantryDays shouldBe 1095
        moved.fridgeDays shouldBe null
        moved.freezerDays shouldBe null
    }

    @Test
    fun `unit name and keep-stocked minimum survive only while they still make sense`() {
        val egg = produce.newIngredient("Duck egg").copy(eachUnitName = "egg", keepStockedMin = 6.0)

        egg.withDefaultsFrom(produce.copy(id = 4)).let {
            it.eachUnitName shouldBe "egg"
            it.keepStockedMin shouldBe 6.0
        }
        egg.withDefaultsFrom(spices).let {
            it.eachUnitName shouldBe null
            it.keepStockedMin shouldBe null
        }
        egg.withDefaultsFrom(produce.copy(defaultTrackingMode = TrackingMode.LEVEL)).keepStockedMin shouldBe null
    }
}
