package com.asmahood.sous.ui.stats

import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.engine.stats.StatsPeriod
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(SousJUnitRunner::class)
class StatsViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val repository = FakeStatsRepository()

    private fun runSubscribed(
        handle: SavedStateHandle = SavedStateHandle(),
        block: suspend TestScope.(StatsViewModel) -> Unit,
    ) = runTest(main.dispatcher) {
        val viewModel = StatsViewModel(repository, handle)
        val job = launch { viewModel.uiState.collect {} }
        runCurrent()
        block(viewModel)
        job.cancel()
    }

    @Test
    fun `both cards load until the repository emits`() = runSubscribed { viewModel ->
        assertEquals(StatsUiState(StatsPeriod.WEEK, StatsSection.Loading, StatsSection.Loading), viewModel.uiState.value)
    }

    @Test
    fun `shows the week's waste and the month's variety`() = runSubscribed { viewModel ->
        val waste = wasteSummary(current = periodWaste(items = 2))
        val variety = varietySummary(current = periodVariety(recipes = listOf("Tacos")))
        repository.waste.getValue(StatsPeriod.WEEK).value = waste
        repository.variety.value = variety
        runCurrent()

        assertEquals(StatsUiState(StatsPeriod.WEEK, StatsSection.Content(waste), StatsSection.Content(variety)), viewModel.uiState.value)
        assertEquals(listOf(StatsPeriod.WEEK), repository.requested)
    }

    @Test
    fun `switching to month reads the month's waste`() = runSubscribed { viewModel ->
        repository.waste.getValue(StatsPeriod.WEEK).value = wasteSummary(current = periodWaste(items = 1))
        val month = wasteSummary(period = StatsPeriod.MONTH, current = periodWaste(items = 9))
        repository.waste.getValue(StatsPeriod.MONTH).value = month
        runCurrent()

        viewModel.onPeriodChange(StatsPeriod.MONTH)
        runCurrent()

        assertEquals(StatsPeriod.MONTH, viewModel.uiState.value.period)
        assertEquals(StatsSection.Content(month), viewModel.uiState.value.waste)
        assertEquals(listOf(StatsPeriod.WEEK, StatsPeriod.MONTH), repository.requested)
    }

    @Test
    fun `the chosen period survives in saved state`() {
        val handle = SavedStateHandle()
        runSubscribed(handle) { first ->
            first.onPeriodChange(StatsPeriod.MONTH)
            runCurrent()

            val restored = StatsViewModel(repository, handle)
            assertEquals(StatsPeriod.MONTH, restored.uiState.value.period)
            val job = launch { restored.uiState.collect {} }
            runCurrent()
            assertEquals(StatsPeriod.MONTH, repository.requested.last())
            job.cancel()
        }
    }

    @Test
    fun `waste is empty when neither window has throw-outs or saves`() = runSubscribed { viewModel ->
        repository.waste.getValue(StatsPeriod.WEEK).value = wasteSummary()
        runCurrent()

        assertEquals(StatsSection.Empty, viewModel.uiState.value.waste)
    }

    @Test
    fun `none thrown out this week but some last week is a trend, not empty`() = runSubscribed { viewModel ->
        val summary = wasteSummary(previous = periodWaste(items = 3))
        repository.waste.getValue(StatsPeriod.WEEK).value = summary
        runCurrent()

        assertEquals(StatsSection.Content(summary), viewModel.uiState.value.waste)
    }

    @Test
    fun `saves alone are shown`() = runSubscribed { viewModel ->
        val summary = wasteSummary(current = periodWaste(saved = 1))
        repository.waste.getValue(StatsPeriod.WEEK).value = summary
        runCurrent()

        assertEquals(StatsSection.Content(summary), viewModel.uiState.value.waste)
    }

    @Test
    fun `leftover portions alone are shown`() = runSubscribed { viewModel ->
        val summary = wasteSummary(current = periodWaste(portions = 0.5))
        repository.waste.getValue(StatsPeriod.WEEK).value = summary
        runCurrent()

        assertEquals(StatsSection.Content(summary), viewModel.uiState.value.waste)
    }

    @Test
    fun `variety is empty with no cooks this month or last`() = runSubscribed { viewModel ->
        repository.variety.value = varietySummary()
        runCurrent()

        assertEquals(StatsSection.Empty, viewModel.uiState.value.variety)
    }

    @Test
    fun `cooks last month only still show variety`() = runSubscribed { viewModel ->
        val summary = varietySummary(previous = periodVariety(recipes = listOf("Tacos")))
        repository.variety.value = summary
        runCurrent()

        assertEquals(StatsSection.Content(summary), viewModel.uiState.value.variety)
    }
}
