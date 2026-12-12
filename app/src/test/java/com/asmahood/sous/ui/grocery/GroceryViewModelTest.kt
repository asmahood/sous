package com.asmahood.sous.ui.grocery

import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.engine.grocery.GroceryGroup
import com.asmahood.sous.engine.grocery.GroceryList
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.recipes.FakeRecipeRepository
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class GroceryViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val fakeGrocery = FakeGroceryRepository()
    private val recipes = FakeRecipeRepository()
    private val kitchen = FakeKitchenStateRepository()
    private val days = MutableStateFlow(TODAY)
    private val subject by lazy { GroceryViewModel(fakeGrocery, recipes, kitchen, DayTicker { days }) }

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val viewModel get() = subject.also { settle() }

    /** The fake, likewise: what it recorded after the work queued so far. */
    private val grocery get() = settle().let { fakeGrocery }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private val meat = category(4, "Meat")
    private val spices = category(5, "Spices")
    private val chicken = groceryIngredient(1, "Chicken thighs")
    private val paprika = groceryIngredient(2, "Paprika", trackingMode = TrackingMode.LEVEL)
    private val chickenAuto = auto(chicken, 1000.0, "1 kg", sources = listOf(source(7, TODAY.plusDays(1), "Tray bake", 1000.0)))
    private val chickenManual = manual(5, ingredientId = 1, amount = 2.0, unit = "pack", note = "skin on", recipeId = 9)
    private val towels = manual(6, text = "Paper towels", amount = 2.0, unit = "roll", note = "big")

    private fun runWithState(block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collector.cancel()
        }
    }

    private val state get() = viewModel.uiState.value

    private fun list(vararg groups: GroceryGroup, inCart: List<com.asmahood.sous.engine.grocery.GroceryListItem> = emptyList()) =
        GroceryList.EMPTY.copy(groups = groups.toList(), inCart = inCart)

    private fun rowOf(key: String) = (state.sections.flatMap { it.rows } + state.inCart).first { it.key == key }

    @Test
    fun `loading until the list arrives, then empty`() = runWithState {
        assertFalse(state.isLoaded)
        assertFalse(state.isEmpty)
        grocery.list.value = GroceryList.EMPTY
        assertTrue(state.isLoaded)
        assertTrue(state.isEmpty)
        assertEquals(TODAY, state.today)
    }

    @Test
    fun `sections follow the list's groups with recipe names`() = runWithState {
        recipes.summaries.emit(listOf(RecipeSummary(9, "Chili", RecipeType.MAIN)))
        grocery.list.value = list(
            GroceryGroup(meat, listOf(ingredientItem(chicken, auto = chickenAuto, manualItems = listOf(chickenManual)))),
            GroceryGroup(spices, listOf(ingredientItem(paprika, auto = auto(paprika, stapleLevel = Level.LOW)))),
        )
        assertEquals(listOf("Meat", "Spices"), state.sections.map { it.title })
        assertEquals(listOf("Chili"), rowOf("i:1").recipes)
        assertEquals(GroceryRowState.Staple(Level.LOW), rowOf("i:2").state)
    }

    @Test
    fun `tick, amount bought and untick call the repository`() = runWithState {
        grocery.list.value = list(GroceryGroup(meat, listOf(ingredientItem(chicken, auto = chickenAuto), textItem(towels))))
        viewModel.onTick(rowOf("i:1"))
        viewModel.onTick(rowOf("t:6"))
        viewModel.onSetAmountBought(rowOf("i:1"), 1.2, "kg")
        viewModel.onUntick(rowOf("i:1"))
        viewModel.onUntick(rowOf("t:6"))
        assertEquals(
            listOf("tickIngredient(1,null,null)", "tickManual(6,null,null)", "tickIngredient(1,1.2,kg)", "untickIngredient(1)", "untickManual(6)"),
            grocery.calls,
        )
    }

    @Test
    fun `buying the original and going back call the repository, a meal gone meanwhile is ignored`() = runWithState {
        viewModel.onSetBuyOriginal(mealId = 7, ingredientId = 4, buy = true)
        viewModel.onSetBuyOriginal(mealId = 7, ingredientId = 4, buy = false)
        assertEquals(listOf("buyOriginal(7,4,true)", "buyOriginal(7,4,false)"), grocery.calls)

        grocery.buyOriginalFailure = android.database.sqlite.SQLiteConstraintException("FOREIGN KEY constraint failed")
        viewModel.onSetBuyOriginal(mealId = 8, ingredientId = 4, buy = true)
        assertEquals(2, grocery.calls.size)
    }

    @Test
    fun `toggling meals expands one row`() = runWithState {
        grocery.list.value = list(GroceryGroup(meat, listOf(ingredientItem(chicken, auto = chickenAuto))))
        viewModel.onToggleMeals("i:1")
        assertTrue(rowOf("i:1").expanded)
        viewModel.onToggleMeals("i:1")
        assertFalse(rowOf("i:1").expanded)
    }

    @Test
    fun `removing an auto item dismisses it and undo shows it again`() = runWithState {
        grocery.list.value = list(GroceryGroup(meat, listOf(ingredientItem(chicken, auto = chickenAuto))))
        viewModel.onRemove(rowOf("i:1"))
        assertEquals(listOf("dismiss(1)"), grocery.calls)
        val action = viewModel.undoAction!!
        assertEquals("Chicken thighs", action.message)
        viewModel.onUndo(action.actionId)
        assertEquals(listOf("dismiss(1)", "undoDismiss(1)"), grocery.calls)
        assertNull(viewModel.undoAction)
    }

    @Test
    fun `removing a row with auto and manual parts does both, undo re-adds the manual items`() = runWithState {
        grocery.list.value = list(GroceryGroup(meat, listOf(ingredientItem(chicken, auto = chickenAuto, manualItems = listOf(chickenManual)))))
        viewModel.onRemove(rowOf("i:1"))
        assertEquals(listOf("dismiss(1)", "removeManual(5)"), grocery.calls)
        viewModel.onUndo(viewModel.undoAction!!.actionId)
        assertEquals(listOf("dismiss(1)", "removeManual(5)", "undoDismiss(1)", "addIngredient(1,2.0,pack,skin on,9)"), grocery.calls)
    }

    @Test
    fun `removing a text item and undoing adds it back`() = runWithState {
        grocery.list.value = list(GroceryGroup(null, listOf(textItem(towels))))
        viewModel.onRemove(rowOf("t:6"))
        viewModel.onUndo(viewModel.undoAction!!.actionId)
        assertEquals(listOf("removeManual(6)", "addText(Paper towels,2.0,roll,big)"), grocery.calls)
    }

    @Test
    fun `removing an in-cart row unticks it first`() = runWithState {
        grocery.list.value = list(inCart = listOf(ingredientItem(chicken, auto = chickenAuto, cartEntries = listOf(cartEntry(1, ingredientId = 1)))))
        viewModel.onRemove(rowOf("i:1"))
        assertEquals(listOf("untickIngredient(1)", "dismiss(1)"), grocery.calls)
    }

    @Test
    fun `a stale or dismissed undo does nothing`() = runWithState {
        grocery.list.value = list(GroceryGroup(meat, listOf(ingredientItem(chicken, auto = chickenAuto))))
        viewModel.onRemove(rowOf("i:1"))
        val id = viewModel.undoAction!!.actionId
        viewModel.onUndo("other")
        viewModel.onUndoDismissed()
        viewModel.onUndo(id)
        assertEquals(listOf("dismiss(1)"), grocery.calls)
    }

    @Test
    fun `edits save each changed item`() = runWithState {
        viewModel.onEdit(
            listOf(
                ManualItemEdit(6, "Kitchen roll", 3.0, "roll", null),
                ManualItemEdit(5, null, null, null, "skin off"),
            ),
        )
        assertEquals(listOf("update(6,3.0,roll,null,Kitchen roll)", "update(5,null,null,skin off,null)"), grocery.calls)
    }

    @Test
    fun `a failed edit says so`() = runTest(mainDispatcherRule.dispatcher) {
        grocery.updateFailure = android.database.sqlite.SQLiteException("nope")
        viewModel.onEdit(listOf(ManualItemEdit(6, "Foil", null, null, null)))
        assertEquals(GroceryMessage.EDIT_FAILED, viewModel.messages.first())
    }
}
