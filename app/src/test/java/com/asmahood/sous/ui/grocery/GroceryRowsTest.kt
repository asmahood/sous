package com.asmahood.sous.ui.grocery

import com.asmahood.sous.engine.grocery.GroceryGroup
import com.asmahood.sous.engine.grocery.GroceryList
import com.asmahood.sous.engine.grocery.GrocerySubstitution
import com.asmahood.sous.engine.grocery.KeepStockedShortfall
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class GroceryRowsTest {

    private val chicken = groceryIngredient(1, "Chicken thighs")
    private val paprika = groceryIngredient(2, "Paprika", trackingMode = TrackingMode.LEVEL)
    private val eggs = groceryIngredient(3, "Eggs", baseUnit = BaseUnit.EACH, eachUnitName = "egg")

    private fun row(item: com.asmahood.sous.engine.grocery.GroceryListItem, expanded: Set<String> = emptySet(), recipes: Map<Long, String> = emptyMap(), units: Map<Long, List<IngredientUnit>> = emptyMap()) =
        item.toRow(expanded, recipes, units)

    @Test
    fun `amounts join with plus`() {
        val r = row(ingredientItem(chicken, amounts = listOf(amount(1200.0, "g", "1.2 kg"), amount(2.0, "cup", "2 cups"))))
        assertEquals("1.2 kg + 2 cups", r.amount)
        assertNull(row(ingredientItem(chicken)).amount)
    }

    @Test
    fun `staple level becomes its state`() {
        val low = row(ingredientItem(paprika, auto = auto(paprika, stapleLevel = Level.LOW)))
        assertEquals(GroceryRowState.Staple(Level.LOW), low.state)
        val out = row(ingredientItem(paprika, auto = auto(paprika, stapleLevel = Level.OUT)))
        assertEquals(GroceryRowState.Staple(Level.OUT), out.state)
    }

    @Test
    fun `keep stocked counts read as bare numbers, measures with units`() {
        val e = row(ingredientItem(eggs, auto = auto(eggs, amount = 4.0, keepStocked = KeepStockedShortfall(have = 2.0, min = 6.0))))
        assertEquals(GroceryRowState.KeepStocked("2", "6"), e.state)
        val c = row(ingredientItem(chicken, auto = auto(chicken, amount = 300.0, keepStocked = KeepStockedShortfall(have = 200.0, min = 500.0))))
        assertEquals(GroceryRowState.KeepStocked("200 g", "500 g"), c.state)
    }

    @Test
    fun `meals list each source with its amount`() {
        val r = row(
            ingredientItem(
                chicken,
                auto = auto(chicken, 1000.0, "1 kg", sources = listOf(source(7, TODAY.plusDays(1), "Tray bake", 600.0), source(8, TODAY.plusDays(3), "Curry", null))),
            ),
            expanded = setOf("i:1"),
        )
        assertEquals(listOf("Tray bake", "Curry"), r.meals.map { it.name })
        assertEquals(listOf("600 g", null), r.meals.map { it.amount })
        assertTrue(r.expanded)
    }

    @Test
    fun `a meal short of a counted item reads in whole eggs from one and a fraction below`() {
        val r = row(
            ingredientItem(
                eggs,
                auto = auto(eggs, 2.0, "2 eggs", sources = listOf(source(7, TODAY.plusDays(1), "Frittata", 1.11), source(8, TODAY.plusDays(3), "Cake", 0.3))),
            ),
        )
        assertEquals(listOf("2 eggs", "⅓ egg"), r.meals.map { it.amount })
    }

    @Test
    fun `notes and recipe names come from manual items`() {
        val r = row(
            ingredientItem(chicken, manualItems = listOf(manual(5, ingredientId = 1, note = "skin on", recipeId = 9), manual(6, ingredientId = 1, recipeId = 10))),
            recipes = mapOf(9L to "Chili"),
        )
        assertEquals(listOf("skin on"), r.notes)
        assertEquals(listOf("Chili"), r.recipes)
    }

    @Test
    fun `a note that repeats the recipe name is left out`() {
        val r = row(ingredientItem(chicken, manualItems = listOf(manual(5, ingredientId = 1, note = "chili", recipeId = 9))), recipes = mapOf(9L to "Chili"))
        assertEquals(emptyList<String>(), r.notes)
        assertEquals(listOf("Chili"), r.recipes)
    }

    @Test
    fun `removal follows what the row holds`() {
        assertEquals(GroceryRemoval.DISMISS, row(ingredientItem(chicken, auto = auto(chicken))).removal)
        assertEquals(GroceryRemoval.REMOVE, row(ingredientItem(chicken, manualItems = listOf(manual(5, ingredientId = 1)))).removal)
        assertEquals(GroceryRemoval.BOTH, row(ingredientItem(chicken, auto = auto(chicken), manualItems = listOf(manual(5, ingredientId = 1)))).removal)
        assertEquals(GroceryRemoval.NONE, row(ingredientItem(chicken, cartEntries = listOf(cartEntry(1, ingredientId = 1)))).removal)
        assertEquals(GroceryRemoval.REMOVE, row(textItem(manual(4, text = "Paper towels"))).removal)
    }

    @Test
    fun `cart rows show the amount bought`() {
        val r = row(ingredientItem(chicken, cartEntries = listOf(cartEntry(1, ingredientId = 1, bought = 1.2, unit = "kg")), bought = listOf(amount(1200.0, "g", "1.2 kg"))))
        assertTrue(r.inCart)
        assertEquals("1.2 kg", r.bought)
        assertFalse(row(ingredientItem(chicken)).inCart)
    }

    @Test
    fun `unit choices start with the base unit and default to the amount's unit`() {
        val units = mapOf(1L to listOf(IngredientUnit(id = 1, ingredientId = 1, unit = "pack", factor = 500.0)))
        val r = row(ingredientItem(chicken, amounts = listOf(amount(1000.0, "g", "1 kg"))), units = units)
        assertEquals("g", r.unitChoices!!.first())
        assertTrue("pack" in r.unitChoices)
        assertEquals("g", r.defaultUnit)
        val e = row(ingredientItem(eggs, amounts = listOf(amount(4.0, "each", "4 eggs"))))
        assertEquals("egg", e.defaultUnit)
    }

    @Test
    fun `text items have free units and their own key`() {
        val r = row(textItem(manual(4, text = "Paper towels", unit = "roll", note = "big"), amounts = listOf(amount(2.0, "roll", "2 rolls"))))
        assertEquals("t:4", r.key)
        assertEquals(GroceryTarget.Text(4), r.target)
        assertEquals("Paper towels", r.name)
        assertNull(r.unitChoices)
        assertEquals("roll", r.defaultUnit)
        assertEquals(listOf("big"), r.notes)
    }

    @Test
    fun `a meal the row is bought for instead of a substitute names it, other meals it covers are offered`() {
        val shallot = groceryIngredient(4, "Shallot")
        val onion = groceryIngredient(5, "Onion")
        val soy = groceryIngredient(6, "Soy sauce")
        val honey = groceryIngredient(7, "Honey")
        fun substitution(mealId: Long, ingredient: com.asmahood.sous.engine.model.Ingredient, bought: Boolean, vararg uses: com.asmahood.sous.engine.model.Ingredient) =
            GrocerySubstitution(mealId, TODAY.plusDays(mealId), MealType.DINNER, "Meal $mealId", ingredient, uses.toList(), 50.0, bought)
        val list = GroceryList.EMPTY.copy(
            groups = listOf(
                GroceryGroup(
                    category(1, "Veg"),
                    listOf(ingredientItem(shallot, auto = auto(shallot, 100.0, "100 g", sources = listOf(source(1, TODAY.plusDays(1), "Meal 1", 50.0), source(2, TODAY.plusDays(2), "Meal 2", 50.0))))),
                ),
            ),
            substitutions = listOf(
                substitution(1, shallot, bought = true, onion),
                substitution(3, shallot, bought = false, soy, honey),
                substitution(4, chicken, bought = false, onion),
            ),
        )

        val r = groceryState(list, emptySet(), emptyMap(), emptyMap()).first.single().rows.single()

        assertEquals(listOf("onion", null), r.meals.map { it.instead })
        assertEquals(listOf(GroceryCoveredLine(3, TODAY.plusDays(3), MealType.DINNER, "Meal 3", "soy sauce + honey")), r.covered)
    }

    @Test
    fun `groups become sections and the uncategorised group has no title`() {
        val list = GroceryList.EMPTY.copy(
            groups = listOf(
                GroceryGroup(category(4, "Meat"), listOf(ingredientItem(chicken, auto = auto(chicken)))),
                GroceryGroup(null, listOf(textItem(manual(4, text = "Foil")))),
            ),
            inCart = listOf(ingredientItem(eggs, cartEntries = listOf(cartEntry(1, ingredientId = 3)))),
        )
        val (sections, inCart) = groceryState(list, emptySet(), emptyMap(), emptyMap())
        assertEquals(listOf("Meat", null), sections.map { it.title })
        assertEquals(listOf("c:4", "c:none"), sections.map { it.key })
        assertEquals(listOf("i:3"), inCart.map { it.key })
    }

    @Test
    fun `editable items are what the user added, with the row's units`() {
        val units = mapOf(1L to listOf(IngredientUnit(id = 1, ingredientId = 1, unit = "pack", factor = 500.0)))
        val r = row(
            ingredientItem(
                chicken,
                auto = auto(chicken),
                manualItems = listOf(manual(5, ingredientId = 1, amount = 2.0, unit = "tray", recipeId = 9), manual(6, ingredientId = 1, note = "skin on")),
            ),
            recipes = mapOf(9L to "Chili"),
            units = units,
        )
        assertEquals(listOf(5L, 6L), r.editable.map { it.manualItemId })
        val forChili = r.editable[0]
        assertEquals("Chili", forChili.recipe)
        assertNull(forChili.text)
        assertEquals(2.0, forChili.amount)
        // A unit the ingredient doesn't convert stays a choice, after the base unit.
        assertEquals(listOf("g", "tray"), forChili.unitChoices!!.take(2))
        assertEquals("skin on", r.editable[1].note)
        assertEquals(r.unitChoices, r.editable[1].unitChoices)
    }

    @Test
    fun `auto-only rows have nothing to edit, text items edit their text`() {
        assertEquals(emptyList<EditableItem>(), row(ingredientItem(chicken, auto = auto(chicken))).editable)
        val t = row(textItem(manual(4, text = "Paper towels", amount = 2.0, unit = "roll"))).editable.single()
        assertEquals(EditableItem(4, "Paper towels", 2.0, "roll", null, null, null), t)
    }
}
