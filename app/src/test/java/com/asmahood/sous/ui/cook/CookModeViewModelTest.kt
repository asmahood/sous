package com.asmahood.sous.ui.cook

import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiCookPlanLine
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.AiProvider
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.CloudAi
import com.asmahood.sous.ai.CookPlanRequest
import com.asmahood.sous.ai.FakeAiProvider
import com.asmahood.sous.ai.gemini.FakeGeminiAccount
import com.asmahood.sous.ai.gemini.GeminiAccount
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.ui.compose.SeasoningUi
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.ui.plan.FakePlanRepository
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.recipe.RecipeExtras
import com.asmahood.sous.engine.cook.CookStep
import com.asmahood.sous.engine.cook.StartTimes
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.CookNote
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.notifications.reminder.FakeCookReminderScheduler
import com.asmahood.sous.notifications.reminder.FakeCookSessionStore
import com.asmahood.sous.notifications.timer.CookTimerTarget
import com.asmahood.sous.notifications.timer.FakeCookTimerScheduler
import com.asmahood.sous.notifications.timer.FakeCookTimerStore
import com.asmahood.sous.notifications.timer.TickingClock
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.cook.CookFixtures.BY_LEEK
import com.asmahood.sous.ui.cook.CookFixtures.BY_ONION
import com.asmahood.sous.ui.cook.CookFixtures.CHICKEN_LINE
import com.asmahood.sous.ui.cook.CookFixtures.EVENING
import com.asmahood.sous.ui.cook.CookFixtures.MARINADE
import com.asmahood.sous.ui.cook.CookFixtures.RUB
import com.asmahood.sous.ui.cook.CookFixtures.SHALLOT_LINE
import com.asmahood.sous.ui.cook.CookFixtures.SOUP
import com.asmahood.sous.ui.cook.CookFixtures.STEW
import com.asmahood.sous.ui.cook.CookFixtures.TODAY
import com.asmahood.sous.ui.cook.CookFixtures.TOMATO_LINE
import com.asmahood.sous.ui.navigation.CookMode
import com.asmahood.sous.ui.recipes.FakeRecipeRepository
import com.asmahood.sous.ui.recipes.LineStatusView
import com.asmahood.sous.ui.recipes.RecipeDetailViewModel
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(SousTestRunner::class)
class CookModeViewModelTest {

    private companion object {
        const val RICE = 5L
        const val GLAZE = 6L
        const val MEAL = 50L
    }

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    private val kitchen = FakeKitchenStateRepository(matchFromState = true)
    private val recipes = FakeRecipeRepository().apply {
        extras.value = mapOf(
            STEW to extras("Brown the chicken.", "Simmer 20 minutes."),
            RUB to extras("Mix the spices.", "Rub them in."),
            SOUP to extras("Sweat the shallot."),
            RICE to extras("Rinse the rice.", "Steam it."),
            GLAZE to extras("Melt the butter with the honey."),
        )
    }

    private val t0: Instant = Instant.parse("2026-12-12T22:00:00Z")
    private val clock = TickingClock { t0.plusMillis(mainDispatcherRule.dispatcher.scheduler.currentTime) }
    private val timerStore = FakeCookTimerStore()
    private val plans = FakePlanRepository()
    private val timerScheduler = FakeCookTimerScheduler(timerStore, clock)
    private val sessions = FakeCookSessionStore(clock)
    private val reminders = FakeCookReminderScheduler(sessions, clock)

    /** The cloud AI Plan it with AI asks (#396): not set up unless a test says so. */
    private val ai = FakeAiProvider(
        name = "Gemini",
        kind = AiProvider.Kind.CLOUD,
        cloud = CloudAi.GEMINI,
        initial = AiAvailability.Unavailable(AiAvailability.Reason.NotSetUp),
    )
    private val fakeGemini = FakeGeminiAccount()

    /** Accepting Gemini's notice makes it available, as the real provider does. */
    private val gemini = object : GeminiAccount by fakeGemini {
        override suspend fun setAccepted(accepted: Boolean) {
            fakeGemini.setAccepted(accepted)
            if (accepted) ai.availability.value = AiAvailability.Available
        }
    }

    /** Runs the ViewModel work queued so far. */
    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private fun extras(vararg steps: String, notes: List<CookNote> = emptyList()) = RecipeExtras(steps.toList(), emptySet(), notes)

    private fun TestScope.viewModel(
        route: CookMode = CookMode(recipeId = STEW, portions = 4),
        state: KitchenState? = CookFixtures.state(),
        handle: SavedStateHandle = handleOf(route),
    ): CookModeViewModel {
        kitchen.state.value = state
        val viewModel = CookModeViewModel(
            handle, kitchen, recipes, timerScheduler, timerStore, clock, mainDispatcherRule.dispatcher, plans, sessions, reminders, backgroundScope,
            AiCookPlan(AiRouter(FakeSettingsRepository(Settings()), setOf(ai)), clock),
            gemini,
        )
        backgroundScope.launch { viewModel.uiState.collect {} }
        backgroundScope.launch { viewModel.planWithAi.collect {} }
        backgroundScope.launch { viewModel.timers.collect {} }
        testScheduler.runCurrent()
        return viewModel
    }

    private fun handleOf(route: CookMode) = SavedStateHandle(
        listOfNotNull(
            route.recipeId?.let { "recipeId" to it },
            route.mealId?.let { "mealId" to it },
            route.portions?.let { "portions" to it },
            route.substitutes?.let { "substitutes" to it },
            route.seasoningId?.let { "seasoningId" to it },
            route.sideRecipeIds.takeIf { it.isNotEmpty() }?.let { "sideRecipeIds" to it.toLongArray() },
            route.sideSeasoningIds.takeIf { it.isNotEmpty() }?.let { "sideSeasoningIds" to it.toLongArray() },
            route.eatAt?.let { "eatAt" to it },
        ).toMap(),
    )

    private val CookModeViewModel.state: CookModeUiState get() = settle().let { uiState.value }

    private val CookModeViewModel.loaded: CookModeUiState.Loaded get() = state as CookModeUiState.Loaded

    private fun CookModeTab.texts() = steps.map { (it as CookStep.Text).text }

    private fun recipe(id: Long, name: String, type: RecipeType, servings: Int) = Recipe(
        id = id,
        name = name,
        type = type,
        servings = servings,
        source = RecipeSource.MANUAL,
        createdAt = EVENING,
        updatedAt = EVENING,
    )

