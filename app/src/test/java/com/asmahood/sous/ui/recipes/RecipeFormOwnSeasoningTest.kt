package com.asmahood.sous.ui.recipes

import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.data.importer.ImportedRecipeEntry
import com.asmahood.sous.data.importer.ImportedRecipeStore
import com.asmahood.sous.data.recipe.RecipeDraft
import com.asmahood.sous.engine.importer.ImportedComponent
import com.asmahood.sous.engine.importer.ImportedRecipe
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.navigation.RecipeForm
import com.asmahood.sous.ui.tags.FakeTagRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * An import's own rub, marinade or sauce (#391): it sets the dish's Seasoning and shows as Comes
 * with; Save offers to save it as its own recipe (then links it and saves the dish) or to keep its
 * lines in the dish.
 */
@RunWith(SousTestRunner::class)
class RecipeFormOwnSeasoningTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeRecipeRepository()
    private val catalog = FakeCatalogRepository()
    private val store = ImportedRecipeStore()

    private var current: RecipeFormViewModel? = null

    private val ingredients = listOf("Chicken thighs", "Onion", "Yoghurt", "Garam masala", "Maple syrup").mapIndexed { index, name ->
        Ingredient(
            id = index + 1L,
            name = name,
            categoryId = 1,
            trackingMode = TrackingMode.EXACT,
            baseUnit = BaseUnit.GRAM,
            usualLocation = Location.PANTRY,
            shelfLifeSource = ShelfLifeSource.CUSTOM,
        )
    }

    private val marinade = ImportedComponent(
        type = RecipeType.MARINADE,
        name = "Tandoori chicken marinade",
        ingredientLines = listOf("200 g yoghurt", "2 tbsp garam masala"),
        steps = listOf("Mix the marinade."),
    )

    private val url = "https://www.recipetineats.com/tandoori-chicken/"

    private val recipe = ImportedRecipe(
        name = "Tandoori chicken",
        servings = 4,
        prepMinutes = null,
        cookMinutes = null,
        totalMinutes = null,
        ingredientLines = listOf("1 kg chicken thighs", "1 onion"),
        steps = listOf("Roast the chicken."),
        imageUrl = null,
        sourceUrl = url,
        component = marinade,
    )

    @Before
    fun setUp() {
        catalog.catalog.value = listOf(
            CategoryWithIngredients(
                Category(1, "Pantry", 1, TrackingMode.EXACT, BaseUnit.GRAM, Location.PANTRY),
                ingredients,
            ),
        )
    }

    private fun open(entry: ImportedRecipeEntry, route: RecipeForm = RecipeForm()) {
        val args = buildMap<String, Any> {
            put("importToken", store.put(entry))
            route.newType?.let { put("newType", it) }
            route.suits?.let { put("suits", it) }
        }
        current = RecipeFormViewModel(SavedStateHandle(args), repository, catalog, FakeTagRepository(), FakeRecipePhotos(), store)
    }

    private fun import(imported: ImportedRecipe = recipe, type: RecipeType? = null, source: RecipeSource? = null) =
        open(ImportedRecipeEntry(imported, photoPath = null, type = type, source = source))

    private val vm: RecipeFormViewModel get() = checkNotNull(current) { "No form open" }.also { settle() }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    /** Every line still to check confirmed as matched, so Save gets past them. */
    private fun RecipeFormViewModel.confirmAll() = uiState.form.lines.filter { it.needsConfirm }.forEach { row ->
        onConfirmLine(row.id)
    }

    @Test
    fun `the dish opens Marinated, without the marinade's lines, coming with it`() {
        import()

        assertEquals(listOf("1 kg chicken thighs", "1 onion"), vm.uiState.form.lines.map { it.text })
        assertEquals(Seasoning.MARINATED, vm.uiState.form.seasoning)
        assertEquals(marinade, vm.uiState.pendingOwnSeasoning)
        assertNull(vm.uiState.comesWith)
    }

    @Test
    fun `Save offers the marinade first and saves nothing`() {
        import()
        vm.confirmAll()

        vm.save()

        assertTrue(vm.uiState.ownSeasoningOffer)
        assertTrue(repository.createdDrafts.isEmpty())
        assertNull(vm.uiState.savedId)
    }

    @Test
    fun `Save marinade opens it filled from the import, then links it and saves the dish`() = runTest(mainDispatcherRule.dispatcher) {
        import()
        vm.onMainProteinChange(Protein.CHICKEN)
        vm.confirmAll()
        vm.save()

        vm.onSaveOwnSeasoning()

        val form = vm.ownSeasoningForms.first()
        assertEquals(RecipeType.MARINADE, form.type)
        assertEquals(Protein.CHICKEN, form.protein)
        assertFalse(vm.uiState.ownSeasoningOffer)
        assertTrue(repository.createdDrafts.isEmpty())

        // The marinade form, as the screen opens it.
        val dish = current
        open(store.take(form.token)!!, RecipeForm.newSeasoning(form.type, form.protein))
        val own = vm.uiState
        assertEquals("Tandoori chicken marinade", own.form.name)
        assertEquals("4", own.form.servings)
        assertEquals(RecipeType.MARINADE, own.form.type)
        assertEquals(listOf("200 g yoghurt", "2 tbsp garam masala"), own.form.lines.map { it.text })
        assertEquals(listOf("Mix the marinade."), own.form.steps.map { it.text })
        assertEquals(setOf(Protein.CHICKEN), own.form.suits)
        assertNull(own.ownSeasoning)
        current = dish

        // It saved as recipe 9 and came back.
        repository.drafts[SAVED_MARINADE] = RecipeDraft(name = "Tandoori chicken marinade", type = RecipeType.MARINADE)
        vm.onNewSeasoning(SAVED_MARINADE)
        settle()

        val saved = repository.createdDrafts.single()
        assertEquals(SAVED_MARINADE, saved.defaultSeasoningId)
        assertEquals(Seasoning.MARINATED, saved.seasoning)
        assertEquals(RecipeSource.URL, saved.source)
        assertEquals(1L, vm.uiState.savedId)
    }

    @Test
    fun `the marinade's entry has no page, so it is never a duplicate, and keeps the dish's source`() = runTest(mainDispatcherRule.dispatcher) {
        import(source = RecipeSource.AI)
        vm.confirmAll()
        vm.save()
        vm.onSaveOwnSeasoning()

        val entry = store.take(vm.ownSeasoningForms.first().token)!!
        assertEquals("", entry.recipe.sourceUrl)
        assertEquals(RecipeSource.AI, entry.source)
        assertTrue(entry.suits.isEmpty())
    }

    @Test
    fun `Keep in this recipe puts its lines back to check and links nothing`() {
        import()
        vm.confirmAll()
        vm.save()

        vm.onKeepOwnSeasoning()

        assertEquals(
            listOf("1 kg chicken thighs", "1 onion", "200 g yoghurt", "2 tbsp garam masala"),
            vm.uiState.form.lines.map { it.text },
        )
        // Matched like the dish's own lines.
        assertEquals(listOf(1L, 2L, 3L, 4L), vm.uiState.form.lines.map { it.link?.ingredientId })
        assertNull(vm.uiState.ownSeasoning)
        assertFalse(vm.uiState.ownSeasoningOffer)

        vm.confirmAll()
        vm.save()
        settle()
        assertNull(repository.createdDrafts.single().defaultSeasoningId)
    }

    @Test
    fun `picking another Comes with or None skips the offer, and it can be picked again`() {
        import()
        vm.confirmAll()

        vm.onComesWithChange(null)
        assertNull(vm.uiState.pendingOwnSeasoning)
        vm.onComesWithOwn()
        assertEquals(marinade, vm.uiState.pendingOwnSeasoning)
        vm.onComesWithChange(null)

        vm.save()
        assertFalse(vm.uiState.ownSeasoningOffer)
        assertEquals(1, repository.createdDrafts.size)
    }

    @Test
    fun `changing the Seasoning to another kind skips the offer`() {
        import()
        vm.onSeasoningChange(Seasoning.SAUCED)
        assertNull(vm.uiState.pendingOwnSeasoning)
    }

    @Test
    fun `a glaze on a page makes the dish a side, but on a main from AI it stays among the lines`() {
        val glaze = marinade.copy(type = RecipeType.GLAZE, name = "Maple glaze", ingredientLines = listOf("2 tbsp maple syrup"))
        import(recipe.copy(component = glaze))
        assertEquals(RecipeType.SIDE, vm.uiState.form.type)
        assertEquals(Seasoning.GLAZED, vm.uiState.form.seasoning)
        assertEquals(glaze, vm.uiState.pendingOwnSeasoning)

        import(recipe.copy(component = glaze), type = RecipeType.MAIN)
        assertEquals(RecipeType.MAIN, vm.uiState.form.type)
        assertEquals(Seasoning.NONE, vm.uiState.form.seasoning)
        assertEquals(listOf("1 kg chicken thighs", "1 onion", "2 tbsp maple syrup"), vm.uiState.form.lines.map { it.text })
        assertNull(vm.uiState.ownSeasoning)
    }

    @Test
    fun `a spice rub makes a side Seasoned and AI's marinate hours fill the dish's`() {
        import(recipe.copy(component = marinade.copy(type = RecipeType.SPICE_RUB)), type = RecipeType.SIDE)
        assertEquals(Seasoning.SEASONED, vm.uiState.form.seasoning)

        import(recipe.copy(component = marinade.copy(marinateHours = 2.0)), type = RecipeType.MAIN)
        assertEquals("2", vm.uiState.form.marinateMinHours)
    }

    private companion object {
        const val SAVED_MARINADE = 9L
    }
}
