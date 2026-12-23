package com.asmahood.sous.ui.suggest

import app.cash.turbine.test
import com.asmahood.sous.R
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.AiProvider
import com.asmahood.sous.ai.AiMealDraft
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.AiWait
import com.asmahood.sous.ai.AiWaitHint
import com.asmahood.sous.ai.ExistingRecipe
import com.asmahood.sous.ai.FakeAiProvider
import com.asmahood.sous.ai.IdeaKind
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.ai.gemini.FakeGeminiAccount
import com.asmahood.sous.ai.gemini.GeminiState
import com.asmahood.sous.data.importer.ImportedRecipeStore
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import com.asmahood.sous.ui.recipes.DraftLine
import com.asmahood.sous.ui.recipes.DraftLineStatus
import com.asmahood.sous.ui.tags.FakeTagRepository
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import com.asmahood.sous.ui.today.ingredient
import com.asmahood.sous.ui.today.kitchenState
import com.asmahood.sous.ui.today.recipe
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Suggest something new sheet (#49 AC1-AC7): constraints, asking, ideas, the notice, and Save to the form. */
@RunWith(SousJUnitRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SuggestRecipeViewModelTest {

    @get:Rule val main = MainDispatcherRule()

    private val provider = FakeAiProvider(name = "Gemini", kind = AiProvider.Kind.CLOUD, tasks = setOf(AiTask.RECIPES))
    private val kitchen = FakeKitchenStateRepository()
    private val tags = FakeTagRepository()
    private val settings = FakeSettingsRepository(Settings(dinnerPortions = 3))
    private val store = ImportedRecipeStore()
    private val gemini = FakeGeminiAccount(GeminiState.SetUp(accepted = true))

    /** Created once Main is set (its scope reads Main when built). */
    private val viewModel by lazy {
        SuggestRecipeViewModel(
            AiRecipeIdeas(AiRouter(FakeSettingsRepository(Settings()), setOf(provider)), FakeCatalogRepository(), kitchen, tags),
            tags,
            settings,
            store,
            gemini,
        )
    }

    @Before
    fun setUp() {
        tags.cuisines.tryEmit(listOf(Cuisine(1, "Korean"), Cuisine(2, "Mexican")))
        val state = kitchenState(emptyList(), others = listOf(recipe(9, "Old stew", RecipeType.MAIN)))
        kitchen.state.value = state.copy(snapshot = state.snapshot.copy(ingredients = listOf(ingredient(1, "Paprika"))))
        val smoky = AiRecipeDraft(
            name = "Smoky beans",
            description = " Beans with paprika. ",
            type = RecipeType.MAIN,
            minutes = 30,
            portions = 4,
            ingredientLines = listOf("1 tbsp paprika", "1 tsp sumac"),
            steps = listOf(" Simmer. ", ""),
            cuisine = "korean",
        )
        provider.recipes = AiResult.Success(listOf(smoky))
        provider.meals = meals(smoky)
    }

    /** Until the meal sheet (#399), Main and Side ask for meals and show each one's main. */
    private fun meals(vararg mains: AiRecipeDraft) = AiResult.Success(mains.map { AiMealDraft(main = it) })

    private fun TestScope.openAndSuggest(start: SuggestStart = SuggestStart()) {
        viewModel.open(start)
        advanceUntilIdle()
        viewModel.onSuggest()
        advanceUntilIdle()
    }

    @Test
    fun `opening shows the constraints pre-filled from where it was chosen`() = runTest(main.dispatcher) {
        viewModel.open(SuggestStart(RecipeType.SIDE, portions = 2, mustUse = listOf("Paprika", "paprika")))
        advanceUntilIdle()

        assertEquals(
            SuggestRecipeSheet.Setup(
                type = RecipeType.SIDE,
                cuisines = listOf("Korean", "Mexican"),
                cuisine = null,
                maxMinutes = null,
                portions = 2,
                mustUse = listOf("Paprika"),
                inStock = emptyList(),
            ),
            viewModel.sheet.value,
        )
        assertTrue(provider.requests.isEmpty())
    }

    @Test
    fun `the constraints picked are what's asked, portions defaulting to the household's dinner`() = runTest(main.dispatcher) {
        viewModel.open(SuggestStart())
        advanceUntilIdle()
        viewModel.onTypeChange(RecipeType.SIDE)
        viewModel.onCuisineChange("Mexican")
        viewModel.onMaxMinutesChange(45)
        viewModel.onPortionsChange(5)
        viewModel.onAddMustUse("Rice")
        viewModel.onAddMustUse("Beans")
        viewModel.onRemoveMustUse("Rice")
        viewModel.onSuggest()
        advanceUntilIdle()

        val request = provider.requests.single() as RecipeIdeasRequest
        // Until the meal sheet (#399), a side asks for a meal.
        assertEquals(IdeaKind.MEAL, request.kind)
        assertEquals("Mexican", request.cuisine)
        assertEquals(45, request.maxMinutes)
        assertEquals(5, request.portions)
        assertEquals(listOf("Beans"), request.mustUse)
        assertEquals(listOf(ExistingRecipe("Old stew", null)), request.existing)
    }

    @Test
    fun `Suggest shows the request running, then the ideas with the app's readiness, and one opens`() = runTest(main.dispatcher) {
        provider.gate = CompletableDeferred()
        viewModel.open(SuggestStart())
        advanceUntilIdle()
        viewModel.onSuggest()
        runCurrent()
        assertEquals(SuggestRecipeSheet.Asking("Gemini", AiWaitHint.CLOUD), viewModel.sheet.value)

        provider.gate!!.complete(Unit)
        advanceUntilIdle()

        val idea = (viewModel.sheet.value as SuggestRecipeSheet.Ideas).ideas.single()
        assertEquals("Smoky beans", idea.name)
        assertEquals("Beans with paprika.", idea.description)
        assertEquals(30, idea.minutes)
        assertEquals(4, idea.portions)
        assertEquals(Bucket.ALMOST, idea.bucket)
        assertEquals(listOf("Paprika", "sumac"), idea.missing)
        assertEquals(listOf(DraftLine("1 tbsp paprika", DraftLineStatus.Missing), DraftLine("1 tsp sumac", DraftLineStatus.NotInCatalog)), idea.lines)
        assertEquals(listOf("Simmer."), idea.steps)

        viewModel.onOpenIdea(0)
        assertEquals(SuggestRecipeSheet.Idea(0, idea), viewModel.sheet.value)
        viewModel.onBackToIdeas()
        assertTrue(viewModel.sheet.value is SuggestRecipeSheet.Ideas)
    }

    @Test
    fun `a slow request says so at 30 seconds, then that it's trying again, with Cancel still working`() = runTest(main.dispatcher) {
        provider.gate = CompletableDeferred()
        provider.retryAfter = 45.seconds
        viewModel.open(SuggestStart())
        advanceUntilIdle()
        viewModel.onSuggest()
        runCurrent()
        assertEquals(AiWaitHint.CLOUD, (viewModel.sheet.value as SuggestRecipeSheet.Asking).hint)

        advanceTimeBy(AiWait.SLOW_AFTER - 1.milliseconds)
        runCurrent()
        assertEquals(AiWaitHint.CLOUD, (viewModel.sheet.value as SuggestRecipeSheet.Asking).hint)
        advanceTimeBy(1.milliseconds)
        runCurrent()
        assertEquals(SuggestRecipeSheet.Asking("Gemini", AiWaitHint.SLOW), viewModel.sheet.value)

        advanceTimeBy(15.seconds)
        runCurrent()
        assertEquals(SuggestRecipeSheet.Asking("Gemini", AiWaitHint.RETRYING), viewModel.sheet.value)

        viewModel.onCancel()
        advanceUntilIdle()
        assertTrue(viewModel.sheet.value is SuggestRecipeSheet.Setup)
        assertEquals(1, provider.cancelled)
    }

    @Test
    fun `Cancel stops the request and goes back to the constraints as picked`() = runTest(main.dispatcher) {
        provider.gate = CompletableDeferred()
        viewModel.open(SuggestStart())
        advanceUntilIdle()
        viewModel.onCuisineChange("Korean")
        viewModel.onSuggest()
        advanceUntilIdle()

        viewModel.onCancel()
        advanceUntilIdle()

        assertEquals(1, provider.cancelled)
        assertEquals("Korean", (viewModel.sheet.value as SuggestRecipeSheet.Setup).cuisine)
    }

    @Test
    fun `Discard while asking stops the request and closes the sheet`() = runTest(main.dispatcher) {
        provider.gate = CompletableDeferred()
        openAndSuggest()

        viewModel.onDismiss()
        advanceUntilIdle()

        assertEquals(1, provider.cancelled)
        assertNull(viewModel.sheet.value)
    }

    @Test
    fun `nothing new, a failure and AI that can't run each say so, and Try again asks again with the same constraints`() = runTest(main.dispatcher) {
        viewModel.open(SuggestStart(mustUse = listOf("Paprika")))
        advanceUntilIdle()

        provider.meals = meals(AiRecipeDraft(name = "old stew", ingredientLines = listOf("1 tbsp paprika")))
        viewModel.onSuggest()
        advanceUntilIdle()
        assertEquals(SuggestRecipeSheet.NoIdeas, viewModel.sheet.value)

        provider.meals = AiResult.Failed(AiFailure.BadOutput)
        viewModel.onSuggest()
        advanceUntilIdle()
        assertEquals(SuggestRecipeSheet.Failed, viewModel.sheet.value)

        provider.availability.value = AiAvailability.Unavailable(AiAvailability.Reason.Offline)
        viewModel.onSuggest()
        advanceUntilIdle()
        assertEquals(SuggestRecipeSheet.Unavailable(R.string.ai_unavailable_offline), viewModel.sheet.value)
        assertEquals(2, provider.requests.size)
        assertEquals(1, provider.requests.map { (it as RecipeIdeasRequest).mustUse }.distinct().size)
    }

    @Test
    fun `waiting for the cloud notice, Suggest shows it, and Turn on accepts it and asks`() = runTest(main.dispatcher) {
        // The provider follows the notice, as Gemini does.
        gemini.state.value = GeminiState.SetUp(accepted = false)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            gemini.state.collect { state ->
                provider.availability.value =
                    if ((state as GeminiState.SetUp).accepted) AiAvailability.Available else AiAvailability.NeedsConsent
            }
        }
        openAndSuggest()

        assertTrue(viewModel.notice.value)
        assertTrue(viewModel.sheet.value is SuggestRecipeSheet.Setup)
        assertTrue(provider.requests.isEmpty())

        viewModel.onNoticeAccept()
        advanceUntilIdle()

        assertFalse(viewModel.notice.value)
        assertEquals(GeminiState.SetUp(accepted = true), gemini.state.value)
        assertEquals(1, provider.requests.size)
        assertTrue(viewModel.sheet.value is SuggestRecipeSheet.Ideas)
    }

    @Test
    fun `Not now on the notice sends nothing and stays on the constraints`() = runTest(main.dispatcher) {
        provider.availability.value = AiAvailability.NeedsConsent
        openAndSuggest()

        viewModel.onNoticeDismiss()
        advanceUntilIdle()

        assertFalse(viewModel.notice.value)
        assertTrue(viewModel.sheet.value is SuggestRecipeSheet.Setup)
        assertTrue(provider.requests.isEmpty())
        assertEquals(GeminiState.SetUp(accepted = true), gemini.state.value)
    }

    @Test
    fun `Save hands the idea to the recipe form as a main from AI, and closes the sheet`() = runTest(main.dispatcher) {
        openAndSuggest()

        viewModel.openForm.test {
            viewModel.onSave(0)
            val entry = store.take(awaitItem())!!
            assertEquals("Smoky beans", entry.recipe.name)
            assertEquals(4, entry.recipe.servings)
            assertEquals(30, entry.recipe.totalMinutes)
            assertEquals(listOf("1 tbsp paprika", "1 tsp sumac"), entry.recipe.ingredientLines)
            assertEquals(listOf("Simmer."), entry.recipe.steps)
            assertEquals(RecipeType.MAIN, entry.type)
            // AI's cuisine, as the catalog spells it.
            assertEquals("Korean", entry.cuisine)
            assertEquals(RecipeSource.AI, entry.source)
            assertNull(entry.photoPath)
        }
        assertNull(viewModel.sheet.value)
    }

    @Test
    fun `opened as a snack or dessert, it asks for that type and saves the idea as it (#371)`() = runTest(main.dispatcher) {
        listOf(RecipeType.SNACK to IdeaKind.SNACK, RecipeType.DESSERT to IdeaKind.DESSERT).forEach { (type, kind) ->
            openAndSuggest(SuggestStart(type))

            assertEquals(kind, (provider.requests.last() as RecipeIdeasRequest).kind)
            viewModel.openForm.test {
                viewModel.onSave(0)
                val entry = store.take(awaitItem())!!
                assertEquals(type, entry.type)
                assertEquals(RecipeSource.AI, entry.source)
            }
        }
    }

    @Test
    fun `a seasoning type to start with opens as a main (#371)`() = runTest(main.dispatcher) {
        viewModel.open(SuggestStart(RecipeType.SPICE_RUB))
        advanceUntilIdle()

        assertEquals(RecipeType.MAIN, (viewModel.sheet.value as SuggestRecipeSheet.Setup).type)
    }

    @Test
    fun `an idea with prep and cook times shows their total and saves them apart`() = runTest(main.dispatcher) {
        provider.meals = meals(AiRecipeDraft(name = "Slow beans", prepMinutes = 15, cookMinutes = 45, ingredientLines = listOf("1 tbsp paprika")))
        openAndSuggest()

        assertEquals(60, (viewModel.sheet.value as SuggestRecipeSheet.Ideas).ideas.single().minutes)
        viewModel.openForm.test {
            viewModel.onSave(0)
            val recipe = store.take(awaitItem())!!.recipe
            assertEquals(15, recipe.prepMinutes)
            assertEquals(45, recipe.cookMinutes)
            assertNull(recipe.totalMinutes)
        }
    }

    @Test
    fun `an idea in a cuisine the catalog doesn't have is saved with the cuisine picked`() = runTest(main.dispatcher) {
        provider.meals = meals(AiRecipeDraft(name = "Plain beans", ingredientLines = listOf("1 tbsp paprika"), cuisine = "Martian"))
        viewModel.open(SuggestStart(RecipeType.SIDE))
        advanceUntilIdle()
        viewModel.onCuisineChange("Mexican")
        viewModel.onSuggest()
        advanceUntilIdle()

        viewModel.openForm.test {
            viewModel.onSave(0)
            val entry = store.take(awaitItem())!!
            assertEquals("Mexican", entry.cuisine)
            // Until the meal sheet (#399), a side asks for a meal and saves its main.
            assertEquals(RecipeType.MAIN, entry.type)
            // No portions from AI: those asked.
            assertEquals(3, entry.recipe.servings)
            assertNull(entry.recipe.totalMinutes)
        }
    }

    @Test
    fun `the entry points show while AI can suggest, or can once the notice is accepted`() = runTest(main.dispatcher) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.available.collect() }
        advanceUntilIdle()
        assertTrue(viewModel.available.value)

        provider.availability.value = AiAvailability.NeedsConsent
        advanceUntilIdle()
        assertTrue(viewModel.available.value)

        provider.availability.value = AiAvailability.Unavailable(AiAvailability.Reason.NotSetUp)
        advanceUntilIdle()
        assertFalse(viewModel.available.value)
    }
}
