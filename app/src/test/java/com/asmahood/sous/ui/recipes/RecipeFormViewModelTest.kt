package com.asmahood.sous.ui.recipes

import android.database.sqlite.SQLiteException
import com.asmahood.sous.data.recipe.IngredientLineDraft
import com.asmahood.sous.data.recipe.RecipeDefaults
import com.asmahood.sous.data.recipe.RecipeDraft
import com.asmahood.sous.data.recipe.RecipeField
import com.asmahood.sous.data.recipe.SaveRecipeResult
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecipeFormViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeRecipeRepository()

    private fun viewModel() = RecipeFormViewModel(repository)

    @Test
    fun `opens as an untouched Main with the default leftovers days`() {
        val state = viewModel().uiState

        assertEquals(RecipeType.MAIN, state.form.type)
        assertEquals(RecipeDefaults.LEFTOVERS_KEEP_DAYS.toString(), state.form.leftoversKeepDays)
        assertTrue(state.form.hasLeftovers)
        assertFalse(state.isDirty)
        assertTrue(state.missing.isEmpty())
        assertNull(state.savedId)
    }

    @Test
    fun `editing makes the form dirty, and undoing the edit makes it clean again`() {
        val vm = viewModel()

        vm.onTypeChange(RecipeType.SIDE)
        assertTrue(vm.uiState.isDirty)

        vm.onTypeChange(RecipeType.MAIN)
        assertFalse(vm.uiState.isDirty)

        vm.onNameChange("Miso salmon")
        assertTrue(vm.uiState.isDirty)
        vm.onNameChange("")
        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `number fields keep digits only, without leading zeros, at most three`() {
        val vm = viewModel()

        vm.onServingsChange("4 people")
        assertEquals("4", vm.uiState.form.servings)
        vm.onServingsChange("0")
        assertEquals("", vm.uiState.form.servings)
        vm.onPrepMinutesChange("015")
        assertEquals("15", vm.uiState.form.prepMinutes)
        vm.onCookMinutesChange("12345")
        assertEquals("123", vm.uiState.form.cookMinutes)
        vm.onLeftoversKeepDaysChange("-2")
        assertEquals("2", vm.uiState.form.leftoversKeepDays)
    }

    @Test
    fun `saves the form as a draft, blank numbers as not set`() = runTest {
        val vm = viewModel()
        vm.onNameChange("Miso salmon")
        vm.onTypeChange(RecipeType.SIDE)
        vm.onServingsChange("4")
        vm.onCookMinutesChange("12")
        vm.onLeftoversKeepDaysChange("")
        vm.onFreezesWellChange(true)

        vm.save()

        assertEquals(
            listOf(
                RecipeDraft(
                    name = "Miso salmon",
                    type = RecipeType.SIDE,
                    servings = 4,
                    prepMinutes = null,
                    cookMinutes = 12,
                    leftoversKeepDays = null,
                    freezesWell = true,
                ),
            ),
            repository.createdDrafts,
        )
    }

    @Test
    fun `a rub hides leftovers but switching back restores them`() {
        val vm = viewModel()
        vm.onLeftoversKeepDaysChange("2")
        vm.onFreezesWellChange(true)

        vm.onTypeChange(RecipeType.SPICE_RUB)
        assertFalse(vm.uiState.form.hasLeftovers)

        vm.onTypeChange(RecipeType.MAIN)
        assertEquals("2", vm.uiState.form.leftoversKeepDays)
        assertTrue(vm.uiState.form.freezesWell)
    }

    @Test
    fun `an invalid save highlights the missing fields and saves nothing`() = runTest {
        repository.nextSaveResult = {
            SaveRecipeResult.Invalid(setOf(RecipeField.NAME, RecipeField.SERVINGS, RecipeField.INGREDIENTS), listOf(0))
        }
        val vm = viewModel()

        vm.save()

        assertEquals(setOf(RecipeField.NAME, RecipeField.SERVINGS, RecipeField.INGREDIENTS), vm.uiState.missing)
        assertEquals(listOf(0), vm.uiState.unlinkedLines)
        assertNull(vm.uiState.savedId)
        assertFalse(vm.uiState.isSaving)
    }

    @Test
    fun `editing a highlighted field clears only its highlight`() = runTest {
        repository.nextSaveResult = {
            SaveRecipeResult.Invalid(setOf(RecipeField.NAME, RecipeField.SERVINGS, RecipeField.INGREDIENTS))
        }
        val vm = viewModel()
        vm.save()

        vm.onNameChange("M")
        assertEquals(setOf(RecipeField.SERVINGS, RecipeField.INGREDIENTS), vm.uiState.missing)

        vm.onPrepMinutesChange("5")
        assertEquals(setOf(RecipeField.SERVINGS, RecipeField.INGREDIENTS), vm.uiState.missing)

        vm.onServingsChange("2")
        assertEquals(setOf(RecipeField.INGREDIENTS), vm.uiState.missing)
    }

    @Test
    fun `a successful save sets the new recipe's id`() = runTest {
        repository.nextSaveResult = { SaveRecipeResult.Saved(42) }
        val vm = viewModel()
        vm.onNameChange("Miso salmon")

        vm.save()

        assertEquals(42L, vm.uiState.savedId)
        assertFalse(vm.uiState.isSaving)
    }

    @Test
    fun `Save while a save is running or after one succeeded does nothing`() = runTest {
        val gate = CompletableDeferred<Unit>()
        repository.saveGate = gate
        repository.nextSaveResult = { SaveRecipeResult.Saved(7) }
        val vm = viewModel()

        vm.save()
        assertTrue(vm.uiState.isSaving)
        vm.save()
        gate.complete(Unit)
        vm.save()

        assertEquals(1, repository.createdDrafts.size)
        assertEquals(7L, vm.uiState.savedId)
    }

    @Test
    fun `a database failure is reported and the form stays as entered`() = runTest {
        repository.nextSaveResult = { throw SQLiteException("disk I/O error") }
        val vm = viewModel()
        vm.onNameChange("Miso salmon")

        vm.save()

        vm.saveFailures.first() // buffered, so it's there once save returns
        assertEquals("Miso salmon", vm.uiState.form.name)
        assertTrue(vm.uiState.isDirty)
        assertNull(vm.uiState.savedId)
        assertFalse(vm.uiState.isSaving)
    }

    // ---- Ingredient lines ----------------------------------------------------------------

    private fun RecipeFormViewModel.lineTexts() = uiState.form.lines.map { it.text }

    /** Adds a row and types [text] into it; returns the row's id. */
    private fun RecipeFormViewModel.addLine(text: String): Long {
        onAddLine()
        val id = uiState.form.lines.last().id
        onLineChange(id, text)
        return id
    }

    @Test
    fun `opens with no ingredient lines`() {
        assertTrue(viewModel().uiState.form.lines.isEmpty())
    }

    @Test
    fun `adding a line appends an empty row and asks for focus on it`() {
        val vm = viewModel()

        vm.onAddLine()
        vm.onAddLine()

        val lines = vm.uiState.form.lines
        assertEquals(listOf("", ""), vm.lineTexts())
        assertEquals(2, lines.map { it.id }.toSet().size)
        assertEquals(lines.last().id, vm.uiState.focusLineId)

        vm.onLineFocused()
        assertNull(vm.uiState.focusLineId)
    }

    @Test
    fun `typing a line parses it into its parts`() {
        val vm = viewModel()

        vm.addLine("2 cloves garlic, minced")

        val parsed = vm.uiState.form.lines.single().parsed!!
        assertEquals(2.0, parsed.amount!!, 0.0)
        assertEquals("clove", parsed.unit)
        assertEquals("garlic", parsed.ingredient)
        assertEquals("minced", parsed.prepNote)
    }

    @Test
    fun `a blank row has no parsed parts`() {
        val vm = viewModel()

        vm.addLine("   ")

        assertNull(vm.uiState.form.lines.single().parsed)
    }

    @Test
    fun `editing and removing a line change only that row`() {
        val vm = viewModel()
        val garlic = vm.addLine("garlic")
        vm.addLine("salt")
        val pepper = vm.addLine("pepper")

        vm.onLineChange(garlic, "2 cloves garlic")
        vm.onRemoveLine(pepper)

        assertEquals(listOf("2 cloves garlic", "salt"), vm.lineTexts())
    }

    @Test
    fun `Next on the last line adds a row, unless the last line is blank`() {
        val vm = viewModel()
        val salt = vm.addLine("salt")

        vm.onLineNext(salt)
        assertEquals(listOf("salt", ""), vm.lineTexts())
        val blank = vm.uiState.form.lines.last().id
        assertEquals(blank, vm.uiState.focusLineId)

        vm.onLineFocused()
        vm.onLineNext(blank)
        assertEquals(listOf("salt", ""), vm.lineTexts())
        assertNull(vm.uiState.focusLineId)
    }

    @Test
    fun `Next on an earlier line moves to the next one`() {
        val vm = viewModel()
        val salt = vm.addLine("salt")
        val pepper = vm.addLine("pepper")
        vm.onLineFocused()

        vm.onLineNext(salt)

        assertEquals(listOf("salt", "pepper"), vm.lineTexts())
        assertEquals(pepper, vm.uiState.focusLineId)
    }

    @Test
    fun `blank rows alone don't make the form dirty`() {
        val vm = viewModel()

        vm.onAddLine()
        assertFalse(vm.uiState.isDirty)

        val id = vm.uiState.form.lines.single().id
        vm.onLineChange(id, "salt")
        assertTrue(vm.uiState.isDirty)

        vm.onRemoveLine(id)
        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `saves every row in order with its parsed parts, a blank amount as to taste`() = runTest {
        val vm = viewModel()
        vm.addLine("2 cloves garlic, minced")
        vm.addLine("")
        vm.addLine("salt")
        vm.addLine("2-3 tbsp butter (optional)")

        vm.save()

        assertEquals(
            listOf(
                IngredientLineDraft("2 cloves garlic, minced", amount = 2.0, unit = "clove", prepNote = "minced"),
                IngredientLineDraft(""),
                IngredientLineDraft("salt"),
                IngredientLineDraft("2-3 tbsp butter (optional)", amount = 2.0, unit = "tbsp", optional = true),
            ),
            repository.createdDrafts.single().lines,
        )
        assertNull(repository.createdDrafts.single().lines.single { it.originalText == "salt" }.ingredientId)
    }

    @Test
    fun `adding or editing a line clears the ingredients highlight`() = runTest {
        repository.nextSaveResult = { SaveRecipeResult.Invalid(setOf(RecipeField.NAME, RecipeField.INGREDIENTS)) }
        val vm = viewModel()
        vm.save()

        vm.onAddLine()
        assertEquals(setOf(RecipeField.NAME), vm.uiState.missing)

        vm.save()
        vm.onLineChange(vm.uiState.form.lines.single().id, "salt")
        assertEquals(setOf(RecipeField.NAME), vm.uiState.missing)
    }

    @Test
    fun `editing an unlinked line clears its highlight only`() = runTest {
        val vm = viewModel()
        val garlic = vm.addLine("garlic")
        vm.addLine("salt")
        repository.nextSaveResult = { SaveRecipeResult.Invalid(unlinkedLines = listOf(0, 1)) }
        vm.save()

        vm.onLineChange(garlic, "2 cloves garlic")

        assertEquals(listOf(1), vm.uiState.unlinkedLines)
    }

    @Test
    fun `removing a line moves the later unlinked highlights up`() = runTest {
        val vm = viewModel()
        vm.addLine("garlic")
        val salt = vm.addLine("salt")
        vm.addLine("pepper")
        vm.addLine("oil")
        repository.nextSaveResult = { SaveRecipeResult.Invalid(unlinkedLines = listOf(0, 1, 3)) }
        vm.save()

        vm.onRemoveLine(salt)

        assertEquals(listOf("garlic", "pepper", "oil"), vm.lineTexts())
        assertEquals(listOf(0, 2), vm.uiState.unlinkedLines)
    }
}
