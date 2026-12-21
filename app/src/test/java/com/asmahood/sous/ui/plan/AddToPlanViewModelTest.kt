package com.asmahood.sous.ui.plan

import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.navigation.AddMeal
import com.asmahood.sous.ui.navigation.AddToPlan
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import com.asmahood.sous.ui.today.recipe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import com.asmahood.sous.testing.LocaleRule
import java.util.Locale
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class AddToPlanViewModelTest {

    /** Weeks start on Monday: next week ends on Sun 20 Dec, 12 days after TODAY. */
    @get:Rule
    val localeRule = LocaleRule(Locale.UK)


    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val fakePlan = FakePlanRepository()
    private val kitchen = FakeKitchenStateRepository()
    private val fixture = PlanFixture()
    private val days = MutableStateFlow(TODAY)

    private val recipes = listOf(
        recipe(100, "Chili"),
        recipe(200, "Rice", RecipeType.SIDE),
        recipe(300, "Lemon marinade", RecipeType.MARINADE),
    )

    private var recipeId = 100L

    /** The route, when it's more than [recipeId] (a composed meal's). */
    private var route: AddToPlan? = null
    private val subject by lazy {
        AddToPlanViewModel(route ?: AddToPlan(recipeId), fakePlan, kitchen, DayTicker { days }, mainDispatcherRule.dispatcher)
    }

    /** The ViewModel, once the work queued so far has run, so a read sees the last change. */
    private val viewModel get() = settle().let { subject }

    /** The plan fake, likewise: the ranges it was asked for after the work queued so far. */
    private val plan get() = settle().let { fakePlan }

    private val loaded get() = viewModel.uiState.value as AddToPlanUiState.Loaded

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private fun runWithState(recipeId: Long = 100, block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        this@AddToPlanViewModelTest.recipeId = recipeId
        kitchen.state.value = fixture.kitchen(recipes = recipes)
        fakePlan.entries.value = fixture.entries()
        val collector = launch { subject.uiState.collect {} }
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `loading until the kitchen state is computed`() = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        try {
            testScheduler.runCurrent()

            assertEquals(AddToPlanUiState.Loading, viewModel.uiState.value)
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `slots from today through the end of next week for the recipe`() {
        fixture.meal(1, "Beef stew")
        fixture.cook(1, 1, DINNER)
        runWithState {
            assertEquals("Chili", loaded.recipeName)
            assertEquals(TODAY, loaded.today)
            assertEquals(13, loaded.days.size)
            assertEquals(TODAY.plusDays(12), loaded.days.last().date)
            assertEquals(listOf(TODAY to TODAY.plusDays(12)), plan.ranges)
            assertEquals(SlotChoice.Taken(ref(1, DINNER), Occupant.Cook(listOf("Beef stew"))), loaded.days[1].dinner)
        }
    }

    @Test
    fun `the slots follow the plan as it changes`() {
        runWithState {
            assertEquals(SlotChoice.Open(ref(0, DINNER)), loaded.days[0].dinner)

            fixture.skip(0, DINNER)
            fakePlan.entries.value = fixture.entries()

            assertEquals(SlotChoice.Taken(ref(0, DINNER), Occupant.Skip), loaded.days[0].dinner)
        }
    }

    @Test
    fun `the days move on at midnight`() {
        runWithState {
            days.value = TODAY.plusDays(1)

            assertEquals(TODAY.plusDays(1), loaded.today)
            assertEquals(TODAY.plusDays(1), loaded.days.first().date)
            assertEquals(TODAY.plusDays(12), loaded.days.last().date)
        }
    }

    @Test
    fun `a new week brings a new next week`() {
        runWithState {
            days.value = TODAY.plusDays(6) // Mon 14 Dec

            assertEquals(14, loaded.days.size)
            assertEquals(TODAY.plusDays(19), loaded.days.last().date)
        }
    }

    @Test
    fun `a deleted recipe is gone`() {
        runWithState(recipeId = 999) {
            assertEquals(AddToPlanUiState.Gone, viewModel.uiState.value)
        }
    }

    @Test
    fun `a rub or marinade can't be planned on its own, so it is gone`() {
        runWithState(recipeId = 300) {
            assertEquals(AddToPlanUiState.Gone, viewModel.uiState.value)
        }
    }

    @Test
    fun `an open slot opens Add meal with a main as the main`() {
        runWithState {
            assertEquals(AddMeal(ref(2, LUNCH), recipeId = 100), viewModel.addMealFor(ref(2, LUNCH)))
        }
    }

    @Test
    fun `an open slot opens Add meal with a side as a side, with no main`() {
        runWithState(recipeId = 200) {
            assertEquals(AddMeal(ref(0, DINNER), sideRecipeIds = listOf(200)), viewModel.addMealFor(ref(0, DINNER)))
        }
    }

    @Test
    fun `a composed meal opens Add meal with its sides, portions and rub or marinade`() {
        route = AddToPlan(100, sideRecipeIds = listOf(200), portions = 6, seasoningId = 300, seasoningChosen = true)
        runWithState {
            assertEquals(
                AddMeal(ref(2, LUNCH), recipeId = 100, sideRecipeIds = listOf(200), portions = 6, seasoningId = 300, seasoningChosen = true),
                viewModel.addMealFor(ref(2, LUNCH)),
            )
        }
    }

    @Test
    fun `a composed meal with None this time carries the choice through`() {
        route = AddToPlan(100, seasoningId = null, seasoningChosen = true)
        runWithState {
            val addMeal = viewModel.addMealFor(ref(0, DINNER))!!
            assertTrue(addMeal.seasoningChosen)
            assertNull(addMeal.seasoningId)
        }
    }

    @Test
    fun `a taken slot, or one not shown, opens nothing`() {
        fixture.skip(0, DINNER)
        runWithState {
            assertNull(viewModel.addMealFor(ref(0, DINNER)))
            assertNull(viewModel.addMealFor(ref(21, DINNER)))
            assertNull(viewModel.addMealFor(ref(-1, DINNER)))
        }
    }

    @Test
    fun `nothing opens while loading`() = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        try {
            testScheduler.runCurrent()

            assertNull(viewModel.addMealFor(ref(0, DINNER)))
        } finally {
            collector.cancel()
        }
    }
}
