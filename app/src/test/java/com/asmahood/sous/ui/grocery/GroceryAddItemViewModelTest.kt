package com.asmahood.sous.ui.grocery

import android.database.sqlite.SQLiteException
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.engine.grocery.GroceryGroup
import com.asmahood.sous.engine.grocery.GroceryList
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class GroceryAddItemViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val catalog = FakeCatalogRepository()
    private val grocery = FakeGroceryRepository()

    private val meat = category(4, "Meat")
    private val produce = category(5, "Produce")
    private val chicken = groceryIngredient(1, "Chicken thighs").copy(categoryId = meat.id)
    private val garlic = groceryIngredient(2, "Garlic", baseUnit = BaseUnit.EACH, eachUnitName = "bulb").copy(categoryId = produce.id)

    private fun viewModel() = GroceryAddItemViewModel(catalog, grocery)

    @Before
    fun setUp() {
        catalog.catalog.value = listOf(CategoryWithIngredients(meat, listOf(chicken)), CategoryWithIngredients(produce, listOf(garlic)))
        catalog.aliases.value = mapOf(garlic.id to listOf("garlic clove"))
        catalog.details.value = listOf(
            IngredientDetail(chicken, meat, emptyList(), emptyList()),
            IngredientDetail(garlic, produce, emptyList(), listOf(IngredientUnit(2, garlic.id, "clove", 0.1))),
        ).associateBy { it.ingredient.id }
        grocery.list.value = GroceryList.EMPTY
    }

    // ---- Search --------------------------------------------------------------------------------

    @Test
    fun `opens on an empty search with nothing offered`() {
        val state = viewModel().uiState

        assertTrue(state.searching)
        assertNull(state.picked)
        assertFalse(state.offersTextItem)
        assertFalse(state.canSave)
        assertFalse(state.isDirty)
    }

    @Test
    fun `no match offers the text item first`() {
        val vm = viewModel()

        vm.onQueryChange("paper towels")

        assertEquals(emptyList<IngredientPickerRow>(), vm.uiState.results)
        assertTrue(vm.uiState.offersTextItem)
        assertTrue(vm.uiState.textItemFirst)
    }

    @Test
    fun `matches come first, with the text item after them`() {
        val vm = viewModel()

        vm.onQueryChange("chick")

        assertEquals(listOf(IngredientPickerRow(chicken.id, "Chicken thighs", detail = "Meat")), vm.uiState.results)
        assertTrue(vm.uiState.offersTextItem)
        assertFalse(vm.uiState.textItemFirst)
    }

    @Test
    fun `text that names a match isn't offered as a text item`() {
        val vm = viewModel()

        vm.onQueryChange("Garlic ")
        assertFalse(vm.uiState.offersTextItem)

        vm.onQueryChange("GARLIC")
        assertFalse(vm.uiState.offersTextItem)
    }

    // ---- Pick ----------------------------------------------------------------------------------

    @Test
    fun `picking an ingredient offers its units with no amount`() {
        val vm = viewModel()

        vm.onPick(garlic.id)

        val picked = vm.uiState.picked as GroceryAddPick.Ingredient
        assertFalse(vm.uiState.searching)
        assertEquals(garlic, picked.ingredient)
        assertEquals("Produce", picked.categoryName)
        assertEquals(listOf("bulb", "clove"), picked.units)
        assertNull(picked.ownItemId)
        assertEquals("bulb", vm.uiState.unit)
        assertEquals("", vm.uiState.amount)
        assertTrue(vm.uiState.canSave)
        assertTrue(vm.uiState.isDirty)
    }

    @Test
    fun `New ingredient's result is picked`() {
        val vm = viewModel()
        vm.onQueryChange("chicken th")

        vm.onNewIngredient(chicken.id)

        assertEquals(chicken, (vm.uiState.picked as GroceryAddPick.Ingredient).ingredient)
    }

    @Test
    fun `a deleted ingredient says so and stays on the search`() = runTest {
        val vm = viewModel()

        vm.onPick(99)

        assertTrue(vm.uiState.searching)
        assertEquals(GroceryAddItemMessage.IngredientGone, vm.messages.first())
    }

    @Test
    fun `the user's own item already on the list opens to update`() {
        val own = manual(7, ingredientId = chicken.id, amount = 2.0, unit = "pack", note = "skin on")
        val forRecipe = manual(8, ingredientId = chicken.id, amount = 500.0, unit = "g", recipeId = 3)
        grocery.list.value = GroceryList.EMPTY.copy(
            groups = listOf(GroceryGroup(meat, listOf(ingredientItem(chicken, manualItems = listOf(forRecipe, own))))),
        )
        val vm = viewModel()

        vm.onPick(chicken.id)

        val picked = vm.uiState.picked as GroceryAddPick.Ingredient
        assertEquals(7L, picked.ownItemId)
        assertEquals("2", vm.uiState.amount)
        assertEquals("pack", vm.uiState.unit)
        assertEquals("skin on", vm.uiState.note)
        // A unit the ingredient doesn't convert is kept as a choice, after the base unit.
        assertEquals("g", picked.units.first())
        assertEquals("pack", picked.units[1])
    }

    @Test
    fun `an item only added for a recipe is added to, not updated`() {
        grocery.list.value = GroceryList.EMPTY.copy(
            inCart = listOf(ingredientItem(chicken, manualItems = listOf(manual(8, ingredientId = chicken.id, recipeId = 3)))),
        )
        val vm = viewModel()

        vm.onPick(chicken.id)

        assertNull((vm.uiState.picked as GroceryAddPick.Ingredient).ownItemId)
    }

    @Test
    fun `the search text can be taken as a text item`() {
        val vm = viewModel()
        vm.onQueryChange("  paper towels ")

        vm.onPickText()

        assertEquals(GroceryAddPick.Text, vm.uiState.picked)
        assertEquals("paper towels", vm.uiState.text)
        assertNull(vm.uiState.unit)
        assertTrue(vm.uiState.canSave)
    }

    @Test
    fun `change goes back to the search and cancel returns to the details`() {
        val vm = viewModel()
        vm.onPick(chicken.id)

        vm.onChangePick()
        assertTrue(vm.uiState.searching)

        vm.onCancelSearch()
        assertFalse(vm.uiState.searching)
        assertEquals(chicken, (vm.uiState.picked as GroceryAddPick.Ingredient).ingredient)
    }

    // ---- Details and save ----------------------------------------------------------------------

    @Test
    fun `an amount that isn't a positive number blocks saving`() {
        val vm = viewModel()
        vm.onPick(chicken.id)

        vm.onAmountChange("0")
        assertFalse(vm.uiState.amountValid)
        assertFalse(vm.uiState.canSave)

        vm.onAmountChange("1,5")
        assertTrue(vm.uiState.canSave)
    }

    @Test
    fun `a text item needs a name`() {
        val vm = viewModel()
        vm.onQueryChange("foil")
        vm.onPickText()

        vm.onTextChange("  ")

        assertFalse(vm.uiState.canSave)
    }

    @Test
    fun `saving an ingredient adds it and resets for the next item`() = runTest {
        val vm = viewModel()
        vm.onQueryChange("chick")
        vm.onPick(chicken.id)
        vm.onAmountChange("1.5")
        vm.onUnitChange("kg")
        vm.onNoteChange(" skin on ")

        vm.save()

        assertEquals(listOf("addIngredient(1,1.5,kg,skin on,null)"), grocery.calls)
        assertEquals(GroceryAddItemMessage.Added("Chicken thighs"), vm.messages.first())
        assertEquals(GroceryAddItemUiState(), vm.uiState)
        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `no amount saves no unit or note`() {
        val vm = viewModel()
        vm.onPick(chicken.id)

        vm.save()

        assertEquals(listOf("addIngredient(1,null,null,null,null)"), grocery.calls)
    }

    @Test
    fun `saving a text item adds it with its typed unit`() = runTest {
        val vm = viewModel()
        vm.onQueryChange("paper towels")
        vm.onPickText()
        vm.onTextChange("Paper towels")
        vm.onAmountChange("2")
        vm.onUnitChange(" rolls ")

        vm.save()

        assertEquals(listOf("addText(Paper towels,2.0,rolls,null)"), grocery.calls)
        assertEquals(GroceryAddItemMessage.Added("Paper towels"), vm.messages.first())
        assertTrue(vm.uiState.searching)
        assertEquals("", vm.uiState.query)
    }

    @Test
    fun `saving the user's own item updates it`() = runTest {
        grocery.list.value = GroceryList.EMPTY.copy(
            groups = listOf(GroceryGroup(meat, listOf(ingredientItem(chicken, manualItems = listOf(manual(7, ingredientId = chicken.id)))))),
        )
        val vm = viewModel()
        vm.onPick(chicken.id)
        vm.onAmountChange("3")

        vm.save()

        assertEquals(listOf("update(7,3.0,g,null,null)"), grocery.calls)
        assertEquals(GroceryAddItemMessage.Updated("Chicken thighs"), vm.messages.first())
    }

    @Test
    fun `a failed save keeps the form`() = runTest {
        grocery.updateFailure = SQLiteException("nope")
        val vm = viewModel()
        vm.onPick(chicken.id)
        vm.onAmountChange("2")

        vm.save()

        assertEquals(GroceryAddItemMessage.SaveFailed, vm.messages.first())
        assertEquals("2", vm.uiState.amount)
        assertFalse(vm.uiState.isSaving)
        assertTrue(vm.uiState.canSave)
    }
}
