package com.asmahood.sous.ui.recipes

import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.data.importer.ImportedRecipeEntry
import com.asmahood.sous.data.importer.ImportedRecipeStore
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.engine.importer.ImportedRecipe
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.tags.FakeTagRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The recipe form opened from an import: prefilled, lines to check, saved with its source, duplicates. */
@RunWith(SousTestRunner::class)
class RecipeFormImportTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val fakeRepository = FakeRecipeRepository()
    private val catalog = FakeCatalogRepository()
    private val fakePhotos = FakeRecipePhotos()
    private val importStore = ImportedRecipeStore()

    /** Holds the ViewModel so a test can clear it, as closing the screen does. */
    private val viewModelStore = ViewModelStore()

    private var current: RecipeFormViewModel? = null

    private val pantry = Category(
        id = 1,
        name = "Pantry",
        sortOrder = 1,
        defaultTrackingMode = TrackingMode.EXACT,
        defaultBaseUnit = BaseUnit.GRAM,
        defaultLocation = Location.PANTRY,
    )
    private val garlic = ingredient(1, "Garlic")
    private val oliveOil = ingredient(2, "Olive oil")
    private val salt = ingredient(3, "Salt")

    private val url = "https://www.bbcgoodfood.com/recipes/garlic-pasta"

    /** "garlic" is a confident match, "extra virgin olive oil" a best but unconfident one, "garlic salt" none. */
    private val recipe = ImportedRecipe(
        name = "Garlic pasta",
        servings = 4,
        prepMinutes = 10,
        cookMinutes = 20,
        totalMinutes = 30,
        ingredientLines = listOf("2 cloves garlic, minced", "2 tbsp extra virgin olive oil", " ", "1 tsp garlic salt"),
        steps = listOf("Boil the pasta.", "", "Fry the\ngarlic."),
        imageUrl = "https://example.com/pasta.jpg",
        sourceUrl = url,
    )

    @Before
    fun setUp() {
        catalog.catalog.value = listOf(CategoryWithIngredients(pantry, listOf(garlic, oliveOil, salt)))
    }

    private fun ingredient(id: Long, name: String) = Ingredient(
        id = id,
        name = name,
        categoryId = 1,
        trackingMode = TrackingMode.EXACT,
        baseUnit = BaseUnit.GRAM,
        usualLocation = Location.PANTRY,
        shelfLifeSource = ShelfLifeSource.CUSTOM,
    )

    /** Opens the form for [token], which [vm] is from then on. */
    private fun open(token: String) {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = RecipeFormViewModel(
                SavedStateHandle(mapOf("importToken" to token)),
                fakeRepository,
                catalog,
                FakeTagRepository(),
                fakePhotos,
                importStore,
            ) as T
        }
        current = ViewModelProvider(viewModelStore, factory)[RecipeFormViewModel::class.java]
    }

    private fun import(imported: ImportedRecipe = recipe, photo: String? = "photos/imported.jpg") =
        open(importStore.put(imported, photo))

    /** The open form's ViewModel, once the work queued so far has run (no virtual time passes). */
    private val vm: RecipeFormViewModel get() = checkNotNull(current) { "No form open" }.also { settle() }

    private val repository get() = settle().let { fakeRepository }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private val lines get() = vm.uiState.form.lines

    private fun RecipeFormViewModel.confirmAll() = uiState.form.lines.filter { it.needsConfirm }.forEach { row ->
        if (row.link != null) onConfirmLine(row.id) else {
            onOpenPicker(row.id)
            settle()
            onPick(salt.id)
        }
    }

    @Test
    fun `the form is filled from the import`() {
        import()

        val form = vm.uiState.form
        assertEquals("Garlic pasta", form.name)
        assertEquals("4", form.servings)
        assertEquals("10", form.prepMinutes)
        assertEquals("20", form.cookMinutes)
        assertEquals(listOf("2 cloves garlic, minced", "2 tbsp extra virgin olive oil", "1 tsp garlic salt"), form.lines.map { it.text })
        assertEquals(listOf("Boil the pasta.", "Fry the garlic."), form.steps.map { it.text })
        assertEquals("photos/imported.jpg", form.photoPath)
        assertEquals("bbcgoodfood.com", vm.uiState.importedFrom)
        assertTrue(vm.uiState.isDirty)
    }

    @Test
    fun `the lines are matched straight away, without the typing pause`() {
        import()

        // No virtual time has passed: runCurrent only.
        assertEquals(listOf(garlic.id, oliveOil.id, null), lines.map { it.link?.ingredientId })
    }

    @Test
    fun `only unconfident and unmatched lines need a check`() {
        import()

        assertEquals(listOf(false, true, true), lines.map { it.needsConfirm })
    }

    @Test
    fun `a total time without a cook time fills the cook time less the prep`() {
        assertEquals(20, RecipeFormViewModel.importedCookMinutes(prep = 10, cook = null, total = 30))
        assertEquals(30, RecipeFormViewModel.importedCookMinutes(prep = null, cook = null, total = 30))
        assertEquals(25, RecipeFormViewModel.importedCookMinutes(prep = 10, cook = 25, total = 30))
        assertNull(RecipeFormViewModel.importedCookMinutes(prep = 30, cook = null, total = 30))
        assertNull(RecipeFormViewModel.importedCookMinutes(prep = 10, cook = null, total = null))
    }

    @Test
    fun `the host drops www and a bad url has none`() {
        assertEquals("bbcgoodfood.com", RecipeFormViewModel.hostOf("https://www.bbcgoodfood.com/x"))
        assertEquals("seriouseats.com", RecipeFormViewModel.hostOf("https://seriouseats.com"))
        assertNull(RecipeFormViewModel.hostOf("not a url"))
    }

    @Test
    fun `Save with lines to check saves nothing and highlights them`() {
        import()

        vm.save()

        assertTrue(repository.createdDrafts.isEmpty())
        assertEquals(listOf(1, 2), vm.uiState.unconfirmedLines)
        assertEquals(lines[1].id, vm.uiState.scrollToLineId)
        assertTrue(repository.sourceUrlLookups.isEmpty())
    }

    @Test
    fun `Looks right clears the check and its highlight`() {
        import()
        vm.save()

        vm.onConfirmLine(lines[1].id)

        assertFalse(lines[1].needsConfirm)
        assertEquals(oliveOil.id, lines[1].link?.ingredientId)
        assertEquals(listOf(2), vm.uiState.unconfirmedLines)
    }

    @Test
    fun `picking an ingredient clears the check`() {
        import()
        vm.save()

        vm.onOpenPicker(lines[2].id)
        vm.onPick(salt.id)

        assertFalse(lines[2].needsConfirm)
        assertEquals(salt.id, lines[2].link?.ingredientId)
        assertEquals(listOf(1), vm.uiState.unconfirmedLines)
    }

    @Test
    fun `typing another ingredient clears the check`() {
        import()

        vm.onLineChange(lines[1].id, "2 tbsp salt")

        assertFalse(lines[1].needsConfirm)
    }

    @Test
    fun `removing a row shifts the highlights after it`() {
        import()
        vm.save()

        vm.onRemoveLine(lines[1].id)

        assertEquals(listOf(1), vm.uiState.unconfirmedLines)
    }

    @Test
    fun `the import saves with its page as the source`() {
        import()
        vm.confirmAll()

        vm.save()

        val draft = repository.createdDrafts.single()
        assertEquals(RecipeSource.URL, draft.source)
        assertEquals(url, draft.sourceUrl)
        assertEquals("photos/imported.jpg", draft.photoPath)
        assertEquals(listOf(garlic.id, oliveOil.id, salt.id), draft.lines.map { it.ingredientId })
        assertEquals(listOf(url), repository.sourceUrlLookups)
        assertEquals(1L, vm.uiState.savedId)
    }

    @Test
    fun `a pasted recipe without a link saves as manual without a duplicate check`() {
        import(recipe.copy(sourceUrl = ""), photo = null)
        vm.confirmAll()

        vm.save()

        val draft = repository.createdDrafts.single()
        assertEquals(RecipeSource.MANUAL, draft.source)
        assertNull(draft.sourceUrl)
        assertNull(vm.uiState.importedFrom)
        assertTrue(repository.sourceUrlLookups.isEmpty())
    }

    @Test
    fun `a rub drafted by AI opens as a spice rub with what it suits and its cuisine, and saves as AI`() {
        val rub = recipe.copy(name = "Smoky rub", servings = 4, prepMinutes = null, cookMinutes = null, totalMinutes = null, imageUrl = null, sourceUrl = "")
        open(
            importStore.put(
                ImportedRecipeEntry(rub, photoPath = null, type = RecipeType.SPICE_RUB, suits = setOf(Protein.PORK), cuisine = "Korean", source = RecipeSource.AI),
            ),
        )

        val form = vm.uiState.form
        assertEquals(RecipeType.SPICE_RUB, form.type)
        assertEquals(setOf(Protein.PORK), form.suits)
        assertEquals(listOf("Korean"), form.cuisines)
        assertNull(vm.uiState.importedFrom)
        vm.confirmAll()

        vm.save()

        val draft = repository.createdDrafts.single()
        assertEquals(RecipeSource.AI, draft.source)
        assertEquals(RecipeType.SPICE_RUB, draft.type)
        assertEquals(setOf(Protein.PORK), draft.suits)
        assertNull(draft.sourceUrl)
        assertTrue(repository.sourceUrlLookups.isEmpty())
    }

    @Test
    fun `a new recipe idea from AI opens as a main with its time and cuisine, lines flagged until confirmed, and saves as AI`() {
        val idea = recipe.copy(name = "Smoky beans", servings = 4, prepMinutes = null, cookMinutes = null, totalMinutes = 35, imageUrl = null, sourceUrl = "")
        open(importStore.put(ImportedRecipeEntry(idea, photoPath = null, type = RecipeType.MAIN, cuisine = "Mexican", source = RecipeSource.AI)))

        val form = vm.uiState.form
        assertEquals(RecipeType.MAIN, form.type)
        assertEquals("4", form.servings)
        assertEquals("35", form.cookMinutes)
        assertEquals(listOf("Mexican"), form.cuisines)
        // The #319 path: a line without a confident match stays flagged until confirmed.
        assertTrue(form.lines.any { it.needsConfirm })
        assertNull(vm.uiState.importedFrom)
        vm.confirmAll()

        vm.save()

        val draft = repository.createdDrafts.single()
        assertEquals(RecipeSource.AI, draft.source)
        assertEquals(RecipeType.MAIN, draft.type)
        assertNull(draft.sourceUrl)
    }

    @Test
    fun `a saved recipe from the same page asks before saving`() {
        val existing = RecipeSummary(9, "Garlic pasta", RecipeType.MAIN)
        fakeRepository.nextSourceUrlMatch = { existing }
        import()
        vm.confirmAll()

        vm.save()

        assertEquals(existing, vm.uiState.duplicateOf)
        assertTrue(repository.createdDrafts.isEmpty())
        assertFalse(vm.uiState.isSaving)
    }

    @Test
    fun `Save anyway saves the duplicate without asking again`() {
        fakeRepository.nextSourceUrlMatch = { RecipeSummary(9, "Garlic pasta", RecipeType.MAIN) }
        import()
        vm.confirmAll()
        vm.save()

        vm.onSaveAnyway()

        assertNull(vm.uiState.duplicateOf)
        assertEquals(1, repository.createdDrafts.size)
        assertEquals(1, repository.sourceUrlLookups.size)
    }

    @Test
    fun `Cancel on the duplicate question saves nothing`() {
        fakeRepository.nextSourceUrlMatch = { RecipeSummary(9, "Garlic pasta", RecipeType.MAIN) }
        import()
        vm.confirmAll()
        vm.save()

        vm.onDismissDuplicate()

        assertNull(vm.uiState.duplicateOf)
        assertTrue(repository.createdDrafts.isEmpty())
    }

    @Test
    fun `a failed duplicate lookup doesn't stop the save`() {
        fakeRepository.nextSourceUrlMatch = { throw SQLiteException("disk") }
        import()
        vm.confirmAll()

        vm.save()

        assertEquals(1, repository.createdDrafts.size)
    }

    @Test
    fun `an unknown token says the import expired and can't be saved`() {
        open("gone")

        assertTrue(vm.uiState.importExpired)
        assertFalse(vm.uiState.canAct)
        assertTrue(vm.uiState.form.lines.isEmpty())
    }

    @Test
    fun `closing the form unsaved deletes the imported photo`() {
        import()
        settle()

        viewModelStore.clear()
        settle()

        assertEquals(listOf("photos/imported.jpg"), fakePhotos.deleted)
    }
}
