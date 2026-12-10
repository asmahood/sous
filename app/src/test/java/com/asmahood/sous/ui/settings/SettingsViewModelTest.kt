package com.asmahood.sous.ui.settings

import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class SettingsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeSettingsRepository(Settings(dinnerPortions = 4))
    private val viewModel by lazy { SettingsViewModel(repository) }

    private val saved get() = repository.settings.value
    private val shown get() = (viewModel.uiState.value as SettingsUiState.Loaded).settings

    private fun runWithState(block: suspend CoroutineScope.() -> Unit) = runTest {
        val collector = launch(mainDispatcherRule.dispatcher) { viewModel.uiState.collect {} }
        block()
        collector.cancel()
    }

    @Test
    fun `shows the saved settings`() = runWithState {
        assertEquals(saved, shown)
    }

    @Test
    fun `shows a change saved elsewhere`() = runWithState {
        repository.settings.update { it.copy(lunchPortions = 3) }
        assertEquals(3, shown.lunchPortions)
    }

    @Test
    fun `steppers save each step at once`() = runWithState {
        viewModel.onStep(StepperSetting.DINNER_PORTIONS, 1)
        viewModel.onStep(StepperSetting.LUNCH_PORTIONS, 1)
        viewModel.onStep(StepperSetting.USE_SOON_WINDOW, 1)
        viewModel.onStep(StepperSetting.MAX_LEFTOVER_DAYS, -1)

        assertEquals(5, saved.dinnerPortions)
        assertEquals(2, saved.lunchPortions)
        assertEquals(3, saved.useSoonWindowDays)
        assertEquals(1, saved.maxLeftoverDays)
        assertEquals(saved, shown)
    }

    @Test
    fun `steppers stop at the ends of their range`() = runWithState {
        repository.settings.update {
            it.copy(dinnerPortions = 20, lunchPortions = 1, useSoonWindowDays = 1, maxLeftoverDays = 7)
        }
        viewModel.onStep(StepperSetting.DINNER_PORTIONS, 1)
        viewModel.onStep(StepperSetting.LUNCH_PORTIONS, -1)
        viewModel.onStep(StepperSetting.USE_SOON_WINDOW, -1)
        viewModel.onStep(StepperSetting.MAX_LEFTOVER_DAYS, 1)

        assertEquals(20, saved.dinnerPortions)
        assertEquals(1, saved.lunchPortions)
        assertEquals(1, saved.useSoonWindowDays)
        assertEquals(7, saved.maxLeftoverDays)
    }

    @Test
    fun `quick steps while a save is in flight all count`() = runWithState {
        repository.writesOpen.value = false
        repeat(3) { viewModel.onStep(StepperSetting.DINNER_PORTIONS, 1) }
        viewModel.onToggleWeekendDay(DayOfWeek.FRIDAY)
        viewModel.onToggleWeekendDay(DayOfWeek.SUNDAY)
        repository.writesOpen.value = true

        assertEquals(7, saved.dinnerPortions)
        assertEquals(setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY), saved.weekendDays)
    }

    @Test
    fun `dinner time saves`() = runWithState {
        viewModel.onDinnerTimeChange(LocalTime.of(19, 30))
        assertEquals(LocalTime.of(19, 30), saved.dinnerTime)
    }

    @Test
    fun `cook-time limits save, and No limit saves null`() = runWithState {
        viewModel.onMaxCookWeeknightChange(null)
        viewModel.onMaxCookWeekendChange(90)

        assertNull(saved.maxCookMinutesWeeknight)
        assertEquals(90, saved.maxCookMinutesWeekend)
    }

    @Test
    fun `toggling a weekend day adds or removes it`() = runWithState {
        viewModel.onToggleWeekendDay(DayOfWeek.SATURDAY)
        assertEquals(setOf(DayOfWeek.SUNDAY), saved.weekendDays)
        viewModel.onToggleWeekendDay(DayOfWeek.SUNDAY)
        assertEquals(emptySet<DayOfWeek>(), saved.weekendDays)
        viewModel.onToggleWeekendDay(DayOfWeek.FRIDAY)
        assertEquals(setOf(DayOfWeek.FRIDAY), saved.weekendDays)
    }
}
