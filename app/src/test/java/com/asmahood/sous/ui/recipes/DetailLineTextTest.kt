package com.asmahood.sous.ui.recipes

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.scaling.RecipeScaler
import com.asmahood.sous.engine.snapshot.RecipeLine
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** How a recipe line reads on the detail screen: as typed at its own servings (#6 AC6), amount swapped when scaled. */
@RunWith(SousJUnitRunner::class)
class DetailLineTextTest {

    private val chicken = Ingredient(
        id = 1,
        name = "Chicken thigh",
        categoryId = 1,
        trackingMode = TrackingMode.EXACT,
        baseUnit = BaseUnit.GRAM,
        eachUnitName = null,
        usualLocation = Location.FRIDGE,
        shelfLifeSource = ShelfLifeSource.FOODKEEPER,
    )
    private val garlic = chicken.copy(id = 2, name = "Garlic", baseUnit = BaseUnit.EACH, eachUnitName = "bulb")
    private val garlicUnits = listOf(IngredientUnit(ingredientId = 2, unit = "clove", factor = 0.1))

    private fun text(typed: String, ingredient: Ingredient, amount: Double?, unit: String?, factor: Double, units: List<IngredientUnit> = emptyList()): String {
        val line = RecipeIngredient(recipeId = 1, position = 0, originalText = typed, ingredientId = ingredient.id, amount = amount, unit = unit)
        return detailLineText(RecipeScaler.scaleLine(RecipeLine.of(line, ingredient, units), factor), factor)
    }

    @Test
    fun `at the recipe's own servings the line is exactly as typed`() {
        assertEquals("500 g chicken thighs, diced", text("500 g chicken thighs, diced", chicken, 500.0, "g", 1.0))
        assertEquals("salt to taste", text("salt to taste", chicken, null, null, 1.0))
        assertEquals("2 cloves garlic, minced (optional)", text("2 cloves garlic, minced (optional)", garlic, 2.0, "clove", 1.0, garlicUnits))
    }

    @Test
    fun `scaled, only the amount and unit change`() {
        assertEquals("750 g chicken thighs, diced", text("500 g chicken thighs, diced", chicken, 500.0, "g", 1.5))
        assertEquals("≈ 3 cloves garlic, minced (optional)", text("2 cloves garlic, minced (optional)", garlic, 2.0, "clove", 1.25, garlicUnits))
    }

    @Test
    fun `a to-taste line never scales`() {
        assertEquals("salt to taste", text("salt to taste", chicken, null, null, 2.0))
    }
}