    private fun withRice() = CookFixtures.state(
        recipes = CookFixtures.recipesWithMarinade() + recipe(RICE, "Rice", RecipeType.SIDE, 2),
    )

    /** The stew planned for [portions] as meal [MEAL], with [extra] dishes. */
    private fun planned(portions: Int = 3, status: MealStatus = MealStatus.PLANNED, extra: List<MealDish> = emptyList()): KitchenState {
        val (meal, dish, slot) = CookFixtures.plannedStew(MEAL, portions, status)
        return CookFixtures.state(
            recipes = CookFixtures.recipesWithMarinade() + recipe(RICE, "Rice", RecipeType.SIDE, 2),
            meals = listOf(meal),
            mealDishes = listOf(dish) + extra,
            planSlots = listOf(slot),
        )
    }

    private fun note(id: Long, recipeId: Long, text: String, daysAgo: Long) = EVENING.minus(Duration.ofDays(daysAgo)).let {
        CookNote(id = id, recipeId = recipeId, text = text, createdAt = it, updatedAt = it)
    }

    // ---- A recipe ----

    @Test
    fun `a recipe is one tab, scaled, with its steps after the checklist`() = runTest(mainDispatcherRule.dispatcher) {
        val loaded = viewModel().loaded

        assertEquals("Stew", loaded.title)
        assertEquals(4, loaded.portions)
        val tab = loaded.tabs.single()
        assertEquals(STEW, tab.recipeId)
        assertEquals(DishRole.MAIN, tab.role)
        assertEquals("800 g chicken", tab.lines.single { it.lineId == CHICKEN_LINE }.text)
        assertEquals(listOf("Brown the chicken.", "Simmer 20 minutes."), tab.texts())
        assertEquals(0, tab.page)
        assertEquals(3, tab.pageCount)
        assertEquals(0, loaded.tab)
        assertTrue(loaded.ticked.isEmpty())
    }

    @Test
    fun `without portions a recipe cooks at its servings`() = runTest(mainDispatcherRule.dispatcher) {
        val loaded = viewModel(route = CookMode(recipeId = STEW)).loaded

        assertEquals(2, loaded.portions)
        assertEquals("400 g chicken", loaded.tabs.single().lines.single { it.lineId == CHICKEN_LINE }.text)
    }

    @Test
    fun `a recipe without steps has one no-steps page`() = runTest(mainDispatcherRule.dispatcher) {
        recipes.extras.value += STEW to extras()

        val tab = viewModel().loaded.tabs.single()

        assertEquals(listOf(CookStep.NoSteps(STEW)), tab.steps)
    }

    @Test
    fun `finishing goes to Mark cooked with the route's arguments`() = runTest(mainDispatcherRule.dispatcher) {
        val substitutes = RecipeDetailViewModel.encodeChosen(mapOf(SHALLOT_LINE to BY_LEEK))
        val route = CookMode(recipeId = STEW, portions = 4, substitutes = substitutes, seasoningId = RUB, sideRecipeIds = listOf(RICE))

        val next = viewModel(route = route, state = withRice()).markCookedRoute()

        assertEquals(STEW, next.recipeId)
        assertEquals(4, next.portions)
        assertNull(next.mealId)
        assertArrayEquals(substitutes, next.substitutes)
        assertEquals(RUB, next.seasoningId)
        assertEquals(listOf(RICE), next.sideRecipeIds)
    }

    // ---- Off-plan with a side's seasoning, glaze or dressing (#364) ----

    /** The stew, rice as a side and a honey butter glaze. */
    private fun withGlaze() = CookFixtures.state(
        recipes = CookFixtures.recipesWithMarinade() + recipe(RICE, "Rice", RecipeType.SIDE, 2) +
            recipe(GLAZE, "Honey butter glaze", RecipeType.GLAZE, 2),
    )

    @Test
    fun `a side's glaze cooked off-plan comes first on the side's tab, labelled as its Glaze`() = runTest(mainDispatcherRule.dispatcher) {
        val route = CookMode(recipeId = STEW, portions = 4, sideRecipeIds = listOf(RICE), sideSeasoningIds = listOf(GLAZE))

        val loaded = viewModel(route = route, state = withGlaze()).loaded

        assertEquals("Stew & Rice & Honey butter glaze", loaded.title)
        assertEquals(listOf(STEW, RICE), loaded.tabs.map { it.recipeId })
        val (stew, rice) = loaded.tabs
        assertEquals(listOf(GLAZE, RICE, RICE), rice.steps.map { it.recipeId })
        assertEquals(mapOf(GLAZE to CookSeasoning("Honey butter glaze", Seasoning.GLAZED)), rice.seasonings)
        assertTrue(stew.steps.none { it.recipeId == GLAZE })
    }

    @Test
    fun `a side's rub cooked off-plan puts its lines on the side's tab`() = runTest(mainDispatcherRule.dispatcher) {
        val route = CookMode(recipeId = STEW, sideRecipeIds = listOf(RICE), sideSeasoningIds = listOf(RUB))

        val (stew, rice) = viewModel(route = route, state = withGlaze()).loaded.tabs

        assertTrue(105L in rice.lines.map { it.lineId })
        assertFalse(105L in stew.lines.map { it.lineId })
        assertEquals(mapOf(RUB to CookSeasoning("Cajun rub", Seasoning.SEASONED)), rice.seasonings)
    }

    @Test
    fun `no side seasoning cooks with 0, a list that doesn't match the sides, or a recipe that isn't one`() = runTest(mainDispatcherRule.dispatcher) {
        listOf(listOf(0L), listOf(GLAZE, GLAZE), listOf(SOUP), listOf(999L)).forEach { seasonings ->
            val route = CookMode(recipeId = STEW, sideRecipeIds = listOf(RICE), sideSeasoningIds = seasonings)

            val tabs = viewModel(route = route, state = withGlaze()).loaded.tabs

            assertEquals("for $seasonings", listOf(listOf(RICE, RICE)), tabs.drop(1).map { tab -> tab.steps.map { it.recipeId } })
        }
    }

    @Test
    fun `finishing and timers carry the sides' seasonings`() = runTest(mainDispatcherRule.dispatcher) {
        val route = CookMode(recipeId = STEW, portions = 4, sideRecipeIds = listOf(RICE), sideSeasoningIds = listOf(GLAZE))
        val viewModel = viewModel(route = route, state = withGlaze())

        assertEquals(listOf(GLAZE), viewModel.markCookedRoute().sideSeasoningIds)
        viewModel.onStartTimer(tab = 0, step = 1, duration = viewModel.durations(step = 1).single())
        settle()
        assertEquals(listOf(GLAZE), timerScheduler.started.single().target?.sideSeasoningIds)
    }

