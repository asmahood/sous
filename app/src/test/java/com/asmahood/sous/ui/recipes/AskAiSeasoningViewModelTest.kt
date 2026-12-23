package com.asmahood.sous.ui.recipes

import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.AiProvider
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiSeasoningOption
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.CloudAi
import com.asmahood.sous.ai.FakeAiProvider
import com.asmahood.sous.ai.SeasoningIdeasRequest
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.data.recipe.RecipeDraft
import com.asmahood.sous.data.recipe.RecipeExtras
import com.asmahood.sous.data.recipe.SaveRecipeResult
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeCuisine
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeSuits
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import com.asmahood.sous.ui.tags.FakeTagRepository
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import com.asmahood.sous.ui.today.ingredient
import com.asmahood.sous.ui.today.kitchenState
import com.asmahood.sous.ui.today.recipe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Ask AI in the seasoning picker (#390): the request, checking the answer, trials and the hours prompt. */
@RunWith(SousJUnitRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class AskAiSeasoningViewModelTest {

    @get:Rule val main = MainDispatcherRule()

    private val provider = FakeAiProvider(name = "Gemini", kind = AiProvider.Kind.CLOUD, cloud = CloudAi.GEMINI)
    private val kitchen = FakeKitchenStateRepository()
    private val recipes = FakeRecipeRepository()
    private val tags = FakeTagRepository()

    private val viewModel by lazy { viewModelWith(provider) }

    private fun viewModelWith(vararg providers: AiProvider) = AskAiSeasoningViewModel(
        AiSeasoningIdeas(
            AiRouter(FakeSettingsRepository(Settings()), providers.toSet()),
            kitchen,
            FakeCatalogRepository(),
            recipes,
            tags,
        ),
    )

    private val ask = AskAiSeasoning(baseId = 1, kind = Seasoning.MARINATED, portions = 4, mealId = 50, avoid = listOf(13))

    private fun dish(minHours: Double? = null) = recipe(1, "Chicken thighs").copy(
        mainProtein = Protein.CHICKEN,
        seasoning = Seasoning.MARINATED,
        marinateMinHours = minHours,
    )

    private fun setKitchen(base: com.asmahood.sous.engine.model.Recipe = dish()) {
        val state = kitchenState(
            emptyList(),
            others = listOf(
                base,
                recipe(10, "Yogurt marinade", RecipeType.MARINADE),
                recipe(11, "Lemon herb marinade", RecipeType.MARINADE),
                recipe(12, "Old trial", RecipeType.MARINADE).copy(libraryStatus = LibraryStatus.TRIAL),
                recipe(13, "Used one", RecipeType.MARINADE),
                recipe(14, "Smoky rub", RecipeType.SPICE_RUB),
            ),
        )
        kitchen.state.value = state.copy(
            snapshot = state.snapshot.copy(
                ingredients = listOf(ingredient(1, "Paprika"), ingredient(2, "Garlic"), ingredient(3, "Olive oil"), ingredient(4, "Lemon")),
                recipeSuits = listOf(RecipeSuits(11, Protein.CHICKEN)),
                recipeCuisines = listOf(RecipeCuisine(1, 2), RecipeCuisine(11, 1)),
            ),
        )
    }

    private fun newMarinade(name: String = "Smoky paprika marinade", lines: List<String> = listOf("2 tbsp olive oil", "1 tbsp paprika", "2 cloves garlic")) =
        AiRecipeDraft(
            name = name,
            type = RecipeType.MARINADE,
            ingredientLines = lines,
            steps = listOf(" Mix. ", ""),
            cuisine = "spanish",
        )

    @Before
    fun setUp() {
        tags.cuisines.tryEmit(listOf(Cuisine(1, "Mediterranean"), Cuisine(2, "British"), Cuisine(3, "Spanish")))
        recipes.extras.value = mapOf(1L to RecipeExtras(steps = listOf("Grill the thighs hot.", " "), suits = emptySet(), notes = emptyList()))
        recipes.nextSaveResult = { SaveRecipeResult.Saved(99) }
        recipes.drafts[1] = RecipeDraft(name = "Chicken thighs", seasoning = Seasoning.MARINATED, mainProtein = Protein.CHICKEN)
        setKitchen()
    }

    private fun chosenIds(scope: kotlinx.coroutines.test.TestScope): MutableList<Long> {
        val chosen = mutableListOf<Long>()
        scope.backgroundScope.launch(UnconfinedTestDispatcher(scope.testScheduler)) { viewModel.chosen.toList(chosen) }
        return chosen
    }

    @Test
    fun `the request carries the dish, its method, the library suiting it first, the kitchen and what to avoid`() = runTest(main.dispatcher) {
        viewModel.open(ask)
        advanceUntilIdle()

        val request = provider.requests.single() as SeasoningIdeasRequest
        assertEquals("Chicken thighs", request.dish.name)
        assertEquals(Protein.CHICKEN, request.dish.protein)
        assertEquals("British", request.dish.cuisine)
        assertEquals(SeasoningKind.MARINADE, request.dish.kind)
        assertEquals(4, request.dish.portions)
        assertEquals(listOf("Grill the thighs hot."), request.dish.method)
        assertFalse(request.dish.hasMarinateTime)
        // Marinades only, no trial, not the one used before; the one suiting chicken first; short references.
        assertEquals(listOf("L1" to "Lemon herb marinade", "L2" to "Yogurt marinade"), request.library.map { it.ref to it.name })
        assertEquals("Mediterranean", request.library.first().cuisine)
        assertEquals(listOf("Used one"), request.avoidNames)
    }

    @Test
    fun `a library option by reference chooses that recipe, unknown or used references are dropped`() = runTest(main.dispatcher) {
        val chosen = chosenIds(this)
        provider.seasonings = AiResult.Success(
            listOf(
                AiSeasoningOption.Library("L9", "Made up"),
                AiSeasoningOption.Library("Used one", "Already used"),
                AiSeasoningOption.Library("l2", " Tangy and tender. "),
                AiSeasoningOption.Library("Yogurt marinade", "Again, by name"),
            ),
        )
        viewModel.open(ask)
        advanceUntilIdle()

        val sheet = viewModel.sheet.value as AskAiSheet.Ideas
        assertEquals(listOf(SeasoningIdeaView("Yogurt marinade", "Tangy and tender.", fromLibrary = true)), sheet.ideas)

        viewModel.onUse(0)
        advanceUntilIdle()

        assertEquals(listOf(10L), chosen)
        assertNull(viewModel.sheet.value)
        assertTrue(recipes.createdDrafts.isEmpty())
    }

    @Test
    fun `a new idea is saved as a trial with its linked lines and chosen`() = runTest(main.dispatcher) {
        setKitchen(dish(minHours = 2.0))
        val chosen = chosenIds(this)
        provider.seasonings = AiResult.Success(listOf(AiSeasoningOption.New(newMarinade(), "Uses your paprika.", marinateHours = 4.0)))
        viewModel.open(ask)
        advanceUntilIdle()

        val idea = (viewModel.sheet.value as AskAiSheet.Ideas).ideas.single()
        assertFalse(idea.fromLibrary)
        assertEquals(listOf("Mix."), idea.steps)
        // The dish has a time: AI's hours are only a note.
        assertTrue(idea.dishHoursWin)

        viewModel.onUse(0)
        advanceUntilIdle()

        val draft = recipes.createdDrafts.single()
        assertEquals("Smoky paprika marinade", draft.name)
        assertEquals(RecipeType.MARINADE, draft.type)
        assertEquals(LibraryStatus.TRIAL, draft.libraryStatus)
        assertEquals(RecipeSource.AI, draft.source)
        assertEquals(4, draft.servings)
        assertEquals(setOf(Protein.CHICKEN), draft.suits)
        assertEquals(listOf("Mix."), draft.steps)
        assertEquals(listOf(3L, 1L, 2L), draft.lines.map { it.ingredientId })
        assertEquals(listOf(2.0, 1.0, 2.0), draft.lines.map { it.amount })
        assertTrue("setRecipeCuisines(99, [3])" in tags.calls)
        assertTrue(recipes.updatedDrafts.isEmpty())
        assertEquals(listOf(99L), chosen)
        assertNull(viewModel.sheet.value)
    }

    @Test
    fun `a new idea with a line Sous can't link is dropped, an unlinked optional line is left out`() = runTest(main.dispatcher) {
        provider.seasonings = AiResult.Success(
            listOf(
                AiSeasoningOption.New(newMarinade("Sumac marinade", listOf("1 tbsp paprika", "1 tsp sumac")), null),
                AiSeasoningOption.New(newMarinade("Garlic marinade", listOf("2 cloves garlic", "1 tsp sumac (optional)")), null),
            ),
        )
        viewModel.open(ask)
        advanceUntilIdle()

        val ideas = (viewModel.sheet.value as AskAiSheet.Ideas).ideas
        assertEquals(listOf("Garlic marinade"), ideas.map { it.name })
        assertEquals(listOf("2 cloves garlic"), ideas.single().lines.map { it.text })
    }

    @Test
    fun `a new idea named for a flavour it doesn't have is dropped (#407)`() = runTest(main.dispatcher) {
        provider.seasonings = AiResult.Success(
            listOf(
                // No citrus at all.
                AiSeasoningOption.New(newMarinade("Citrus Chili Chicken Marinade"), null),
                // Its only citrus is an optional line Sous can't link, so it saves without it.
                AiSeasoningOption.New(newMarinade("Citrus garlic marinade", listOf("2 cloves garlic", "1 tsp yuzu (optional)")), null),
                // Lemon is in it: citrus and lemon both hold.
                AiSeasoningOption.New(newMarinade("Citrus lemon marinade", listOf("1 lemon", "2 tbsp olive oil")), null),
                // A flavour word not on the list isn't checked.
                AiSeasoningOption.New(newMarinade("Smoky garlic marinade", listOf("2 cloves garlic", "1 tbsp paprika")), null),
            ),
        )
        viewModel.open(ask)
        advanceUntilIdle()

        val ideas = (viewModel.sheet.value as AskAiSheet.Ideas).ideas
        assertEquals(listOf("Citrus lemon marinade", "Smoky garlic marinade"), ideas.map { it.name })
    }

    @Test
    fun `a name's flavour holds with a matching line, citrus with any citrus fruit, juice or zest (#407)`() {
        val missing = { name: String, lines: List<String> -> AiSeasoningIdeas.namesMissingFlavour(name, lines) }
        assertTrue(missing("Citrus Chili Chicken Marinade", listOf("2 tbsp oil", "1 tsp chili powder", "1 tsp cumin", "2 cloves garlic", "1 tsp salt")))
        assertFalse(missing("Citrus herb marinade", listOf("Juice of 2 limes", "1 tbsp oil")))
        assertFalse(missing("Citrus marinade", listOf("1 tsp orange zest")))
        assertFalse(missing("Citrus marinade", listOf("1 tbsp yuzu juice")))
        assertFalse(missing("Citrus marinade", listOf("1/2 grapefruit, juiced")))
        assertTrue(missing("Lemon pepper rub", listOf("1 tsp lime zest", "1 tsp pepper")))
        assertTrue(missing("Honey garlic glaze", listOf("2 cloves garlic", "2 tbsp soy sauce")))
        assertFalse(missing("Honey garlic glaze", listOf("2 tbsp honey", "2 cloves garlic")))
        assertFalse(missing("Smoky paprika rub", listOf("1 tbsp paprika")))
    }

    @Test
    fun `when every idea is dropped the sheet says so, and Try again asks again`() = runTest(main.dispatcher) {
        provider.seasonings = AiResult.Success(
            listOf(
                AiSeasoningOption.Library("L7", null),
                AiSeasoningOption.New(newMarinade("Sumac marinade", listOf("1 tsp sumac")), null),
                // Named like a marinade the user already has.
                AiSeasoningOption.New(newMarinade("Yogurt marinade"), null),
            ),
        )
        viewModel.open(ask)
        advanceUntilIdle()
        assertEquals(AskAiSheet.NoIdeas(Seasoning.MARINATED, allDropped = true), viewModel.sheet.value)

        provider.seasonings = AiResult.Success(emptyList())
        viewModel.onTryAgain()
        advanceUntilIdle()
        assertEquals(2, provider.requests.size)
        assertEquals(AskAiSheet.NoIdeas(Seasoning.MARINATED, allDropped = false), viewModel.sheet.value)
    }

    @Test
    fun `a new marinade with hours on a dish with no time asks first, and OK saves the hours on the dish`() = runTest(main.dispatcher) {
        val chosen = chosenIds(this)
        provider.seasonings = AiResult.Success(listOf(AiSeasoningOption.New(newMarinade(), "Good", marinateHours = 4.0)))
        viewModel.open(ask)
        advanceUntilIdle()

        viewModel.onUse(0)
        advanceUntilIdle()
        assertEquals(HoursPrompt(0, "Chicken thighs", 4.0), (viewModel.sheet.value as AskAiSheet.Ideas).hours)
        assertTrue(recipes.createdDrafts.isEmpty())

        viewModel.onConfirmHours(6.0)
        advanceUntilIdle()

        val (id, draft) = recipes.updatedDrafts.single()
        assertEquals(1L, id)
        assertEquals(6.0, draft.marinateMinHours)
        assertEquals(1, recipes.createdDrafts.size)
        assertEquals(listOf(99L), chosen)
    }

    @Test
    fun `Skip uses the new marinade without saving a time`() = runTest(main.dispatcher) {
        val chosen = chosenIds(this)
        provider.seasonings = AiResult.Success(listOf(AiSeasoningOption.New(newMarinade(), "Good", marinateHours = 4.0)))
        viewModel.open(ask)
        advanceUntilIdle()
        viewModel.onUse(0)
        viewModel.onSkipHours()
        advanceUntilIdle()

        assertTrue(recipes.updatedDrafts.isEmpty())
        assertEquals(listOf(99L), chosen)
    }

    @Test
    fun `a trial that can't be saved keeps the sheet open and says so`() = runTest(main.dispatcher) {
        recipes.nextSaveResult = { SaveRecipeResult.Invalid(unlinkedLines = listOf(0)) }
        provider.seasonings = AiResult.Success(listOf(AiSeasoningOption.New(newMarinade(), null)))
        viewModel.open(ask)
        advanceUntilIdle()
        viewModel.onUse(0)
        advanceUntilIdle()

        val sheet = viewModel.sheet.value as AskAiSheet.Ideas
        assertTrue(sheet.saveFailed)
        assertFalse(sheet.busy)
    }

    @Test
    fun `a failed or unavailable request says so`() = runTest(main.dispatcher) {
        provider.seasonings = AiResult.Failed(AiFailure.BadOutput)
        viewModel.open(ask)
        advanceUntilIdle()
        assertEquals(AskAiSheet.Failed(Seasoning.MARINATED), viewModel.sheet.value)

        viewModel.onDismiss()
        assertNull(viewModel.sheet.value)
    }

    @Test
    fun `Ask AI is offered only with a cloud AI that runs it, never the on-device model alone`() = runTest(main.dispatcher) {
        val onDevice = FakeAiProvider(name = "Gemini Nano", tasks = setOf(AiTask.SUBSTITUTES, AiTask.RUBS))
        val nanoOnly = viewModelWith(onDevice)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { nanoOnly.available.collect {} }
        advanceUntilIdle()
        assertFalse(nanoOnly.available.value)

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.available.collect {} }
        advanceUntilIdle()
        assertTrue(viewModel.available.value)
        provider.availability.value = AiAvailability.NeedsConsent
        advanceUntilIdle()
        assertFalse(viewModel.available.value)
    }
}
