package com.asmahood.sous.ui.recipes

import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.data.recipe.DeleteRecipeResult
import com.asmahood.sous.data.recipe.IngredientLineDraft
import com.asmahood.sous.data.recipe.RecipeDraft
import com.asmahood.sous.data.recipe.SaveRecipeResult
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.Tag
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.tags.FakeTagRepository
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The recipe form editing a saved recipe: loading it, saving it, Duplicate and Delete. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class RecipeFormEditTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeRecipeRepository()
    private val catalog = FakeCatalogRepository()
    private val tags = FakeTagRepository()

    private val produce = category(1, "Produce")
    private val pantry = category(2, "Pantry")
    private val greenOnion = ingredient(1, "Green onion", produce)
    private val redOnion = ingredient(2, "Red onion", produce)
    private val garlic = ingredient(3, "Garlic", produce)
    private val chicken = ingredient(4, "Chicken thigh", pantry).copy(protein = Protein.CHICKEN)
    private val beef = ingredient(5, "Ground beef", pantry).copy(protein = Protein.BEEF)
    private val broccoli = ingredient(6, "Broccoli", produce)

    private val italian = Cuisine(1, "Italian", isSeeded = true)

    private val recipeId = 7L

    /** Saved: "scallions" linked to Red onion, though the catalog would suggest Green onion for it. */
    private val saved = RecipeDraft(
        name = "Roast chicken",
        type = RecipeType.MAIN,
        servings = 4,
        prepMinutes = 15,
        cookMinutes = 60,
        photoPath = "photos/roast.jpg",
        leftoversKeepDays = 4,
        freezesWell = true,
        lines = listOf(
            IngredientLineDraft("2 scallions, sliced", redOnion.id, 2.0, null, "sliced", id = 71),
            IngredientLineDraft("3 cloves garlic", garlic.id, 3.0, "cloves", id = 72),
            IngredientLineDraft("1 kg chicken thigh", chicken.id, 1.0, "kg", id = 73),
        ),
        steps = listOf("Season.", "Roast."),
        mainProtein = Protein.CHICKEN,
    )

    private fun viewModel(id: Long? = recipeId) = RecipeFormViewModel(
        SavedStateHandle(if (id == null) emptyMap() else mapOf("recipeId" to id)),
        repository,
        catalog,
        tags,
        FakeRecipePhotos(),
    )

    private fun detail(ingredient: Ingredient) =
        IngredientDetail(ingredient = ingredient, category = produce, aliases = emptyList(), units = emptyList())

    /** The catalog, with [draft] saved as [recipeId] (with Italian and "weeknight"), and a form editing it. */
    private fun TestScope.editing(draft: RecipeDraft = saved): RecipeFormViewModel {
        val all = listOf(greenOnion, redOnion, garlic, chicken, beef, broccoli)
        catalog.catalog.value = listOf(CategoryWithIngredients(produce, all))
        catalog.aliases.value = mapOf(greenOnion.id to listOf("scallion"))
        catalog.details.value = all.associate { it.id to detail(it) }
        tags.cuisines.tryEmit(listOf(italian))
        repository.drafts[recipeId] = draft
        tags.recipeCuisines[recipeId] = listOf(italian)
        tags.recipeTags[recipeId] = listOf(Tag(1, "weeknight"))
        val vm = viewModel()
        advanceUntilIdle()
        return vm
    }

    private fun RecipeFormViewModel.lines() = uiState.form.lines

    // ---- Loading ---------------------------------------------------------------------------------

    @Test
    fun `opens filled with the saved recipe, unchanged`() = runTest {
        val vm = editing()

        val state = vm.uiState
        assertTrue(state.isEdit)
        assertFalse(state.isLoading)
        assertFalse(state.isDirty)
        val form = state.form
        assertEquals("Roast chicken", form.name)
        assertEquals(RecipeType.MAIN, form.type)
        assertEquals(listOf("4", "15", "60", "4"), listOf(form.servings, form.prepMinutes, form.cookMinutes, form.leftoversKeepDays))
        assertTrue(form.freezesWell)
        assertEquals(listOf("2 scallions, sliced", "3 cloves garlic", "1 kg chicken thigh"), form.lines.map { it.text })
        assertEquals(listOf(71L, 72L, 73L), form.lines.map { it.savedLineId })
        assertEquals(listOf("Season.", "Roast."), form.steps.map { it.text })
        assertEquals(listOf("Italian"), form.cuisines)
        assertEquals(listOf("weeknight"), form.tags)
        assertEquals("photos/roast.jpg", form.photoPath)
        assertEquals(Protein.CHICKEN, form.mainProtein)
    }

    @Test
    fun `saved links are kept, not replaced by a suggestion`() = runTest {
        val vm = editing()

        val row = vm.lines().first()
        assertEquals(LineLink(redOnion.id, "Red onion"), row.link)
        assertEquals(redOnion.id, row.suggestedId)
        assertFalse(row.userPicked)
        assertEquals(listOf(redOnion.id, garlic.id, chicken.id), vm.lines().map { it.link?.ingredientId })
    }

    @Test
    fun `editing a line's amount keeps its link, and changing its ingredient asks again on the same line`() = runTest {
        val vm = editing()
        val id = vm.lines().first().id

        vm.onLineChange(id, "3 scallions, sliced")
        advanceUntilIdle()
        assertEquals(redOnion.id, vm.lines().first().link?.ingredientId)

        vm.onLineChange(id, "1 green onion")
        advanceUntilIdle()
        val row = vm.lines().first()
        assertEquals(greenOnion.id, row.link?.ingredientId)
        assertEquals(71L, row.savedLineId)
    }

    @Test
    fun `a saved optional line shows the optional marker`() = runTest {
        val vm = editing(saved.copy(lines = listOf(IngredientLineDraft("3 cloves garlic", garlic.id, 3.0, "cloves", optional = true, id = 72))))

        val row = vm.lines().single()
        assertEquals(true, row.parsed?.optional)
        assertEquals(garlic.id, row.link?.ingredientId)
        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `a line whose ingredient no longer exists loads unlinked and gets a suggestion`() = runTest {
        val vm = editing(saved.copy(lines = listOf(IngredientLineDraft("2 scallions", 99, 2.0, id = 71))))

        assertEquals(greenOnion.id, vm.lines().single().link?.ingredientId)
        assertEquals(71L, vm.lines().single().savedLineId)
    }

    @Test
    fun `the saved main protein is the user's pick, not overwritten by the suggestion`() = runTest {
        val vm = editing(saved.copy(lines = listOf(IngredientLineDraft("500 g ground beef", beef.id, 500.0, "g", id = 71))))

        assertEquals(Protein.BEEF, vm.uiState.suggestedProtein)
        assertEquals(Protein.CHICKEN, vm.uiState.mainProtein)
        assertFalse(vm.uiState.followsSuggestion)
    }

    @Test
    fun `a recipe without a main protein follows the suggestion, and a rub loads its suits`() = runTest {
        val vm = editing(saved.copy(mainProtein = null))
        assertTrue(vm.uiState.followsSuggestion)
        assertEquals(Protein.CHICKEN, vm.uiState.mainProtein)

        val rub = editing(saved.copy(type = RecipeType.SPICE_RUB, mainProtein = null, leftoversKeepDays = null, suits = setOf(Protein.PORK)))
        assertEquals(setOf(Protein.PORK), rub.uiState.form.suits)
        assertEquals("3", rub.uiState.form.leftoversKeepDays)
    }

    @Test
    fun `changes make the form dirty, and changing back makes it clean`() = runTest {
        val vm = editing()

        vm.onNameChange("Roast chicken!")
        assertTrue(vm.uiState.isDirty)
        vm.onNameChange("Roast chicken")
        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `a recipe that doesn't exist closes the form`() = runTest {
        val vm = viewModel(42)
        advanceUntilIdle()

        assertTrue(vm.uiState.recipeGone)
        assertFalse(vm.uiState.canAct)
    }

    // ---- Saving ----------------------------------------------------------------------------------

    @Test
    fun `Save updates the recipe, keeping line ids, then its cuisines and tags`() = runTest {
        val vm = editing()
        vm.onLineChange(vm.lines()[1].id, "4 cloves garlic")
        vm.onRemoveLine(vm.lines()[2].id)
        vm.onAddLine()
        vm.onLineChange(vm.lines().last().id, "1 head broccoli")
        advanceUntilIdle()

        vm.save()
        advanceUntilIdle()

        assertTrue(repository.createdDrafts.isEmpty())
        val (id, draft) = repository.updatedDrafts.single()
        assertEquals(recipeId, id)
        assertEquals(listOf(71L, 72L, null), draft.lines.map { it.id })
        assertEquals(listOf(redOnion.id, garlic.id, broccoli.id), draft.lines.map { it.ingredientId })
        assertEquals(Protein.CHICKEN, draft.mainProtein)
        assertEquals("photos/roast.jpg", draft.photoPath)
        assertEquals(
            listOf("addCuisine(Italian)", "setRecipeCuisines($recipeId, [1])", "setRecipeTags($recipeId, [weeknight])"),
            tags.calls,
        )
        assertEquals(recipeId, vm.uiState.savedId)
    }

    @Test
    fun `a recipe deleted before Save closes the form without writing tags`() = runTest {
        val vm = editing()
        repository.nextUpdateResult = { null }

        vm.save()
        advanceUntilIdle()

        assertTrue(vm.uiState.recipeGone)
        assertNull(vm.uiState.savedId)
        assertTrue(tags.calls.none { it.startsWith("set") })
    }

    @Test
    fun `Save learns an alias only for a line picked to a different ingredient`() = runTest {
        val vm = editing()
        val (scallions, garlicRow, chickenRow) = vm.lines().map { it.id }
        // Amount edited: nothing to learn.
        vm.onLineChange(garlicRow, "4 cloves garlic")
        // The saved ingredient picked again: nothing to learn.
        vm.onOpenPicker(chickenRow)
        vm.onPickerQueryChange("chicken")
        advanceUntilIdle()
        vm.onPick(chicken.id)
        // A different ingredient picked: learned.
        vm.onOpenPicker(scallions)
        vm.onPickerQueryChange("green")
        advanceUntilIdle()
        vm.onPick(greenOnion.id)

        vm.save()
        advanceUntilIdle()

        assertEquals(listOf(greenOnion.id to "scallions"), catalog.learned)
    }

    @Test
    fun `a saved line whose unit doesn't convert asks again, and an answer is learned on Save`() = runTest {
        val vm = editing(saved.copy(lines = listOf(IngredientLineDraft("1 cup broccoli", broccoli.id, 1.0, "cup", id = 71))))
        val prompt = vm.lines().single().unitPrompt!!
        assertEquals(UnitPrompt(broccoli.id, "Broccoli", "cup", BaseUnit.GRAM), prompt)

        vm.onUnitAnswerChange(prompt.key, "90")
        vm.save()
        advanceUntilIdle()

        assertEquals(1, catalog.learnedUnits.size)
        assertTrue(catalog.learned.isEmpty())
    }

    // ---- Duplicate -------------------------------------------------------------------------------

    @Test
    fun `Duplicate copies the recipe and opens the copy`() = runTest {
        val vm = editing()
        repository.nextDuplicate = { 8 }

        vm.onDuplicate()
        advanceUntilIdle()

        assertEquals(listOf("duplicateRecipe($recipeId)"), repository.calls)
        assertEquals(8L, vm.uiState.duplicatedId)
        assertFalse(vm.uiState.canAct)
    }

    @Test
    fun `Duplicate with unsaved changes asks first`() = runTest {
        val vm = editing()
        repository.nextDuplicate = { 8 }
        vm.onNameChange("Roast chicken v2")

        vm.onDuplicate()
        assertEquals(RecipeFormDialog.ConfirmDuplicate, vm.uiState.dialog)
        assertTrue(repository.calls.isEmpty())

        vm.onDismissDialog()
        assertNull(vm.uiState.dialog)

        vm.onDuplicate()
        vm.onConfirmDuplicate()
        advanceUntilIdle()
        assertNull(vm.uiState.dialog)
        assertEquals(8L, vm.uiState.duplicatedId)
    }

    @Test
    fun `Duplicate of a recipe that's gone closes the form, and a failure says so`() = runTest {
        val vm = editing()
        repository.nextDuplicate = { throw SQLiteException("disk I/O error") }

        vm.onDuplicate()
        advanceUntilIdle()
        assertEquals(RecipeMenuAction.DUPLICATE, vm.menuFailures.first())
        assertFalse(vm.uiState.isBusy)
        assertNull(vm.uiState.duplicatedId)

        repository.nextDuplicate = { null }
        vm.onDuplicate()
        advanceUntilIdle()
        assertTrue(vm.uiState.recipeGone)
    }

    // ---- Delete ----------------------------------------------------------------------------------

    @Test
    fun `Delete asks to confirm, naming the saved recipe and its planned days`() = runTest {
        val vm = editing()
        val days = listOf(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 12))
        repository.plannedDays = { days }
        vm.onNameChange("Edited name")

        vm.onDelete()
        advanceUntilIdle()

        assertEquals(RecipeFormDialog.ConfirmDelete("Roast chicken", days), vm.uiState.dialog)
        assertEquals(listOf("upcomingPlannedDays($recipeId)"), repository.calls)
        assertFalse(vm.uiState.recipeGone)

        vm.onConfirmDelete()
        advanceUntilIdle()

        assertEquals(listOf("upcomingPlannedDays($recipeId)", "deleteRecipe($recipeId)"), repository.calls)
        assertNull(vm.uiState.dialog)
        assertTrue(vm.uiState.recipeGone)
    }

    @Test
    fun `cancelling Delete deletes nothing`() = runTest {
        val vm = editing()

        vm.onDelete()
        advanceUntilIdle()
        assertEquals(RecipeFormDialog.ConfirmDelete("Roast chicken", emptyList()), vm.uiState.dialog)
        vm.onDismissDialog()
        vm.onConfirmDelete()
        advanceUntilIdle()

        assertEquals(listOf("upcomingPlannedDays($recipeId)"), repository.calls)
        assertFalse(vm.uiState.recipeGone)
    }

    @Test
    fun `a recipe already gone closes the form, and a failed Delete says so and stays`() = runTest {
        val vm = editing()
        repository.nextDelete = { throw SQLiteException("disk I/O error") }
        vm.onDelete()
        advanceUntilIdle()
        vm.onConfirmDelete()
        advanceUntilIdle()
        assertEquals(RecipeMenuAction.DELETE, vm.menuFailures.first())
        assertFalse(vm.uiState.recipeGone)
        assertTrue(vm.uiState.canAct)

        repository.nextDelete = { DeleteRecipeResult.NotFound }
        vm.onDelete()
        advanceUntilIdle()
        vm.onConfirmDelete()
        advanceUntilIdle()
        assertTrue(vm.uiState.recipeGone)
    }

    @Test
    fun `New recipe has no Duplicate or Delete`() = runTest {
        val vm = viewModel(null)
        advanceUntilIdle()

        vm.onDuplicate()
        vm.onDelete()
        advanceUntilIdle()

        assertFalse(vm.uiState.isEdit)
        assertNull(vm.uiState.dialog)
        assertTrue(repository.calls.isEmpty())
    }

    private companion object {
        fun category(id: Long, name: String) = Category(
            id = id,
            name = name,
            sortOrder = id.toInt(),
            defaultTrackingMode = TrackingMode.EXACT,
            defaultBaseUnit = BaseUnit.GRAM,
            defaultLocation = Location.FRIDGE,
        )

        fun ingredient(id: Long, name: String, category: Category) = Ingredient(
            id = id,
            name = name,
            categoryId = category.id,
            trackingMode = TrackingMode.EXACT,
            baseUnit = BaseUnit.GRAM,
            usualLocation = Location.FRIDGE,
            shelfLifeSource = ShelfLifeSource.CUSTOM,
        )
    }
}