    // ---- A planned meal ----

    @Test
    fun `a planned meal cooks its dishes at its portions`() = runTest(mainDispatcherRule.dispatcher) {
        val loaded = viewModel(route = CookMode(mealId = MEAL), state = planned(portions = 3)).loaded

        assertEquals(3, loaded.portions)
        assertEquals("600 g chicken", loaded.tabs.single().lines.single { it.lineId == CHICKEN_LINE }.text)
    }

    @Test
    fun `a planned meal ignores the route's recipe, portions and sides`() = runTest(mainDispatcherRule.dispatcher) {
        val route = CookMode(recipeId = SOUP, mealId = MEAL, portions = 8, seasoningId = RUB, sideRecipeIds = listOf(RICE))

        val loaded = viewModel(route = route, state = planned(portions = 3)).loaded

        assertEquals(3, loaded.portions)
        assertEquals(listOf(STEW), loaded.tabs.map { it.recipeId })
        assertTrue(loaded.tabs.single().seasonings.isEmpty())
    }

    @Test
    fun `finishing a planned meal goes to its Mark cooked`() = runTest(mainDispatcherRule.dispatcher) {
        val next = viewModel(route = CookMode(mealId = MEAL), state = planned()).markCookedRoute()

        assertEquals(MEAL, next.mealId)
        assertNull(next.recipeId)
        assertNull(next.portions)
    }

    // ---- A composed meal ----

    @Test
    fun `a recipe cooked with sides has a tab per dish, the main first`() = runTest(mainDispatcherRule.dispatcher) {
        val route = CookMode(recipeId = STEW, portions = 4, sideRecipeIds = listOf(SOUP, RICE))

        val loaded = viewModel(route = route, state = withRice()).loaded

        assertEquals("Stew & Soup & Rice", loaded.title)
        assertEquals(listOf(STEW, SOUP, RICE), loaded.tabs.map { it.recipeId })
        assertEquals(listOf(DishRole.MAIN, DishRole.SIDE, DishRole.SIDE), loaded.tabs.map { it.role })
        assertEquals(listOf(SHALLOT_LINE), loaded.tabs[1].lines.map { it.lineId })
        assertEquals(listOf("Rinse the rice.", "Steam it."), loaded.tabs[2].texts())
    }

    @Test
    fun `sides that are gone, repeated or not a main or side are dropped`() = runTest(mainDispatcherRule.dispatcher) {
        val route = CookMode(recipeId = STEW, sideRecipeIds = listOf(RICE, 999L, STEW, RICE, RUB))

        val loaded = viewModel(route = route, state = withRice()).loaded

        assertEquals(listOf(STEW, RICE), loaded.tabs.map { it.recipeId })
    }

    @Test
    fun `a planned meal with a side has a tab per dish`() = runTest(mainDispatcherRule.dispatcher) {
        val side = MealDish(id = 2, mealId = MEAL, recipeId = RICE, recipeName = "Rice", role = DishRole.SIDE)

        val loaded = viewModel(route = CookMode(mealId = MEAL), state = planned(extra = listOf(side))).loaded

        assertEquals(listOf(STEW, RICE), loaded.tabs.map { it.recipeId })
        assertEquals(listOf(3, 3), loaded.tabs.map { it.pageCount })
    }

    // ---- Seasoning first ----

    @Test
    fun `a rub's steps come first on the main's tab, its lines on the main's checklist`() = runTest(mainDispatcherRule.dispatcher) {
        val loaded = viewModel(route = CookMode(recipeId = STEW, portions = 4, seasoningId = RUB)).loaded

        assertEquals("Stew & Cajun rub", loaded.title)
        val tab = loaded.tabs.single()
        assertEquals(listOf("Mix the spices.", "Rub them in.", "Brown the chicken.", "Simmer 20 minutes."), tab.texts())
        assertEquals(listOf(RUB, RUB, STEW, STEW), tab.steps.map { it.recipeId })
        assertEquals(mapOf(RUB to CookSeasoning("Cajun rub", Seasoning.RUBBED)), tab.seasonings)
        assertTrue(105L in tab.lines.map { it.lineId })
    }

    @Test
    fun `a marinade's steps come first, flagged as a marinade`() = runTest(mainDispatcherRule.dispatcher) {
        recipes.extras.value += MARINADE to extras("Whisk the lemon and oil.")
        val state = CookFixtures.state(recipes = CookFixtures.recipesWithMarinade())

        val tab = viewModel(route = CookMode(recipeId = STEW, seasoningId = MARINADE), state = state).loaded.tabs.single()

        assertEquals(listOf(MARINADE, STEW, STEW), tab.steps.map { it.recipeId })
        assertEquals(mapOf(MARINADE to CookSeasoning("Lemon marinade", Seasoning.MARINATED)), tab.seasonings)
    }

    @Test
    fun `a planned meal's rub comes first`() = runTest(mainDispatcherRule.dispatcher) {
        val rub = MealDish(id = 2, mealId = MEAL, recipeId = RUB, recipeName = "Cajun rub", role = DishRole.SEASONING)

        val tab = viewModel(route = CookMode(mealId = MEAL), state = planned(extra = listOf(rub))).loaded.tabs.single()

        assertEquals(listOf(RUB, RUB, STEW, STEW), tab.steps.map { it.recipeId })
        assertTrue(105L in tab.lines.map { it.lineId })
    }

    @Test
    fun `a side's rub comes first on the side's tab, labelled as its Seasoning`() = runTest(mainDispatcherRule.dispatcher) {
        val side = MealDish(id = 2, mealId = MEAL, recipeId = RICE, recipeName = "Rice", role = DishRole.SIDE)
        val rub = MealDish(id = 3, mealId = MEAL, recipeId = RUB, recipeName = "Cajun rub", role = DishRole.SEASONING, forDishId = 2)

        val tabs = viewModel(route = CookMode(mealId = MEAL), state = planned(extra = listOf(side, rub))).loaded.tabs

        assertEquals(listOf(STEW, RICE), tabs.map { it.recipeId })
        val rice = tabs.last()
        assertEquals(RUB, rice.steps.first().recipeId)
        assertEquals(mapOf(RUB to CookSeasoning("Cajun rub", Seasoning.SEASONED)), rice.seasonings.filterKeys { it == RUB })
    }

