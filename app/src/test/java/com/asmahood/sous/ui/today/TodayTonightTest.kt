package com.asmahood.sous.ui.today

import com.asmahood.sous.data.grocery.FakeGroceryAdds
import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.inventory.UseSoonList
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.kitchen.MutableClock
import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.kitchen.FakeInventoryRepository
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import com.asmahood.sous.ui.plan.FakePlanRepository
import com.asmahood.sous.ui.plan.PlanFixture
import com.asmahood.sous.ui.plan.TODAY
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Tonight card on Today (#189): which slot it shows, and when that changes. */
@RunWith(SousJUnitRunner::class)
class TodayTonightTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val kitchenState = FakeKitchenStateRepository()
    private val days = MutableStateFlow(TODAY)
    private val inventory = FakeInventoryRepository()
    private val settings = FakeSettingsRepository()
    private val ratings = FakeRatingRepository()
    private val fakePlan = GatedPlanRepository()
    private val clock = MutableClock(at(12, 0))
    private val fixture = PlanFixture()

    private val subject by lazy {
        TodayViewModel(
            kitchenState, SavedStateHandle(), inventory, DayTicker { days }, settings, ratings,
            mainDispatcherRule.dispatcher, fakePlan, clock, FakeDayRollover(), FakeGroceryAdds(), com.asmahood.sous.data.note.FakeCookNoteRepository(),
        )
    }

    /** The ViewModel, once the work queued so far has run, so a read sees the last change. */
    private val viewModel get() = settle().let { subject }

    /** The plan fake, likewise: the ranges it was asked for after the work queued so far. */
    private val plan get() = settle().let { fakePlan }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private fun at(hour: Int, minute: Int, date: LocalDate = TODAY) = date.atTime(hour, minute).toInstant(ZoneOffset.UTC)

    /** Runs [block] with Today subscribed at [clockAt] and every other card loaded empty. */
    private fun runWithState(clockAt: Instant = at(12, 0), block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        clock.now = clockAt
        inventory.useSoon(TODAY).emit(UseSoonList(emptyList(), emptyList()))
        inventory.useSoon(TODAY.plusDays(1)).emit(UseSoonList(emptyList(), emptyList()))
        inventory.inventory(null).emit(emptyList())
        ratings.unratedMeals.emit(emptyList())
        val collectors = listOf(
            launch { subject.uiState.collect {} },
            launch { subject.tonight.collect {} },
        )
        testScheduler.runCurrent()
        try {
            block()
            // Past dinner, so the dinner-time wait ends.
            clock.now = at(23, 0)
            testScheduler.advanceTimeBy(2.minutes)
        } finally {
            collectors.forEach { it.cancel() }
        }
    }

    /** Lunch: soup (meal 1); dinner: garlic chicken with rice (meal 2), both cooked today. */
    private fun lunchAndDinner() {
        fixture.meal(1, "Soup", mainRecipeId = 11)
        fixture.cook(1, 0, MealType.LUNCH)
        fixture.meal(2, "Garlic chicken", "Rice", mainRecipeId = 10)
        fixture.cook(2, 0, MealType.DINNER)
    }

    private fun publish() {
        kitchenState.state.value = fixture.kitchen()
        fakePlan.emit(fixture.entries())
    }

    @Test
    fun `no card when nothing is planned today`() = runWithState {
        fixture.meal(2, "Garlic chicken", mainRecipeId = 10)
        fixture.cook(2, 1, MealType.DINNER)
        publish()

        assertTrue(viewModel.uiState.value != TodayUiState.Loading)
        assertNull(viewModel.tonight.value)
    }

    @Test
    fun `Today waits for the plan, so the card arrives with the list`() = runWithState {
        lunchAndDinner()
        kitchenState.state.value = fixture.kitchen()
        assertEquals(TodayUiState.Loading, viewModel.uiState.value)

        fakePlan.emit(fixture.entries())

        assertTrue(viewModel.uiState.value != TodayUiState.Loading)
        assertEquals(SlotRef(TODAY, MealType.LUNCH), viewModel.tonight.value?.slot)
    }

    @Test
    fun `lunch until dinner time, then dinner`() = runWithState {
        lunchAndDinner()
        publish()
        assertEquals(1L, viewModel.tonight.value?.mealId)

        clock.now = at(17, 59)
        testScheduler.advanceTimeBy(1.minutes)
        testScheduler.runCurrent()
        assertEquals(1L, viewModel.tonight.value?.mealId)

        clock.now = at(18, 0)
        testScheduler.advanceTimeBy(1.minutes)
        testScheduler.runCurrent()
        val dinner = viewModel.tonight.value as TonightCard.Cook
        assertEquals(SlotRef(TODAY, MealType.DINNER), dinner.slot)
        assertEquals(listOf("Garlic chicken", "Rice"), dinner.dishes)
        assertEquals(10L, dinner.recipeId)
    }

    @Test
    fun `after dinner time it's dinner straight away`() = runWithState(at(19, 0)) {
        lunchAndDinner()
        publish()

        assertEquals(2L, viewModel.tonight.value?.mealId)
    }

    @Test
    fun `a later dinner time keeps lunch, an earlier one switches to dinner`() = runWithState(at(18, 30)) {
        lunchAndDinner()
        publish()
        assertEquals(2L, viewModel.tonight.value?.mealId)

        settings.settings.value = settings.settings.value.copy(dinnerTime = LocalTime.of(19, 0))
        assertEquals(1L, viewModel.tonight.value?.mealId)

        settings.settings.value = settings.settings.value.copy(dinnerTime = LocalTime.of(18, 15))
        assertEquals(2L, viewModel.tonight.value?.mealId)
    }

    @Test
    fun `once lunch is cooked, dinner shows even before dinner time`() = runWithState {
        fixture.meal(1, "Soup", mainRecipeId = 11, status = MealStatus.COOKED)
        fixture.cook(1, 0, MealType.LUNCH)
        fixture.meal(2, "Garlic chicken", mainRecipeId = 10)
        fixture.cook(2, 0, MealType.DINNER)
        publish()

        assertEquals(2L, viewModel.tonight.value?.mealId)
    }

    @Test
    fun `a new day shows the new day's plan`() = runWithState(at(19, 0)) {
        lunchAndDinner()
        fixture.meal(3, "Chili", mainRecipeId = 12)
        fixture.cook(3, 1, MealType.DINNER)
        publish()
        assertEquals(2L, viewModel.tonight.value?.mealId)

        clock.now = at(0, 1, TODAY.plusDays(1))
        days.value = TODAY.plusDays(1)
        testScheduler.advanceTimeBy(1.minutes)
        testScheduler.runCurrent()

        assertEquals(SlotRef(TODAY.plusDays(1), MealType.DINNER), viewModel.tonight.value?.slot)
        // Leftovers marked eaten ask for the days before, so look for tonight's range among them.
        assertTrue(TODAY.plusDays(1) to TODAY.plusDays(1) in plan.ranges)
    }

    @Test
    fun `leftovers tonight show their meal`() = runWithState(at(19, 0)) {
        fixture.meal(1, "Chili", mainRecipeId = 12)
        fixture.cook(1, -1, MealType.DINNER)
        fixture.leftovers(1, 0, MealType.DINNER)
        publish()

        val card = viewModel.tonight.value as TonightCard.Leftovers
        assertEquals(listOf("Chili"), card.dishes)
        assertEquals(12L, card.recipeId)
    }

    /** A [PlanRepository] that hasn't loaded until [emit]. */
    private class GatedPlanRepository(
        private val inner: FakePlanRepository = FakePlanRepository(),
    ) : PlanRepository by inner {
        private val entries = MutableSharedFlow<List<PlanEntry>>(replay = 1)
        val ranges = mutableListOf<Pair<LocalDate, LocalDate>>()

        fun emit(list: List<PlanEntry>) {
            entries.tryEmit(list)
        }

        override fun observeSlots(from: LocalDate, to: LocalDate): Flow<List<PlanEntry>> {
            ranges += from to to
            return entries.map { list -> list.filter { !it.slot.date.isBefore(from) && !it.slot.date.isAfter(to) } }
        }
    }
}
