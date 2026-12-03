package com.asmahood.sous.ui.recipes

import android.database.sqlite.SQLiteException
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
}