    @Test
    fun `a seasoning's kind follows its type and what it goes with`() {
        assertEquals(Seasoning.RUBBED, seasoningKind(RecipeType.SPICE_RUB, RecipeType.MAIN))
        assertEquals(Seasoning.SEASONED, seasoningKind(RecipeType.SPICE_RUB, RecipeType.SIDE))
        assertEquals(Seasoning.MARINATED, seasoningKind(RecipeType.MARINADE, RecipeType.MAIN))
        assertEquals(Seasoning.GLAZED, seasoningKind(RecipeType.GLAZE, RecipeType.SIDE))
        assertEquals(Seasoning.DRESSED, seasoningKind(RecipeType.DRESSING, RecipeType.SIDE))
        assertEquals(Seasoning.NONE, seasoningKind(RecipeType.SIDE, null))
    }

    @Test
    fun `a made-ahead rub is one step to use it`() = runTest(mainDispatcherRule.dispatcher) {
        val state = CookFixtures.state(stock = CookFixtures.defaultStock() + CookFixtures.prepared(300, RUB, "Cajun rub"))

        val tab = viewModel(route = CookMode(recipeId = STEW, seasoningId = RUB), state = state).loaded.tabs.single()

        assertEquals(CookStep.UseMadeAhead(RUB), tab.steps.first())
        assertEquals(listOf(RUB, STEW, STEW), tab.steps.map { it.recipeId })
    }

    @Test
    fun `a rub cooked on its own has its own tab`() = runTest(mainDispatcherRule.dispatcher) {
        val tab = viewModel(route = CookMode(recipeId = RUB)).loaded.tabs.single()

        assertEquals(RUB, tab.recipeId)
        assertEquals(DishRole.SEASONING, tab.role)
        assertEquals(listOf("Mix the spices.", "Rub them in."), tab.texts())
        assertEquals(listOf(105L), tab.lines.map { it.lineId })
    }

    // ---- Substitutes ----

    @Test
    fun `a line a substitute covers shows it`() = runTest(mainDispatcherRule.dispatcher) {
        val line = viewModel(route = CookMode(recipeId = SOUP)).loaded.tabs.single().lines.single()

        val status = line.status as LineStatusView.Substitute
        assertEquals(BY_ONION, status.option.substitutionId)
        assertEquals(BY_ONION, line.substitute!!.options.first().substitutionId)
    }

    @Test
    fun `the substitute chosen on the recipe view is the one shown`() = runTest(mainDispatcherRule.dispatcher) {
        val route = CookMode(recipeId = SOUP, substitutes = RecipeDetailViewModel.encodeChosen(mapOf(SHALLOT_LINE to BY_LEEK)))

        val line = viewModel(route = route).loaded.tabs.single().lines.single()

        assertEquals(BY_LEEK, (line.status as LineStatusView.Substitute).option.substitutionId)
    }

    // ---- Latest note ----

    @Test
    fun `each tab shows its dish's latest note`() = runTest(mainDispatcherRule.dispatcher) {
        recipes.extras.value += STEW to extras(
            "Brown the chicken.",
            notes = listOf(note(2, STEW, "Less salt", daysAgo = 1), note(1, STEW, "More garlic", daysAgo = 10)),
        )
        val route = CookMode(recipeId = STEW, sideRecipeIds = listOf(RICE))

        val tabs = viewModel(route = route, state = withRice()).loaded.tabs

        assertEquals("Less salt", tabs[0].latestNote!!.text)
        assertEquals(TODAY.minusDays(1), tabs[0].latestNote!!.addedOn)
        assertNull(tabs[1].latestNote)
    }

    @Test
    fun `a note follows when it is added`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        assertNull(viewModel.loaded.tabs.single().latestNote)

        recipes.extras.value += STEW to extras("Brown the chicken.", notes = listOf(note(1, STEW, "Less salt", daysAgo = 0)))

