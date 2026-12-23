package com.asmahood.sous.ui.recipes

import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.importer.ImportedRecipeStore
import com.asmahood.sous.data.recipe.RecipeDraft
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.navigation.RecipeForm
import com.asmahood.sous.ui.tags.FakeTagRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The recipe form's Comes with (#388): its choices, keeping it the right type, and Comes with › New. */
@RunWith(SousTestRunner::class)
class RecipeFormComesWithTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeRecipeRepository()

    private var current: RecipeFormViewModel? = null

    private fun open(route: RecipeForm = RecipeForm()) {
        val args = buildMap<String, Any> {
            route.recipeId?.let { put("recipeId", it) }
            route.newType?.let { put("newType", it) }
            route.suits?.let { put("suits", it) }
        }
        current = RecipeFormViewModel(
            SavedStateHandle(args), repository, FakeCatalogRepository(), FakeTagRepository(), FakeRecipePhotos(), ImportedRecipeStore(),
        )
    }

    /** The open form, once the work queued so far has run. */
    private val vm: RecipeFormViewModel get() = checkNotNull(current) { "No form open" }.also { settle() }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    @Before
    fun setUp() {
        repository.summaries.tryEmit(
            listOf(
                RecipeSummary(TANDOORI, "Tandoori marinade", RecipeType.MARINADE),
                RecipeSummary(BEEF_MARINADE, "Beef marinade", RecipeType.MARINADE),
                RecipeSummary(HONEY_GARLIC, "Honey garlic sauce", RecipeType.SAUCE),
                RecipeSummary(PAPRIKA, "Paprika rub", RecipeType.SPICE_RUB),
                RecipeSummary(TRIAL, "AI citrus marinade", RecipeType.MARINADE),
                RecipeSummary(ROAST, "Roast chicken", RecipeType.MAIN),
            ).sortedBy { it.name.lowercase() },
        )
        repository.suits.value = mapOf(TANDOORI to setOf(Protein.CHICKEN), BEEF_MARINADE to setOf(Protein.BEEF))
        repository.notInLibrary.value = setOf(TRIAL)
    }

    @Test
    fun `an unseasoned dish has no Comes with`() {
        open()
        assertNull(vm.uiState.comesWithType)
        assertTrue(vm.uiState.comesWithOptions.isEmpty())
        vm.onOpenComesWith()
        assertFalse(vm.uiState.comesWithSheetOpen)
    }

    @Test
    fun `the choices are the library's recipes of the paired type, those that suit the dish first`() {
        open()
        vm.onSeasoningChange(Seasoning.MARINATED)
        vm.onMainProteinChange(Protein.CHICKEN)
        assertEquals(RecipeType.MARINADE, vm.uiState.comesWithType)
        assertEquals(listOf(TANDOORI, BEEF_MARINADE), vm.uiState.comesWithOptions.map { it.id })

        vm.onMainProteinChange(Protein.BEEF)
        assertEquals(listOf(BEEF_MARINADE, TANDOORI), vm.uiState.comesWithOptions.map { it.id })

        vm.onSeasoningChange(Seasoning.SAUCED)
        assertEquals(listOf(HONEY_GARLIC), vm.uiState.comesWithOptions.map { it.id })
    }

    @Test
    fun `a trial is listed only while the dish already comes with it`() {
        repository.drafts[DISH] = RecipeDraft(name = "Citrus chicken", seasoning = Seasoning.MARINATED, defaultSeasoningId = TRIAL)
        open(RecipeForm(recipeId = DISH))
        assertEquals("AI citrus marinade", vm.uiState.comesWith?.name)
        assertTrue(TRIAL in vm.uiState.comesWithOptions.map { it.id })

        vm.onComesWithChange(TANDOORI)
        assertFalse(TRIAL in vm.uiState.comesWithOptions.map { it.id })
    }

    @Test
    fun `picking a choice closes the sheet and saves it with the dish`() {
        open()
        vm.onSeasoningChange(Seasoning.SAUCED)
        vm.onOpenComesWith()
        assertTrue(vm.uiState.comesWithSheetOpen)

        vm.onComesWithChange(HONEY_GARLIC)
        assertFalse(vm.uiState.comesWithSheetOpen)
        assertEquals("Honey garlic sauce", vm.uiState.comesWith?.name)
        assertTrue(vm.uiState.isDirty)
        assertEquals(HONEY_GARLIC, vm.uiState.form.toDraft(Protein.NONE).defaultSeasoningId)

        vm.onComesWithChange(null)
        assertNull(vm.uiState.comesWith)
        assertNull(vm.uiState.form.toDraft(Protein.NONE).defaultSeasoningId)
    }

    @Test
    fun `changing the Seasoning drops a Comes with of the wrong type, and changing back doesn't restore it`() {
        open()
        vm.onSeasoningChange(Seasoning.MARINATED)
        vm.onComesWithChange(TANDOORI)

        vm.onSeasoningChange(Seasoning.SAUCED)
        assertNull(vm.uiState.form.defaultSeasoningId)
        vm.onSeasoningChange(Seasoning.MARINATED)
        assertNull(vm.uiState.form.defaultSeasoningId)

        vm.onComesWithChange(TANDOORI)
        vm.onSeasoningChange(Seasoning.NONE)
        assertNull(vm.uiState.form.defaultSeasoningId)
    }

    @Test
    fun `a rub stays from a Rubbed main to a Seasoned side, and a type without a Seasoning drops it`() {
        open()
        vm.onSeasoningChange(Seasoning.RUBBED)
        vm.onComesWithChange(PAPRIKA)

        vm.onTypeChange(RecipeType.SIDE)
        assertEquals(PAPRIKA, vm.uiState.form.defaultSeasoningId)
        assertEquals("Paprika rub", vm.uiState.comesWith?.name)

        vm.onTypeChange(RecipeType.MARINADE)
        assertNull(vm.uiState.form.defaultSeasoningId)
    }

    @Test
    fun `the recipe Comes with New saved is linked`() {
        open()
        vm.onSeasoningChange(Seasoning.MARINATED)
        vm.onOpenComesWith()
        vm.onNewComesWith()
        assertFalse(vm.uiState.comesWithSheetOpen)

        repository.drafts[NEW_MARINADE] = RecipeDraft(name = "Latin rub marinade", type = RecipeType.MARINADE, suits = setOf(Protein.CHICKEN))
        vm.onNewSeasoning(NEW_MARINADE)
        assertEquals(NEW_MARINADE, vm.uiState.form.defaultSeasoningId)
        // Named before the list from the database catches up.
        assertEquals("Latin rub marinade", vm.uiState.comesWith?.name)
    }

    @Test
    fun `a new recipe that no longer fits the Seasoning is only saved, not linked`() {
        open()
        vm.onSeasoningChange(Seasoning.MARINATED)
        vm.onComesWithChange(TANDOORI)
        vm.onSeasoningChange(Seasoning.SAUCED)

        repository.drafts[NEW_MARINADE] = RecipeDraft(name = "Latin rub marinade", type = RecipeType.MARINADE)
        vm.onNewSeasoning(NEW_MARINADE)
        assertNull(vm.uiState.form.defaultSeasoningId)
    }

    @Test
    fun `Comes with New opens a new recipe of that type suiting the dish's protein, untouched`() {
        open(RecipeForm.newSeasoning(RecipeType.MARINADE, Protein.CHICKEN))
        assertEquals(RecipeType.MARINADE, vm.uiState.form.type)
        assertEquals(setOf(Protein.CHICKEN), vm.uiState.form.suits)
        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `Comes with New without a protein suits nothing yet`() {
        open(RecipeForm.newSeasoning(RecipeType.SAUCE, null))
        assertEquals(RecipeType.SAUCE, vm.uiState.form.type)
        assertTrue(vm.uiState.form.suits.isEmpty())
    }

    private companion object {
        const val TANDOORI = 1L
        const val BEEF_MARINADE = 2L
        const val HONEY_GARLIC = 3L
        const val PAPRIKA = 4L
        const val TRIAL = 5L
        const val ROAST = 6L
        const val DISH = 7L
        const val NEW_MARINADE = 8L
    }
}
