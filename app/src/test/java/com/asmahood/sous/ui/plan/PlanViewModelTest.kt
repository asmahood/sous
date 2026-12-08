package com.asmahood.sous.ui.plan

import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PlanViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val plan = FakePlanRepository()
    private val kitchen = FakeKitchenStateRepository()
    private val days = MutableStateFlow(TODAY)
    private val viewModel by lazy { PlanViewModel(plan, kitchen, DayTicker { days }, mainDispatcherRule.dispatcher) }

    private fun runWithState(block: suspend CoroutineScope.() -> Unit) = runTest {
        val collector = launch(mainDispatcherRule.dispatcher) { viewModel.uiState.collect {} }
        block()
        collector.cancel()
    }

    private val week get() = viewModel.uiState.value as PlanUiState.Week

    @Test
    fun `loading until the kitchen state is computed`() = runWithState {
        assertEquals(PlanUiState.Loading, viewModel.uiState.value)

        kitchen.state.value = PlanFixture().kitchen()

        assertEquals(TODAY, week.today)
        assertEquals(PlanViewModel.INITIAL_WEEKS, week.weeks.size)
        assertTrue(week.canLoadMore)
        assertEquals(listOf(TODAY to TODAY.plusDays(27)), plan.ranges)
    }

    @Test
    fun `a plan change shows straight away`() = runWithState {
        kitchen.state.value = PlanFixture().kitchen()
        val fixture = PlanFixture().apply {
            meal(1, "Chili")
            cook(1, 1, DINNER)
        }

        plan.entries.value = fixture.entries()

        assertEquals(listOf("Chili"), (week.weeks[0].days[1].dinner as SlotUi.Cook).dishes)
    }

    @Test
    fun `the weeks move on when the day changes`() = runWithState {
        kitchen.state.value = PlanFixture().kitchen()

        days.value = TODAY.plusDays(1)

        assertEquals(TODAY.plusDays(1), week.today)
        assertEquals(TODAY.plusDays(1), week.weeks[0].start)
        assertEquals(TODAY.plusDays(1) to TODAY.plusDays(28), plan.ranges.last())
    }

    @Test
    fun `loading more widens the range by four weeks, up to a year`() = runWithState {
        kitchen.state.value = PlanFixture().kitchen()

        viewModel.onLoadMore()

        assertEquals(8, week.weeks.size)
        assertEquals(TODAY to TODAY.plusDays(55), plan.ranges.last())

        repeat(20) { viewModel.onLoadMore() }

        assertEquals(PlanViewModel.MAX_WEEKS, week.weeks.size)
        assertFalse(week.canLoadMore)
    }

    @Test
    fun `loading more before anything has loaded does nothing`() = runWithState {
        viewModel.onLoadMore()
        kitchen.state.value = PlanFixture().kitchen()

        assertEquals(PlanViewModel.INITIAL_WEEKS, week.weeks.size)
    }
}