        assertEquals("Less salt", viewModel.loaded.tabs.single().latestNote!!.text)
    }

    // ---- Ticked, tab and page ----

    @Test
    fun `ticks, the tab and each tab's page are kept across a new view model`() = runTest(mainDispatcherRule.dispatcher) {
        val route = CookMode(recipeId = STEW, sideRecipeIds = listOf(RICE))
        val handle = handleOf(route)
        val first = viewModel(route = route, state = withRice(), handle = handle)
        settle()
        first.onTickedChange(CHICKEN_LINE, true)
        first.onTickedChange(TOMATO_LINE, true)
        first.onTickedChange(TOMATO_LINE, false)
        first.onPageChange(2)
        first.onTabChange(1)
        settle()
        first.onPageChange(1)

        val loaded = viewModel(route = route, state = withRice(), handle = handle).loaded

        assertEquals(setOf(CHICKEN_LINE), loaded.ticked)
        assertEquals(1, loaded.tab)
        assertEquals(listOf(2, 1), loaded.tabs.map { it.page })
    }

    @Test
    fun `a tab or page past the end is clamped`() = runTest(mainDispatcherRule.dispatcher) {
        val handle = handleOf(CookMode(recipeId = STEW)).apply {
            set(CookModeViewModel.TAB_KEY, 5)
            set(CookModeViewModel.PAGES_KEY, longArrayOf(STEW, 9))
        }

        val viewModel = viewModel(handle = handle)
        val loaded = viewModel.loaded
        viewModel.onPageChange(7)

        assertEquals(0, loaded.tab)
        assertEquals(2, loaded.tabs.single().page)
        assertEquals(2, viewModel.loaded.tabs.single().page)
    }

    // ---- Leaving ----

    @Test
    fun `a recipe that is gone leaves`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        viewModel.loaded

        kitchen.state.value = CookFixtures.state(recipes = CookFixtures.recipesWithMarinade().filter { it.id != STEW })

        assertSame(CookModeUiState.Gone, viewModel.state)
    }

    @Test
    fun `a planned meal that is cooked leaves`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = CookMode(mealId = MEAL), state = planned())
        viewModel.loaded

        kitchen.state.value = planned(status = MealStatus.COOKED)

        assertSame(CookModeUiState.Gone, viewModel.state)
    }

    @Test
    fun `a planned meal that doesn't exist leaves`() = runTest(mainDispatcherRule.dispatcher) {
        assertSame(CookModeUiState.Gone, viewModel(route = CookMode(mealId = 999L)).state)
    }

    @Test
    fun `it loads once the kitchen does`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(state = null)
        assertSame(CookModeUiState.Loading, viewModel.state)

        kitchen.state.value = CookFixtures.state()

        assertEquals(STEW, viewModel.loaded.tabs.single().recipeId)
    }

    @Test
    fun `a side deleted meanwhile drops out`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = CookMode(recipeId = STEW, sideRecipeIds = listOf(RICE)), state = withRice())
        assertEquals(2, viewModel.loaded.tabs.size)

        kitchen.state.value = CookFixtures.state()

        assertEquals(listOf(STEW), viewModel.loaded.tabs.map { it.recipeId })
        assertEquals("Stew", viewModel.loaded.title)
    }

    // ---- Step timers (#47 AC4) ----

    /** Step [step] of tab [tab]'s durations. */
    private fun CookModeViewModel.durations(tab: Int = 0, step: Int) = (loaded.tabs[tab].steps[step] as CookStep.Text).durations

    @Test
    fun `tapping a duration starts a timer labelled with the dish, carrying the route`() = runTest(mainDispatcherRule.dispatcher) {
        val route = CookMode(recipeId = STEW, portions = 4, substitutes = longArrayOf(BY_ONION), sideRecipeIds = listOf(RICE))
        val viewModel = viewModel(route = route, state = withRice())

        viewModel.onStartTimer(tab = 0, step = 1, duration = viewModel.durations(step = 1).single())
        settle()

        val timer = timerScheduler.started.single()
        assertEquals("Stew · 20 minutes", timer.label)
        assertEquals(1200L, timer.seconds)
        assertEquals(CookTimerTarget(recipeId = STEW, portions = 4, substitutes = listOf(BY_ONION), sideRecipeIds = listOf(RICE)), timer.target)
        assertEquals(listOf(CookTimerView(timer.id, "Stew · 20 minutes", t0.plusSeconds(1200))), viewModel.timers.value)
    }

    @Test
    fun `a range starts at its low end, labelled with the rub its step is from`() = runTest(mainDispatcherRule.dispatcher) {
        recipes.extras.value += RUB to extras("Mix the spices.", "Rest 10-15 min.")
        val viewModel = viewModel(route = CookMode(recipeId = STEW, seasoningId = RUB))
        val tab = viewModel.loaded.tabs.single()
        val step = tab.steps.indexOfFirst { it is CookStep.Text && it.text == "Rest 10-15 min." }

        viewModel.onStartTimer(tab = 0, step = step, duration = viewModel.durations(step = step).single())
        settle()

        val timer = timerScheduler.started.single()
        assertEquals("Cajun rub · 10-15 min", timer.label)
        assertEquals(600L, timer.seconds)
    }

    @Test
    fun `a planned meal's timer carries the meal`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = CookMode(mealId = MEAL), state = planned())

        viewModel.onStartTimer(tab = 0, step = 1, duration = viewModel.durations(step = 1).single())
        settle()

        assertEquals(CookTimerTarget(mealId = MEAL), timerScheduler.started.single().target)
    }

    @Test
    fun `a duration that isn't the step's starts nothing`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        val duration = viewModel.durations(step = 1).single()

        viewModel.onStartTimer(tab = 0, step = 0, duration = duration)
        viewModel.onStartTimer(tab = 3, step = 1, duration = duration)
        settle()

        assertTrue(timerScheduler.started.isEmpty())
    }

    @Test
    fun `cancelling a timer cancels it through the scheduler`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        viewModel.onStartTimer(tab = 0, step = 1, duration = viewModel.durations(step = 1).single())
        settle()
        val id = viewModel.timers.value.single().id

        viewModel.onCancelTimer(id)
        settle()

        assertEquals(listOf(id), timerScheduler.cancelled)
        assertTrue(viewModel.timers.value.isEmpty())
    }

    @Test
    fun `a timer drops once it ends, before its alarm clears it`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        viewModel.onStartTimer(tab = 0, step = 1, duration = viewModel.durations(step = 1).single())
        settle()

        testScheduler.advanceTimeBy(1_199_999)
        settle()
        assertEquals(1, viewModel.timers.value.size)

        testScheduler.advanceTimeBy(1)
        settle()
        assertTrue(viewModel.timers.value.isEmpty())
        assertEquals(1, timerStore.all().size)
    }

    @Test
    fun `the exact-alarm prompt shows once, only when exact alarms are off`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        val duration = viewModel.durations(step = 1).single()

        viewModel.onStartTimer(tab = 0, step = 1, duration = duration)
        settle()
        assertFalse(viewModel.exactPrompt.value)

        timerScheduler.exact = false
        viewModel.onStartTimer(tab = 0, step = 1, duration = duration)
        settle()
        assertTrue(viewModel.exactPrompt.value)

        viewModel.onExactPromptAnswered()
        settle()
        assertFalse(viewModel.exactPrompt.value)
        viewModel.onStartTimer(tab = 0, step = 1, duration = duration)
        settle()
        assertFalse(viewModel.exactPrompt.value)
    }

    @Test
    fun `allowing notifications sets the running timers again, so their countdowns show`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()

        viewModel.onNotificationsAllowed()
        settle()

        assertEquals(1, timerScheduler.reschedules)
    }

    // ---- Changing the seasoning before starting (#389) ----

    private val jerk = 9L

    /** The stew is rubbed, with the Cajun rub and a Jerk rub to choose from. */
    private fun rubbed(meals: List<Meal> = emptyList(), mealDishes: List<MealDish> = emptyList(), planSlots: List<PlanSlot> = emptyList()): KitchenState {
        recipes.extras.value += jerk to extras("Mix the jerk spices.")
        val base = CookFixtures.state().snapshot.recipes
        val recipes = base.map { if (it.id == STEW) it.copy(seasoning = Seasoning.RUBBED) else it } + recipe(jerk, "Jerk rub", RecipeType.SPICE_RUB, 1)
        return CookFixtures.state(recipes = recipes, meals = meals, mealDishes = mealDishes, planSlots = planSlots)
    }

    @Test
    fun `off the plan the checklist shows the rub, and a change is cooked with and carried to Mark cooked`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = CookMode(recipeId = STEW, portions = 4, seasoningId = RUB), state = rubbed())
        assertEquals(SeasoningUi(Seasoning.RUBBED, RUB, "Cajun rub", STEW), viewModel.loaded.tabs.single().seasoning)

        viewModel.onOpenSeasoningPicker(STEW)
        assertEquals(setOf(RUB, jerk), viewModel.loaded.seasoningPicker!!.options.map { it.recipeId }.toSet())
        viewModel.onChooseSeasoning(jerk)

        val tab = viewModel.loaded.tabs.single()
        assertNull(viewModel.loaded.seasoningPicker)
        assertEquals(SeasoningUi(Seasoning.RUBBED, jerk, "Jerk rub", STEW), tab.seasoning)
        assertEquals("Mix the jerk spices.", tab.texts().first())
        assertEquals(jerk, viewModel.markCookedRoute().seasoningId)

        viewModel.onOpenSeasoningPicker(STEW)
        viewModel.onChooseSeasoning(null)

        assertEquals(SeasoningUi(Seasoning.RUBBED, null, null, STEW, noneChosen = true), viewModel.loaded.tabs.single().seasoning)
        assertNull(viewModel.markCookedRoute().seasoningId)
        assertTrue(plans.calls.isEmpty())
    }

    @Test
    fun `a planned meal's rub is changed on the meal`() = runTest(mainDispatcherRule.dispatcher) {
        val (meal, dish, slot) = CookFixtures.plannedStew(MEAL, 3)
        val viewModel = viewModel(route = CookMode(mealId = MEAL), state = rubbed(listOf(meal), listOf(dish), listOf(slot)))
        assertEquals(SeasoningUi(Seasoning.RUBBED, null, null, STEW), viewModel.loaded.tabs.single().seasoning)

        viewModel.onOpenSeasoningPicker(STEW)
        viewModel.onChooseSeasoning(jerk)
        settle()

        assertEquals(listOf(listOf<Any>("setSeasoning", MEAL, jerk)), plans.calls)
        assertNull(viewModel.markCookedRoute().seasoningId)
    }

    @Test
    fun `an unseasoned dish has no seasoning row`() = runTest(mainDispatcherRule.dispatcher) {
        assertNull(viewModel().loaded.tabs.single().seasoning)
    }

    // ---- Start times, reminders and the cook session (#395) ----

    private fun minutes(n: Long): Instant = t0.plus(Duration.ofMinutes(n))

    /** The stew (10 + 50 min), rice (5 + 20) and a glaze (5), with [stock]. */
    private fun timed(stock: List<InventoryItem>? = null) = CookFixtures.state(
        stock = stock,
        recipes = listOf(
            recipe(STEW, "Stew", RecipeType.MAIN, 2).copy(prepMinutes = 10, cookMinutes = 50),
            recipe(RUB, "Cajun rub", RecipeType.SPICE_RUB, 1),
            recipe(SOUP, "Soup", RecipeType.MAIN, 2),
            recipe(RICE, "Rice", RecipeType.SIDE, 2).copy(prepMinutes = 5, cookMinutes = 20),
            recipe(GLAZE, "Honey butter glaze", RecipeType.GLAZE, 2).copy(prepMinutes = 5),
        ),
    )

    /** The stew with rice off the plan, to eat at [eatAt]. */
    private fun stewAndRice(eatAt: Instant? = minutes(90), sideSeasoningIds: List<Long> = emptyList()) =
        CookMode(recipeId = STEW, portions = 4, sideRecipeIds = listOf(RICE), sideSeasoningIds = sideSeasoningIds, eatAt = eatAt?.toEpochMilli())

    private val CookModeViewModel.startTimes: StartTimesView get() = loaded.startTimes!!

    private val key = "cook:$STEW:$RICE"

    private val stored get() = sessions.stored.value[key]

    @Test
    fun `several dishes start so they're ready together, with a reminder at each later start`() = runTest(mainDispatcherRule.dispatcher) {
        reminders.exact = false
        val viewModel = viewModel(route = stewAndRice(), state = timed())

        val strip = viewModel.startTimes
        assertEquals(minutes(90), strip.readyAt)
        assertFalse(strip.shifted)
        assertEquals(listOf(STEW to minutes(30), RICE to minutes(65)), strip.dishes.map { it.recipeId to it.startAt })
        assertEquals(listOf(0, 1), strip.dishes.map { it.tab })
        assertEquals(listOf(60, 25), strip.dishes.map { it.minutes })
        val session = stored!!
        assertEquals(t0, session.startedAt)
        assertEquals(minutes(90), session.eatAt)
        assertEquals(listOf(minutes(30) to listOf("Stew"), minutes(65) to listOf("Rice")), session.reminders.map { it.at to it.dishes })
        assertEquals(listOf(STEW, RICE), session.reminders.map { it.recipeId })
        assertTrue(viewModel.exactPrompt.value)
    }

    @Test
    fun `a single dish has no strip, no session and no reminders`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = CookMode(recipeId = STEW, portions = 4, eatAt = minutes(90).toEpochMilli()), state = timed())

        assertNull(viewModel.loaded.startTimes)
        assertTrue(sessions.stored.value.isEmpty())
        assertTrue(reminders.replaced.isEmpty())
    }

    @Test
    fun `eating now starts the longest now and the meal is ready about later`() = runTest(mainDispatcherRule.dispatcher) {
        val strip = viewModel(route = stewAndRice(eatAt = t0), state = timed()).startTimes

        assertTrue(strip.shifted)
        assertEquals(minutes(60), strip.readyAt)
        assertEquals(listOf(t0, minutes(35)), strip.dishes.map { it.startAt })
        assertEquals(listOf(minutes(35)), stored!!.reminders.map { it.at })
    }

    @Test
    fun `a side's glaze adds its minutes to the side's`() = runTest(mainDispatcherRule.dispatcher) {
        val strip = viewModel(route = stewAndRice(sideSeasoningIds = listOf(GLAZE)), state = timed()).startTimes

        assertEquals(30, strip.of(RICE)!!.minutes)
        assertEquals(minutes(60), strip.of(RICE)!!.startAt)
    }

    @Test
    fun `a dish with no times asks how long it takes and starts with the first`() = runTest(mainDispatcherRule.dispatcher) {
        val route = CookMode(recipeId = STEW, portions = 4, sideRecipeIds = listOf(SOUP), eatAt = minutes(90).toEpochMilli())

        val soup = viewModel(route = route, state = timed()).startTimes.of(SOUP)!!

        assertTrue(soup.unknown)
        assertNull(soup.minutes)
        assertEquals(minutes(30), soup.startAt)
    }

    @Test
    fun `a side made ahead is only reheated`() = runTest(mainDispatcherRule.dispatcher) {
        val stock = CookFixtures.defaultStock() + CookFixtures.prepared(900, RICE, "Rice")

        val rice = viewModel(route = stewAndRice(), state = timed(stock)).startTimes.of(RICE)!!

        assertTrue(rice.madeAhead)
        assertEquals(StartTimes.REHEAT_MINUTES, rice.minutes)
        assertEquals(minutes(80), rice.startAt)
    }

    @Test
    fun `a planned meal of several dishes eats at its slot's meal time`() = runTest(mainDispatcherRule.dispatcher) {
        val (meal, dish, slot) = CookFixtures.plannedStew(MEAL, 2)
        val state = timed().let { base ->
            base.copy(
                snapshot = base.snapshot.copy(
                    settings = base.snapshot.settings.copy(dinnerTime = LocalTime.of(19, 30)),
                    meals = listOf(meal),
                    mealDishes = listOf(dish, MealDish(id = 99, mealId = MEAL, recipeId = RICE, recipeName = "Rice", role = DishRole.SIDE)),
                    planSlots = listOf(slot),
                ),
            )
        }

        val viewModel = viewModel(route = CookMode(mealId = MEAL), state = state)

        assertEquals(Instant.parse("2026-12-08T19:30:00Z"), stored(key = "meal:$MEAL")!!.eatAt)
        assertEquals(2, viewModel.startTimes.dishes.size)
    }

    private fun stored(key: String) = sessions.stored.value[key]

    @Test
    fun `reopening restores the eat time and the minutes changed`() = runTest(mainDispatcherRule.dispatcher) {
        val first = viewModel(route = stewAndRice(), state = timed())
        first.onDishMinutesChange(RICE, 40)
        settle()
        mainDispatcherRule.dispatcher.scheduler.advanceTimeBy(Duration.ofMinutes(10).toMillis())

        val again = viewModel(route = stewAndRice(), state = timed())

        assertEquals(t0, stored!!.startedAt)
        val rice = again.startTimes.of(RICE)!!
        assertTrue(rice.edited)
        assertEquals(40, rice.minutes)
        assertEquals(minutes(50), rice.startAt)
    }

    @Test
    fun `a new eat time from Compose starts a new session, cancelling the old reminders`() = runTest(mainDispatcherRule.dispatcher) {
        viewModel(route = stewAndRice(), state = timed()).onDishMinutesChange(RICE, 40)
        settle()

        val again = viewModel(route = stewAndRice(eatAt = minutes(120)), state = timed())

        assertEquals(listOf(key), reminders.cleared)
        assertEquals(minutes(120), stored!!.eatAt)
        assertEquals(25, again.startTimes.of(RICE)!!.minutes)
    }

    @Test
    fun `changing the eat time plans again from now and moves the reminders`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = stewAndRice(), state = timed())

        viewModel.onEatAtChange(LocalTime.of(23, 30))

        val strip = viewModel.startTimes
        assertEquals(minutes(90), strip.eatAt)
        viewModel.onEatAtChange(LocalTime.of(0, 0))
        assertEquals(Instant.parse("2026-12-13T00:00:00Z"), viewModel.startTimes.eatAt)
        assertEquals(listOf(minutes(60), minutes(95)), stored!!.reminders.map { it.at })
    }

    @Test
    fun `a dish's minutes plan the others again, and clearing them goes back to the recipe`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = stewAndRice(), state = timed())

        viewModel.onDishMinutesChange(STEW, 30)
        assertEquals(listOf(STEW to minutes(60), RICE to minutes(65)), viewModel.startTimes.dishes.map { it.recipeId to it.startAt })
        assertEquals(listOf(minutes(60), minutes(65)), stored!!.reminders.map { it.at })

        viewModel.onDishMinutesChange(STEW, null)
        assertEquals(minutes(30), viewModel.startTimes.of(STEW)!!.startAt)
        assertFalse(viewModel.startTimes.of(STEW)!!.edited)

        viewModel.onDishMinutesChange(STEW, -1)
        assertTrue(stored!!.minutes.isEmpty())
    }

    // ---- Plan it with AI (#396) ----

    private fun line(minutesBefore: Int, dish: String?, text: String) = AiCookPlanLine(minutesBefore, dish, text)

    /** Stew (D1) browned 70 minutes before, the oven on then too, rice (D2) at 25, served at 0. */
    private val aiLines = listOf(
        line(70, "D1", "Brown the chicken."),
        line(70, null, "Preheat the oven."),
        line(25, "D2", "Start the rice."),
        line(0, null, "Serve."),
    )

    @Test
    fun `Plan it with AI shows only when a cloud AI is set up, or only needs its notice`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = stewAndRice(), state = timed())
        assertFalse(viewModel.planWithAi.value.shown)

        ai.availability.value = AiAvailability.Available
        settle()
        assertTrue(viewModel.planWithAi.value.shown)

        ai.availability.value = AiAvailability.NeedsConsent
        settle()
        assertTrue(viewModel.planWithAi.value.shown)

        ai.availability.value = AiAvailability.Unavailable(AiAvailability.Reason.Offline)
        settle()
        assertFalse(viewModel.planWithAi.value.shown)
    }

    @Test
    fun `an AI plan replaces the start times and their reminders, lines at one moment sharing one`() = runTest(mainDispatcherRule.dispatcher) {
        ai.availability.value = AiAvailability.Available
        ai.cookPlanLines = AiResult.Success(aiLines)
        val viewModel = viewModel(route = stewAndRice(), state = timed())

        viewModel.onPlanWithAi()
        settle()

        val request = ai.requests.single() as CookPlanRequest
        assertEquals(90, request.minutesUntilEat)
        assertEquals(listOf("D1" to "Stew", "D2" to "Rice"), request.dishes.map { it.ref to it.name })
        assertEquals(listOf("Brown the chicken.", "Simmer 20 minutes."), request.dishes[0].steps)
        val plan = viewModel.startTimes.ai!!
        assertEquals(minutes(90), plan.readyAt)
        assertFalse(plan.shifted)
        assertEquals(
            listOf(
                Triple(minutes(20), "Brown the chicken.", 0),
                Triple(minutes(20), "Preheat the oven.", null),
                Triple(minutes(65), "Start the rice.", 1),
                Triple(minutes(90), "Serve.", null),
            ),
            plan.lines.map { Triple(it.at, it.text, it.tab) },
        )
        assertEquals("Rice", plan.lines[2].dishName)
        assertEquals(setOf(0, 1), viewModel.startTimes.laterTabs(t0))
        assertEquals(
            listOf(
                Triple(minutes(20), "Brown the chicken. · Preheat the oven.", STEW),
                Triple(minutes(65), "Start the rice.", RICE),
                Triple(minutes(90), "Serve.", null),
            ),
            stored!!.reminders.map { Triple(it.at, it.text, it.recipeId) },
        )
        assertFalse(viewModel.planWithAi.value.asking)
        assertFalse(viewModel.planWithAi.value.failed)
    }

    @Test
    fun `Back to simple start times brings back their reminders`() = runTest(mainDispatcherRule.dispatcher) {
        ai.availability.value = AiAvailability.Available
        ai.cookPlanLines = AiResult.Success(aiLines)
        val viewModel = viewModel(route = stewAndRice(), state = timed())
        viewModel.onPlanWithAi()
        settle()

        viewModel.onBackToSimpleTimes()
        settle()

        assertNull(viewModel.startTimes.ai)
        assertNull(stored!!.aiPlan)
        assertEquals(listOf(minutes(30) to listOf("Stew"), minutes(65) to listOf("Rice")), stored!!.reminders.map { it.at to it.dishes })
        assertTrue(stored!!.reminders.all { it.text == null })
    }

    @Test
    fun `no usable AI plan keeps the simple start times and says so`() = runTest(mainDispatcherRule.dispatcher) {
        ai.availability.value = AiAvailability.Available
        ai.cookPlanLines = AiResult.Success(listOf(line(30, "D9", "Start the soup."), line(-5, "D1", "Rest the stew.")))
        val viewModel = viewModel(route = stewAndRice(), state = timed())
        val before = stored!!.reminders

        viewModel.onPlanWithAi()
        settle()

        assertTrue(viewModel.planWithAi.value.failed)
        assertNull(viewModel.startTimes.ai)
        assertNull(stored!!.aiPlan)
        assertEquals(before, stored!!.reminders)

        ai.cookPlanLines = AiResult.Failed(AiFailure.BadOutput)
        viewModel.onPlanWithAi()
        settle()
        assertTrue(viewModel.planWithAi.value.failed)
        assertNull(stored!!.aiPlan)
        assertEquals(2, ai.requests.size)
    }

    @Test
    fun `an AI plan that would start before now moves later and is ready about then`() = runTest(mainDispatcherRule.dispatcher) {
        ai.availability.value = AiAvailability.Available
        ai.cookPlanLines = AiResult.Success(
            listOf(line(120, null, "Preheat the oven."), line(60, "D1", "Brown the chicken."), line(25, "D2", "Start the rice.")),
        )
        val viewModel = viewModel(route = stewAndRice(), state = timed())

        viewModel.onPlanWithAi()
        settle()

        val plan = viewModel.startTimes.ai!!
        assertTrue(plan.shifted)
        assertEquals(minutes(120), plan.readyAt)
        assertEquals(listOf(t0, minutes(60), minutes(95)), plan.lines.map { it.at })
        assertEquals(minutes(120), viewModel.startTimes.shownReadyAt)
    }

    @Test
    fun `Gemini's notice shows before the first plan, and accepting it asks`() = runTest(mainDispatcherRule.dispatcher) {
        ai.availability.value = AiAvailability.NeedsConsent
        ai.cookPlanLines = AiResult.Success(aiLines)
        val viewModel = viewModel(route = stewAndRice(), state = timed())

        viewModel.onPlanWithAi()
        settle()
        assertTrue(viewModel.planWithAi.value.notice)
        assertTrue(ai.requests.isEmpty())

        viewModel.onAiNoticeDismiss()
        settle()
        assertFalse(viewModel.planWithAi.value.notice)
        assertTrue(ai.requests.isEmpty())

        viewModel.onPlanWithAi()
        settle()
        viewModel.onAiNoticeAccept()
        settle()

        assertFalse(viewModel.planWithAi.value.notice)
        assertEquals(1, ai.requests.size)
        assertEquals(4, viewModel.startTimes.ai!!.lines.size)
    }

    @Test
    fun `changing the eat time times the AI plan again`() = runTest(mainDispatcherRule.dispatcher) {
        ai.availability.value = AiAvailability.Available
        ai.cookPlanLines = AiResult.Success(aiLines)
        val viewModel = viewModel(route = stewAndRice(), state = timed())
        viewModel.onPlanWithAi()
        settle()

        viewModel.onEatAtChange(LocalTime.of(0, 0))
        settle()

        val plan = viewModel.startTimes.ai!!
        assertEquals(minutes(120), plan.readyAt)
        assertEquals(listOf(minutes(50), minutes(50), minutes(95), minutes(120)), plan.lines.map { it.at })
        assertEquals(listOf(minutes(50), minutes(95), minutes(120)), stored!!.reminders.map { it.at })
    }

    @Test
    fun `Stop cooking ends the session and its reminders, and it doesn't start again`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = stewAndRice(), state = timed())

        viewModel.onStopCooking()
        settle()
        viewModel.onTabChange(1)
        settle()

        assertEquals(listOf(key), reminders.cleared)
        assertNull(stored)
    }

    @Test
    fun `Done ends the session`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = stewAndRice(), state = timed())

        viewModel.markCookedRoute()
        settle()

        assertNull(stored)
    }

    @Test
    fun `a reminder's tap shows its dish's tab, once`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = stewAndRice(), state = timed())

        sessions.update(key) { it?.copy(openTab = RICE) }

        assertEquals(1, viewModel.loaded.tab)
        assertNull(stored!!.openTab)
        viewModel.onTabChange(0)
        assertEquals(0, viewModel.loaded.tab)
    }

    @Test
    fun `a side's seasoning changed here goes with a timer and the session, so they reopen with it (#402)`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = stewAndRice(), state = timed())
        viewModel.onOpenSeasoningPicker(RICE)
        viewModel.onChooseSeasoning(GLAZE)
        settle()

        viewModel.onStartTimer(tab = 0, step = 1, duration = viewModel.durations(step = 1).single())
        settle()

        val expected = CookTimerTarget(recipeId = STEW, portions = 4, sideRecipeIds = listOf(RICE), sideSeasoningIds = listOf(GLAZE), eatAt = minutes(90).toEpochMilli())
        assertEquals(expected, timerScheduler.started.single().target)
        assertEquals(expected, stored!!.target)
    }
}
