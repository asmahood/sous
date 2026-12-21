package com.asmahood.sous.ui.recipes

import app.cash.turbine.test
import com.asmahood.sous.R
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.AiProvider
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiWaitHint
import com.asmahood.sous.ai.FakeAiProvider
import com.asmahood.sous.ai.RubRequest
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.data.importer.ImportedRecipeStore
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import com.asmahood.sous.ui.tags.FakeTagRepository
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import com.asmahood.sous.ui.today.ingredient
import com.asmahood.sous.ui.today.kitchenState
import com.asmahood.sous.ui.today.recipe
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Suggest a rub sheet (#51 AC1-AC4): setup, asking, ideas or what went wrong, and Save to the form. */
@RunWith(SousJUnitRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SuggestRubViewModelTest {

    @get:Rule val main = MainDispatcherRule()

    private val provider = FakeAiProvider(name = "Gemini Nano")
    private val kitchen = FakeKitchenStateRepository()
    private val tags = FakeTagRepository()
    private val settings = FakeSettingsRepository(Settings(dinnerPortions = 3))
    private val store = ImportedRecipeStore()
    /** Created once Main is set (its scope reads Main when built). */
    private val viewModel by lazy {
        SuggestRubViewModel(
            AiRubs(AiRouter(FakeSettingsRepository(Settings()), setOf(provider)), FakeCatalogRepository(), kitchen),
            tags,
            settings,
            store,
        )
    }

    private val chickenBase = RubBase(SeasoningKind.RUB, Protein.CHICKEN, cuisine = "Mexican", portions = 4)

    @Before
    fun setUp() {
        tags.cuisines.tryEmit(listOf(Cuisine(1, "Korean"), Cuisine(2, "Mexican")))
        val state = kitchenState(emptyList(), others = listOf(recipe(9, "Old rub", RecipeType.SPICE_RUB)))
        kitchen.state.value = state.copy(snapshot = state.snapshot.copy(ingredients = listOf(ingredient(1, "Paprika"))))
        provider.rubs = AiResult.Success(
            listOf(
                AiRecipeDraft(
                    name = "Smoky rub",
                    type = RecipeType.SPICE_RUB,
                    ingredientLines = listOf("1 tbsp paprika", "1 tsp sumac"),
                    steps = listOf(" Mix. ", ""),
                    suits = setOf(Protein.PORK, Protein.CHICKEN),
                    cuisine = "korean",
                ),
            ),
        )
    }

    @Test
    fun `opening from a base shows its protein and cuisine, with the cuisine picked`() = runTest(main.dispatcher) {
        viewModel.open(chickenBase)
        advanceUntilIdle()

        assertEquals(
            SuggestRubSheet.Setup(
                kind = SeasoningKind.RUB,
                baseProtein = Protein.CHICKEN,
                baseCuisine = "Mexican",
                pickProtein = false,
                protein = null,
                cuisines = listOf("Korean", "Mexican"),
                cuisine = "Mexican",
            ),
            viewModel.sheet.value,
        )
        assertTrue(provider.requests.isEmpty())
    }

    @Test
    fun `from the library a protein and cuisine are picked, and amounts are for the household`() = runTest(main.dispatcher) {
        viewModel.open(RubBase(SeasoningKind.MARINADE, fromLibrary = true))
        advanceUntilIdle()
        val setup = viewModel.sheet.value as SuggestRubSheet.Setup
        assertTrue(setup.pickProtein)
        assertNull(setup.cuisine)

        viewModel.onProteinChange(Protein.BEEF)
        viewModel.onCuisineChange("Korean")
        viewModel.onSuggest()
        advanceUntilIdle()

        val request = provider.requests.single() as RubRequest
        assertEquals(Protein.BEEF, request.protein)
        assertEquals("Korean", request.chosenCuisine)
        assertNull(request.baseCuisine)
        assertEquals(3, request.portions)
        assertEquals(RecipeType.MARINADE, request.type)
    }

    @Test
    fun `when on-device falls back to the cloud, the sheet names the cloud model and its wait, then a retry`() = runTest(main.dispatcher) {
        provider.rubs = AiResult.Failed(AiFailure.Busy)
        val cloud = FakeAiProvider(name = "Gemini", kind = AiProvider.Kind.CLOUD)
        cloud.gate = CompletableDeferred()
        cloud.retryAfter = 40.seconds
        val fallingBack = SuggestRubViewModel(
            AiRubs(AiRouter(FakeSettingsRepository(Settings()), setOf(provider, cloud)), FakeCatalogRepository(), kitchen),
            tags,
            settings,
            store,
        )
        fallingBack.open(chickenBase)
        advanceUntilIdle()
        fallingBack.onSuggest()
        runCurrent()
        assertEquals(SuggestRubSheet.Asking(SeasoningKind.RUB, "Gemini", AiWaitHint.CLOUD), fallingBack.sheet.value)

        advanceTimeBy(40.seconds)
        runCurrent()
        assertEquals(SuggestRubSheet.Asking(SeasoningKind.RUB, "Gemini", AiWaitHint.RETRYING), fallingBack.sheet.value)

        cloud.gate!!.complete(Unit)
        advanceUntilIdle()
        assertTrue(fallingBack.sheet.value !is SuggestRubSheet.Asking)
    }

    @Test
    fun `Suggest shows the request running, then the ideas with their stock status`() = runTest(main.dispatcher) {
        provider.gate = CompletableDeferred()
        viewModel.open(chickenBase)
        advanceUntilIdle()
        viewModel.onSuggest()
        runCurrent()
        assertEquals(SuggestRubSheet.Asking(SeasoningKind.RUB, "Gemini Nano", AiWaitHint.ON_DEVICE), viewModel.sheet.value)

        provider.gate!!.complete(Unit)
        advanceUntilIdle()

        val idea = (viewModel.sheet.value as SuggestRubSheet.Ideas).ideas.single()
        assertEquals("Smoky rub", idea.name)
        assertEquals(listOf(Protein.CHICKEN, Protein.PORK), idea.suits)
        assertEquals(listOf(DraftLine("1 tbsp paprika", DraftLineStatus.Missing), DraftLine("1 tsp sumac", DraftLineStatus.NotInCatalog)), idea.lines)
        assertEquals(listOf("Paprika", "sumac"), idea.missing)
        assertEquals(listOf("Mix."), idea.steps)
    }

    @Test
    fun `Cancel stops the request and goes back to the setup as picked`() = runTest(main.dispatcher) {
        provider.gate = CompletableDeferred()
        viewModel.open(chickenBase)
        advanceUntilIdle()
        viewModel.onCuisineChange("Korean")
        viewModel.onSuggest()
        advanceUntilIdle()

        viewModel.onCancel()
        advanceUntilIdle()

        assertEquals(1, provider.cancelled)
        assertEquals("Korean", (viewModel.sheet.value as SuggestRubSheet.Setup).cuisine)
    }

    @Test
    fun `nothing new, a failure and AI that can't run each say so, and Try again asks again`() = runTest(main.dispatcher) {
        viewModel.open(chickenBase)
        advanceUntilIdle()

        provider.rubs = AiResult.Success(listOf(AiRecipeDraft(name = "old rub", ingredientLines = listOf("1 tbsp paprika"))))
        viewModel.onSuggest()
        advanceUntilIdle()
        assertEquals(SuggestRubSheet.NoIdeas(SeasoningKind.RUB), viewModel.sheet.value)

        provider.rubs = AiResult.Failed(AiFailure.BadOutput)
        viewModel.onSuggest()
        advanceUntilIdle()
        assertEquals(SuggestRubSheet.Failed(SeasoningKind.RUB), viewModel.sheet.value)

        provider.availability.value = AiAvailability.NeedsDownload
        viewModel.onSuggest()
        advanceUntilIdle()
        assertEquals(SuggestRubSheet.Unavailable(SeasoningKind.RUB, R.string.ai_unavailable_needs_download), viewModel.sheet.value)
        assertEquals(2, provider.requests.size)
    }

    @Test
    fun `Save hands the idea to the recipe form as a rub from AI, and closes the sheet`() = runTest(main.dispatcher) {
        viewModel.open(chickenBase)
        advanceUntilIdle()
        viewModel.onSuggest()
        advanceUntilIdle()

        viewModel.openForm.test {
            viewModel.onSave(0)
            val entry = store.take(awaitItem())!!
            assertEquals("Smoky rub", entry.recipe.name)
            assertEquals(4, entry.recipe.servings)
            assertEquals(listOf("1 tbsp paprika", "1 tsp sumac"), entry.recipe.ingredientLines)
            assertEquals(RecipeType.SPICE_RUB, entry.type)
            assertEquals(setOf(Protein.CHICKEN, Protein.PORK), entry.suits)
            // AI's cuisine, as the catalog spells it.
            assertEquals("Korean", entry.cuisine)
            assertEquals(RecipeSource.AI, entry.source)
        }
        assertNull(viewModel.sheet.value)
    }

    @Test
    fun `an idea that suits nothing is saved as suiting the base's protein, with the cuisine picked`() = runTest(main.dispatcher) {
        provider.rubs = AiResult.Success(listOf(AiRecipeDraft(name = "Plain rub", ingredientLines = listOf("1 tbsp paprika"), cuisine = "Martian")))
        viewModel.open(chickenBase)
        advanceUntilIdle()
        viewModel.onSuggest()
        advanceUntilIdle()

        viewModel.openForm.test {
            viewModel.onSave(0)
            val entry = store.take(awaitItem())!!
            assertEquals(setOf(Protein.CHICKEN), entry.suits)
            assertEquals("Mexican", entry.cuisine)
        }
    }

    @Test
    fun `a glazed side asks for glazes and saves a glaze that suits its protein (#367)`() = runTest(main.dispatcher) {
        provider.rubs = AiResult.Success(listOf(AiRecipeDraft(name = "Honey glaze", type = RecipeType.GLAZE, ingredientLines = listOf("1 tbsp paprika"))))
        viewModel.open(RubBase(SeasoningKind.GLAZE, Protein.VEGETABLES, cuisine = "Mexican", portions = 2))
        advanceUntilIdle()
        assertEquals(SeasoningKind.GLAZE, viewModel.sheet.value?.kind)
        viewModel.onSuggest()
        advanceUntilIdle()

        assertEquals(SeasoningKind.GLAZE, (provider.requests.single() as RubRequest).kind)
        viewModel.openForm.test {
            viewModel.onSave(0)
            val entry = store.take(awaitItem())!!
            assertEquals(RecipeType.GLAZE, entry.type)
            assertEquals(setOf(Protein.VEGETABLES), entry.suits)
        }
    }

    @Test
    fun `a seasoned side's seasoning saves as a Spice rub (#364)`() = runTest(main.dispatcher) {
        viewModel.open(RubBase(SeasoningKind.SEASONING, Protein.VEGETABLES, portions = 2))
        advanceUntilIdle()
        viewModel.onSuggest()
        advanceUntilIdle()

        assertEquals(SeasoningKind.SEASONING, (provider.requests.single() as RubRequest).kind)
        viewModel.openForm.test {
            viewModel.onSave(0)
            assertEquals(RecipeType.SPICE_RUB, store.take(awaitItem())!!.type)
        }
    }

    @Test
    fun `the entry points show while AI can suggest rubs`() = runTest(main.dispatcher) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.available.collect() }
        advanceUntilIdle()
        assertTrue(viewModel.available.value)

        provider.availability.value = AiAvailability.NeedsDownload
        advanceUntilIdle()
        assertEquals(false, viewModel.available.value)
    }
}
