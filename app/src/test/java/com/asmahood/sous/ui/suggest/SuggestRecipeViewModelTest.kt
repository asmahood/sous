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
import com.asmahood.sous.ai.AiSideDraft
import com.asmahood.sous.ai.IdeaKind
import com.asmahood.sous.ai.SidesWanted
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.ai.gemini.FakeGeminiAccount
import com.asmahood.sous.ai.gemini.GeminiState
import com.asmahood.sous.data.importer.ImportedRecipeStore
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import com.asmahood.sous.ui.recipes.DraftLine
import com.asmahood.sous.ui.recipes.DraftLineStatus
import com.asmahood.sous.ui.recipes.FakeRecipeRepository
import com.asmahood.sous.ui.grocery.FakeGroceryRepository
import com.asmahood.sous.data.grocery.FakeGroceryAdds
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

/**
 * The Suggest something new sheet (#49 AC1-AC7, #399): constraints, asking, meal and snack ideas,
 * the notice, Save to the form, and a meal's Cook now, Add to plan, Save recipes only and Add missing.
 */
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
    private val recipes = FakeRecipeRepository()
    private val grocery = FakeGroceryRepository()
    private val groceryAdds = FakeGroceryAdds()
    private val memory = SuggestMemory()

    /** Created once Main is set (its scope reads Main when built). */
    private val viewModel by lazy {
        SuggestRecipeViewModel(
            AiRecipeIdeas(AiRouter(FakeSettingsRepository(Settings()), setOf(provider)), FakeCatalogRepository(), kitchen, tags),
            SuggestedMeals(kitchen, FakeCatalogRepository(), recipes, tags, grocery, groceryAdds),
            tags,
            settings,
            store,
            gemini,
            memory,
        )
    }

    @Before
    fun setUp() {
        tags.cuisines.tryEmit(listOf(Cuisine(1, "Korean"), Cuisine(2, "Mexican")))
        val state = kitchenState(emptyList(), others = listOf(recipe(9, "Old stew", RecipeType.MAIN), recipe(7, "Steamed rice", RecipeType.SIDE, cookMinutes = 20)))
        kitchen.state.value = state.copy(snapshot = state.snapshot.copy(ingredients = listOf(ingredient(1, "Paprika"), ingredient(2, "Cucumber"))))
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

    private fun meals(vararg mains: AiRecipeDraft) = AiResult.Success(mains.map { AiMealDraft(main = it) })

    private val cucumberSalad = AiRecipeDraft(name = "Cucumber salad", minutes = 10, ingredientLines = listOf("1 cucumber"), steps = listOf("Slice."))

    /** Smoky beans with the user's steamed rice and a new cucumber salad. */
    private fun mealWithSides() = AiResult.Success(
        listOf(
            AiMealDraft(
                main = provider.meals.let { (it as AiResult.Success).value.single().main },
                sides = listOf(AiSideDraft.Existing("S1", "Soaks it up."), AiSideDraft.New(cucumberSalad, reason = "Fresh.")),
                why = "Smoky and quick.",
            ),
        ),
    )

    private fun TestScope.openAndSuggest(start: SuggestStart = SuggestStart()) {
        viewModel.open(start)
        advanceUntilIdle()
        viewModel.onSuggest()
        advanceUntilIdle()
    }

    @Test
    fun `opening shows the constraints pre-filled from where it was chosen`() = runTest(main.dispatcher) {
        viewModel.open(SuggestStart(IdeaKind.SNACK, portions = 2, mustUse = listOf("Paprika", "paprika")))
        advanceUntilIdle()

        assertEquals(
            SuggestRecipeSheet.Setup(
                kind = IdeaKind.SNACK,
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
        viewModel.open(SuggestStart(IdeaKind.DESSERT))
        advanceUntilIdle()
        viewModel.onKindChange(IdeaKind.MEAL)
        viewModel.onSidesChange(SidesWanted.TWO)
        viewModel.onCuisineChange("Mexican")
        viewModel.onMaxMinutesChange(45)
        viewModel.onPortionsChange(5)
        viewModel.onAddMustUse("Rice")
        viewModel.onAddMustUse("Beans")
        viewModel.onRemoveMustUse("Rice")
        viewModel.onSuggest()
        advanceUntilIdle()

        val request = provider.requests.single() as RecipeIdeasRequest
        assertEquals(IdeaKind.MEAL, request.kind)
        assertEquals(SidesWanted.TWO, request.sides)
        assertEquals("Mexican", request.cuisine)
        assertEquals(45, request.maxMinutes)
        assertEquals(5, request.portions)
        assertEquals(listOf("Beans"), request.mustUse)
        assertEquals(listOf(ExistingRecipe("Old stew", null), ExistingRecipe("Steamed rice", null)), request.existing)
    }

    @Test
    fun `Suggest shows the request running, then the snack ideas with the app's readiness, and one opens`() = runTest(main.dispatcher) {
        provider.gate = CompletableDeferred()
        viewModel.open(SuggestStart(IdeaKind.SNACK))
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
        assertTrue(viewModel.sheet.value is SuggestRecipeSheet.Meals)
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
    fun `Save hands a snack idea to the recipe form as a snack from AI, and closes the sheet`() = runTest(main.dispatcher) {
        openAndSuggest(SuggestStart(IdeaKind.SNACK))

        viewModel.openForm.test {
            viewModel.onSave(0)
            val entry = store.take(awaitItem())!!
            assertEquals("Smoky beans", entry.recipe.name)
            assertEquals(4, entry.recipe.servings)
            assertEquals(30, entry.recipe.totalMinutes)
            assertEquals(listOf("1 tbsp paprika", "1 tsp sumac"), entry.recipe.ingredientLines)
            assertEquals(listOf("Simmer."), entry.recipe.steps)
            assertEquals(RecipeType.SNACK, entry.type)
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
            openAndSuggest(SuggestStart(kind))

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
    fun `an idea with prep and cook times shows their total and saves them apart`() = runTest(main.dispatcher) {
        provider.recipes = AiResult.Success(listOf(AiRecipeDraft(name = "Slow beans", prepMinutes = 15, cookMinutes = 45, ingredientLines = listOf("1 tbsp paprika"))))
        openAndSuggest(SuggestStart(IdeaKind.DESSERT))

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
        provider.recipes = AiResult.Success(listOf(AiRecipeDraft(name = "Plain beans", ingredientLines = listOf("1 tbsp paprika"), cuisine = "Mexican street food")))
        viewModel.open(SuggestStart(IdeaKind.SNACK))
        advanceUntilIdle()
        viewModel.onCuisineChange("Mexican")
        viewModel.onSuggest()
        advanceUntilIdle()

        viewModel.openForm.test {
            viewModel.onSave(0)
            val entry = store.take(awaitItem())!!
            assertEquals("Mexican", entry.cuisine)
            assertEquals(RecipeType.SNACK, entry.type)
            // No portions from AI: those asked.
            assertEquals(3, entry.recipe.servings)
            assertNull(entry.recipe.totalMinutes)
        }
    }

    @Test
    fun `reopening keeps the kind, cuisine and sides last asked for this session (#406)`() = runTest(main.dispatcher) {
        viewModel.open(SuggestStart())
        advanceUntilIdle()
        viewModel.onKindChange(IdeaKind.DESSERT)
        viewModel.onCuisineChange("Korean")
        viewModel.onSuggest()
        advanceUntilIdle()

        viewModel.onDismiss()
        viewModel.open(SuggestStart())
        advanceUntilIdle()

        val setup = viewModel.sheet.value as SuggestRecipeSheet.Setup
        assertEquals(IdeaKind.DESSERT, setup.kind)
        assertEquals("Korean", setup.cuisine)

        // Kept across screens: another sheet shares the session's memory.
        viewModel.onKindChange(IdeaKind.MEAL)
        viewModel.onSidesChange(SidesWanted.ONE)
        viewModel.onSuggest()
        advanceUntilIdle()
        assertEquals(SidesWanted.ONE, memory.sides)
        assertEquals(IdeaKind.MEAL, memory.kind)
    }

    @Test
    fun `a kind asked for by where it opens wins over the last one, and a deleted cuisine is Any (#406)`() = runTest(main.dispatcher) {
        memory.kind = IdeaKind.DESSERT
        memory.cuisine = "Thai"
        memory.sides = SidesWanted.TWO

        viewModel.open(SuggestStart(IdeaKind.SNACK))
        advanceUntilIdle()

        val setup = viewModel.sheet.value as SuggestRecipeSheet.Setup
        assertEquals(IdeaKind.SNACK, setup.kind)
        assertNull(setup.cuisine)
        assertEquals(SidesWanted.TWO, setup.sides)
    }

    @Test
    fun `with nothing asked yet this session it opens on a meal, any cuisine`() = runTest(main.dispatcher) {
        viewModel.open(SuggestStart())
        advanceUntilIdle()

        val setup = viewModel.sheet.value as SuggestRecipeSheet.Setup
        assertEquals(IdeaKind.MEAL, setup.kind)
        assertNull(setup.cuisine)
        assertEquals(SidesWanted.ANY, setup.sides)
    }

    // ---- Meals (#399) ----

    @Test
    fun `a meal shows as a card with its dishes marked new or yours, and opens`() = runTest(main.dispatcher) {
        provider.meals = mealWithSides()
        openAndSuggest()

        val meal = (viewModel.sheet.value as SuggestRecipeSheet.Meals).meals.single()
        assertEquals("Smoky beans", meal.name)
        assertEquals("Smoky and quick.", meal.why)
        // The longest dish.
        assertEquals(30, meal.minutes)
        assertEquals(3, meal.portions)
        assertEquals(listOf("Paprika", "sumac", "Cucumber"), meal.missing)
        assertEquals(Bucket.ALMOST, meal.bucket)
        assertFalse(meal.noSide)
        assertEquals(listOf("Smoky beans" to false, "Steamed rice" to true, "Cucumber salad" to false), meal.dishes.map { it.name to it.yours })
        assertEquals(listOf(true, false, false), meal.dishes.map { it.main })
        assertEquals("Soaks it up.", meal.dishes[1].reason)
        assertEquals(20, meal.dishes[1].minutes)
        assertEquals(listOf("1 tsp sumac"), meal.dishes[0].leftOut)
        assertEquals(listOf("Simmer."), meal.dishes[0].steps)

        viewModel.onOpenIdea(0)
        assertEquals(SuggestRecipeSheet.Meal(0, meal), viewModel.sheet.value)
        viewModel.onBackToIdeas()
        assertTrue(viewModel.sheet.value is SuggestRecipeSheet.Meals)
    }

    @Test
    fun `a meal whose sides were all dropped shows main-only`() = runTest(main.dispatcher) {
        openAndSuggest()

        val meal = (viewModel.sheet.value as SuggestRecipeSheet.Meals).meals.single()
        assertTrue(meal.noSide)
        assertEquals(listOf("Smoky beans"), meal.dishes.map { it.name })
    }

    @Test
    fun `Save recipes only saves the new dishes with linked lines and lists them, and Done closes`() = runTest(main.dispatcher) {
        provider.meals = mealWithSides()
        openAndSuggest()
        viewModel.onOpenIdea(0)

        viewModel.onSaveMeal()
        advanceUntilIdle()

        assertEquals(listOf("Smoky beans", "Cucumber salad"), recipes.createdDrafts.map { it.name })
        assertEquals(listOf(RecipeType.MAIN, RecipeType.SIDE), recipes.createdDrafts.map { it.type })
        assertEquals(listOf(listOf(1L), listOf(2L)), recipes.createdDrafts.map { draft -> draft.lines.map { it.ingredientId } })
        assertTrue(recipes.createdDrafts.all { it.source == RecipeSource.AI && it.libraryStatus == LibraryStatus.LIBRARY })
        assertEquals(
            SuggestRecipeSheet.Saved(
                listOf(SavedDish("Smoky beans", 1, leftOut = listOf("1 tsp sumac")), SavedDish("Cucumber salad", 2)),
                SavedNext.DONE,
                canContinue = true,
            ),
            viewModel.sheet.value,
        )

        viewModel.onDismiss()
        assertNull(viewModel.sheet.value)
    }

    @Test
    fun `Cook now saves, then goes on with the meal's main, sides and portions`() = runTest(main.dispatcher) {
        provider.meals = mealWithSides()
        openAndSuggest()
        viewModel.onOpenIdea(0)

        viewModel.onCookMeal()
        advanceUntilIdle()
        assertEquals(SavedNext.COOK, (viewModel.sheet.value as SuggestRecipeSheet.Saved).next)

        viewModel.mealActions.test {
            viewModel.onContinue()
            // The user's rice by id, the new salad as saved.
            assertEquals(MealAction.Cook(mainId = 1, sideIds = listOf(7, 2), portions = 3), awaitItem())
        }
        assertNull(viewModel.sheet.value)
    }

    @Test
    fun `choosing another action after saving reuses the saved dishes`() = runTest(main.dispatcher) {
        provider.meals = mealWithSides()
        openAndSuggest()
        viewModel.onOpenIdea(0)
        viewModel.onSaveMeal()
        advanceUntilIdle()

        viewModel.onBackToMeal()
        assertTrue(viewModel.sheet.value is SuggestRecipeSheet.Meal)
        viewModel.onPlanMeal()
        advanceUntilIdle()

        assertEquals(2, recipes.createdDrafts.size)
        viewModel.mealActions.test {
            viewModel.onContinue()
            assertEquals(MealAction.Plan(mainId = 1, sideIds = listOf(7, 2), portions = 3), awaitItem())
        }
    }

    @Test
    fun `a main with no line in the catalog can't be saved, so the meal can't go on`() = runTest(main.dispatcher) {
        provider.meals = meals(AiRecipeDraft(name = "Sumac beans", ingredientLines = listOf("1 tsp sumac")))
        openAndSuggest()
        viewModel.onOpenIdea(0)

        viewModel.onCookMeal()
        advanceUntilIdle()

        assertTrue(recipes.createdDrafts.isEmpty())
        val saved = viewModel.sheet.value as SuggestRecipeSheet.Saved
        assertEquals(listOf(SavedDish("Sumac beans", null, leftOut = listOf("1 tsp sumac"))), saved.dishes)
        assertFalse(saved.canContinue)
        viewModel.mealActions.test {
            viewModel.onContinue()
            expectNoEvents()
        }
    }

    @Test
    fun `a save that fails says so on the meal and can be tried again`() = runTest(main.dispatcher) {
        openAndSuggest()
        viewModel.onOpenIdea(0)
        recipes.nextSaveResult = { throw IllegalStateException("disk full") }

        viewModel.onSaveMeal()
        advanceUntilIdle()

        val meal = viewModel.sheet.value as SuggestRecipeSheet.Meal
        assertTrue(meal.failed)
        assertFalse(meal.busy)
    }

    @Test
    fun `Add missing puts the meal's shortfall on the grocery list, saving nothing, once`() = runTest(main.dispatcher) {
        provider.meals = mealWithSides()
        openAndSuggest()
        viewModel.onOpenIdea(0)

        viewModel.onAddMissing()
        advanceUntilIdle()
        viewModel.onAddMissing()
        advanceUntilIdle()

        assertTrue(recipes.createdDrafts.isEmpty())
        assertEquals(
            listOf(
                "addIngredient(1,1.0,tbsp,Smoky beans,null)",
                "addIngredient(2,1.0,null,Smoky beans,null)",
                "addText(sumac,null,null,Smoky beans)",
            ),
            grocery.calls,
        )
        assertEquals(3, (viewModel.sheet.value as SuggestRecipeSheet.Meal).groceryAdded)
    }

    @Test
    fun `Edit on a saved dish asks for its recipe form and keeps the sheet`() = runTest(main.dispatcher) {
        openAndSuggest()
        viewModel.onOpenIdea(0)
        viewModel.onSaveMeal()
        advanceUntilIdle()

        viewModel.mealActions.test {
            viewModel.onEditRecipe(1)
            assertEquals(MealAction.Edit(1), awaitItem())
        }
        assertTrue(viewModel.sheet.value is SuggestRecipeSheet.Saved)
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
