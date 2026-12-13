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
    private val celery = chicken.copy(id = 3, name = "Celery", baseUnit = BaseUnit.EACH, eachUnitName = "stalk")
    private val tomatoes = chicken.copy(id = 4, name = "Crushed tomatoes")
    private val onion = chicken.copy(id = 5, name = "Onion", baseUnit = BaseUnit.EACH, eachUnitName = null)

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
        assertEquals("2½ cloves garlic, minced (optional)", text("2 cloves garlic, minced (optional)", garlic, 2.0, "clove", 1.25, garlicUnits))
        assertEquals("≈ 2½ cloves garlic, minced (optional)", text("2 cloves garlic, minced (optional)", garlic, 2.0, "clove", 1.2, garlicUnits))
    }

    @Test
    fun `a unit already in the ingredient words isn't said twice`() {
        // Saved with unit "stalk", though the typed words carry it after the ingredient.
        assertEquals("½ celery stalk, finely diced", text("1 celery stalk, finely diced", celery, 1.0, "stalk", 0.5))
        assertEquals("2 celery stalks, finely diced", text("1 celery stalk, finely diced", celery, 1.0, "stalk", 2.0))
        assertEquals("1 celery stalk, sliced", text("2 celery stalks, sliced", celery, 2.0, "stalk", 0.5))
        // Typed in the app, the same line saves no unit: a plain count of celery's stalks.
        assertEquals("2 celery stalks, finely diced", text("1 celery stalk, finely diced", celery, 1.0, null, 2.0))
    }

    @Test
    fun `counted units scale to kitchen fractions, not up to a whole one`() {
        assertEquals("½ can crushed tomatoes, 796 ml", text("1 can (796 ml) crushed tomatoes", tomatoes, 1.0, "can", 0.5))
        assertEquals("⅓ onion, finely chopped", text("1 onion, finely chopped", onion, 1.0, null, 1.0 / 3))
    }

    @Test
    fun `a plain count's ingredient word follows the scaled amount`() {
        assertEquals("1 onion, diced", text("2 onions, diced", onion, 2.0, null, 0.5))
        assertEquals("½ onion, diced", text("2 onions, diced", onion, 2.0, null, 0.25))
        assertEquals("2 onions", text("1 onion", onion, 1.0, null, 2.0))
        assertEquals("1 red onion", text("2 red onions", onion, 2.0, null, 0.5))
        assertEquals("1½ onions", text("3 onions", onion, 3.0, null, 0.5))
    }

    @Test
    fun `a plain count's last word that isn't the ingredient stays as typed`() {
        // No comma before the note, so the last word is "chopped", not the onion.
        assertEquals("2 onion finely chopped", text("1 onion finely chopped", onion, 1.0, null, 2.0))
    }

    @Test
    fun `a to-taste line never scales`() {
        assertEquals("salt to taste", text("salt to taste", chicken, null, null, 2.0))
    }
}
