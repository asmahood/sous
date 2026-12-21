package com.asmahood.sous.ui.today

import com.asmahood.sous.data.grocery.FakeGroceryAdds
import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.inventory.InventoryEntry
import com.asmahood.sous.data.inventory.UseSoonList
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.kitchen.MutableClock
import com.asmahood.sous.data.plan.MoveMealResult
import com.asmahood.sous.data.plan.NotEatenResult
import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.RemoveMealResult
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.testing.LocaleRule
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.kitchen.FakeInventoryRepository
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import com.asmahood.sous.ui.plan.FakePlanRepository
import com.asmahood.sous.ui.plan.MealAdded
import com.asmahood.sous.ui.plan.PlanFixture
import com.asmahood.sous.ui.plan.PlanMessage
import com.asmahood.sous.ui.plan.TODAY
import com.asmahood.sous.ui.plan.ref
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What the plan expected but didn't happen, on Today: missed meals (#40 AC4), leftovers slots
 * marked eaten and their "didn't eat" correction (#43 AC1, AC4), and eating that leaves a planned
 * leftovers slot short (#43 AC3).
 */
@RunWith(SousJUnitRunner::class)
class TodayPastMealsTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    /** Weeks start on Monday: next week ends on Sun 20 Dec, 12 days after TODAY. */
    @get:Rule
    val localeRule = LocaleRule(Locale.UK)

    private val kitchenState = FakeKitchenStateRepository()
    private val days = MutableStateFlow(TODAY)
    private val fakeInventory = FakeInventoryRepository()
    private val settings = FakeSettingsRepository()
    private val ratings = FakeRatingRepository()
    private val fakePlan = FakePlanRepository()
    private val fakeRollover = FakeDayRollover()
    private val clock = MutableClock(TODAY.atTime(20, 0).toInstant(ZoneOffset.UTC))
    private val fixture = PlanFixture()
    private val eatenAt: Instant = TODAY.atStartOfDay().toInstant(ZoneOffset.UTC)

    private val subject by lazy {
        TodayViewModel(
            kitchenState, SavedStateHandle(), fakeInventory, DayTicker { days }, settings, ratings,
            mainDispatcherRule.dispatcher, fakePlan, clock, fakeRollover, FakeGroceryAdds(), com.asmahood.sous.data.note.FakeCookNoteRepository(),
        )
    }

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val viewModel get() = settle().let { subject }

    /** The fakes, likewise: what they recorded after the work queued so far. */
    private val inventory get() = settle().let { fakeInventory }
    private val plan get() = settle().let { fakePlan }
    private val rollover get() = settle().let { fakeRollover }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    /** Runs [block] with Today subscribed and the other cards loaded empty. */
    private fun runWithState(block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        for (day in -1L..1L) fakeInventory.useSoon(TODAY.plusDays(day)).emit(UseSoonList(emptyList(), emptyList()))
        fakeInventory.inventory(null).emit(emptyList())
        ratings.unratedMeals.emit(emptyList())
        kitchenState.state.value = fixture.kitchen()
        val collectors = listOf(
            launch { subject.uiState.collect {} },
            launch { subject.missed.collect {} },
            launch { subject.rolled.collect {} },
            launch { subject.today.collect {} },
        )
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collectors.forEach { it.cancel() }
        }
    }

    /** Meal 1, garlic chicken with rice, cooked yesterday; meal 2, chili, cooked 3 days ago. */
    private fun missedMeals(): List<PlanEntry> {
        fixture.meal(2, "Chili", mainRecipeId = 12)
        fixture.cook(2, -3, MealType.DINNER)
        fixture.meal(1, "Garlic chicken", "Rice", mainRecipeId = 10)
        fixture.cook(1, -1, MealType.DINNER)
        return fixture.entries()
    }

    // ---- Missed meals ----

    @Test
    fun `missed meals become cards, oldest first`() = runWithState {
        rollover.missed.value = missedMeals()

        assertEquals(
            listOf(
                MissedMeal(2, ref(-3, MealType.DINNER), listOf("Chili")),
                MissedMeal(1, ref(-1, MealType.DINNER), listOf("Garlic chicken", "Rice")),
            ),
            viewModel.missed.value,
        )
        assertTrue(viewModel.uiState.value != TodayUiState.Loading)
    }

    @Test
    fun `a missed meal leaving the list rolls the day over, so a late cook's leftovers are eaten now`() = runWithState {
        val entries = missedMeals()
        rollover.missed.value = entries
        assertEquals(0, rollover.rollOvers)

        // A new missed meal isn't one leaving.
        fixture.meal(3, "Soup", mainRecipeId = 13)
        fixture.cook(3, -2, MealType.LUNCH)
        rollover.missed.value = fixture.entries().filter { it.slot.kind == SlotKind.COOK }
        assertEquals(0, rollover.rollOvers)

        // Meal 1 was cooked.
        rollover.missed.value = rollover.missed.value.filter { it.slot.mealId != 1L }
        assertEquals(1, rollover.rollOvers)
    }

    @Test
    fun `move offers the empty slots through the end of next week and moves the meal there`() = runWithState {
        rollover.missed.value = missedMeals()
        fixture.cook(4, 0, MealType.DINNER)
        fixture.skip(1, MealType.LUNCH)
        plan.entries.value = fixture.entries()

        viewModel.onMoveMissed(1)

        val request = viewModel.moveRequest!!
        assertEquals(1L, request.mealId)
        assertEquals(24, request.targets.size)
        assertEquals(listOf(ref(0, MealType.LUNCH), ref(1, MealType.DINNER), ref(2, MealType.LUNCH)), request.targets.take(3))
        assertEquals(ref(12, MealType.DINNER), request.targets.last())

        plan.moveResult = MoveMealResult.Moved(listOf(ref(3, MealType.LUNCH)))
        viewModel.onMove(ref(2, MealType.LUNCH))

        assertNull(viewModel.moveRequest)
        assertEquals(listOf("moveMeal", 1L, ref(2, MealType.LUNCH)), plan.calls.last())
        assertEquals(TodayMessage.Plan(PlanMessage.Moved(ref(2, MealType.LUNCH), listOf(ref(3, MealType.LUNCH)))), viewModel.messages.first())
        assertFalse(viewModel.planBusy)
    }

    @Test
    fun `a move that can't happen says why`() = runWithState {
        rollover.missed.value = missedMeals()

        viewModel.onMoveMissed(1)
        plan.moveResult = MoveMealResult.SlotTaken(PlanSlot(TODAY, MealType.LUNCH, SlotKind.SKIP))
        viewModel.onMove(ref(0, MealType.LUNCH))
        assertEquals(TodayMessage.Plan(PlanMessage.SlotTaken), viewModel.messages.first())

        viewModel.onMoveMissed(1)
        plan.moveResult = MoveMealResult.NotPlanned
        viewModel.onMove(ref(0, MealType.LUNCH))
        assertEquals(TodayMessage.Plan(PlanMessage.MealGone), viewModel.messages.first())
    }

    @Test
    fun `dismissing move moves nothing`() = runWithState {
        viewModel.onMoveMissed(1)
        viewModel.onDismissMove()
        viewModel.onMove(ref(0, MealType.LUNCH))

        assertNull(viewModel.moveRequest)
        assertTrue(plan.calls.none { it.first() == "moveMeal" })
    }

    @Test
    fun `remove takes the meal off the plan and names the leftovers slots it emptied`() = runWithState {
        rollover.missed.value = missedMeals()
        plan.removeResult = RemoveMealResult.Removed(listOf(ref(0, MealType.LUNCH)))

        viewModel.onRemoveMissed(1)

        assertEquals(listOf("removeMeal", 1L), plan.calls.last())
        assertEquals(TodayMessage.Plan(PlanMessage.Removed(listOf(ref(0, MealType.LUNCH)))), viewModel.messages.first())

        plan.removeResult = RemoveMealResult.NotPlanned
        viewModel.onRemoveMissed(1)
        assertEquals(TodayMessage.Plan(PlanMessage.MealGone), viewModel.messages.first())
    }

    @Test
    fun `a meal planned with a suggestion's Add to plan is reported`() = runWithState {
        viewModel.onMealAdded(MealAdded(listOf("Chili", "Rice"), ref(1, MealType.DINNER), listOf(ref(2, MealType.LUNCH))))

        assertEquals(
            TodayMessage.Plan(PlanMessage.MealAdded(listOf("Chili", "Rice"), ref(1, MealType.DINNER), listOf(ref(2, MealType.LUNCH)))),
            viewModel.messages.first(),
        )
    }

    // ---- Leftovers marked eaten ----

    /** Leftovers of meal 1 (garlic chicken with rice) at [days] and [type], eaten when [eaten]. */
    private fun leftoversSlot(days: Long, type: MealType, eaten: Boolean = true) {
        fixture.leftovers(1, days, type)
        if (eaten) fixture.slots[fixture.slots.lastIndex] = fixture.slots.last().copy(consumedAt = eatenAt)
    }

    @Test
    fun `leftovers slots eaten in the last two days can be corrected, in slot order, following the day`() = runWithState {
        fixture.meal(1, "Garlic chicken", "Rice", mainRecipeId = 10)
        fixture.cook(1, -4, MealType.DINNER)
        leftoversSlot(-3, MealType.LUNCH)
        leftoversSlot(-1, MealType.DINNER)
        leftoversSlot(-2, MealType.LUNCH)
        leftoversSlot(-1, MealType.LUNCH, eaten = false)
        leftoversSlot(0, MealType.LUNCH)
        plan.entries.value = fixture.entries()

        val dishes = listOf("Garlic chicken", "Rice")
        assertEquals(
            listOf(RolledLeftovers(ref(-2, MealType.LUNCH), 1, dishes), RolledLeftovers(ref(-1, MealType.DINNER), 1, dishes)),
            viewModel.rolled.value,
        )

        days.value = TODAY.plusDays(1)
        assertEquals(listOf(ref(-1, MealType.DINNER), ref(0, MealType.LUNCH)), viewModel.rolled.value.map { it.slot })
    }

    @Test
    fun `didn't eat corrects the slot and says the leftovers are back`() = runWithState {
        val row = RolledLeftovers(ref(-1, MealType.DINNER), 1, listOf("Garlic chicken", "Rice"))

        viewModel.onNotEaten(row)

        assertEquals(listOf(ref(-1, MealType.DINNER)), rollover.corrections)
        assertEquals(TodayMessage.NotEaten(listOf("Garlic chicken", "Rice")), viewModel.messages.first())
        assertFalse(viewModel.planBusy)
    }

    @Test
    fun `didn't eat superseded by a later change says to correct that first`() = runWithState {
        rollover.notEatenResult = NotEatenResult.Superseded

        viewModel.onNotEaten(RolledLeftovers(ref(-2, MealType.LUNCH), 1, listOf("Chili")))

        assertEquals(TodayMessage.NotEatenSuperseded, viewModel.messages.first())
    }

    @Test
    fun `a failed correction says so and allows another try`() = runWithState {
        val failing = object : com.asmahood.sous.data.plan.DayRollover by rollover {
            override suspend fun correctNotEaten(slot: SlotRef): NotEatenResult = throw SQLiteException("disk full")
        }
        val vm = TodayViewModel(
            kitchenState, SavedStateHandle(), inventory, DayTicker { days }, settings, ratings,
            mainDispatcherRule.dispatcher, plan, clock, failing, FakeGroceryAdds(), com.asmahood.sous.data.note.FakeCookNoteRepository(),
        )

        vm.onNotEaten(RolledLeftovers(ref(-1, MealType.DINNER), 1, listOf("Chili")))

        assertEquals(TodayMessage.SaveFailed, vm.messages.first())
        assertFalse(vm.planBusy)
    }

    // ---- Eating that leaves a slot short ----

    private fun chili(portions: Double) = InventoryEntry.Leftover(
        itemId = 1,
        mealId = 1,
        name = "Chili",
        location = Location.FRIDGE,
        portions = portions,
        useBy = TODAY.plusDays(2),
        useByUserSet = false,
        addedAt = eatenAt,
        openedAt = null,
    )

    @Test
    fun `eating that leaves a planned leftovers slot short names it, not the slots already short`() = runWithState {
        inventory.inventory(null).emit(listOf(chili(2.0)))
        val alreadyShort = PlanSlot(TODAY.plusDays(3), MealType.DINNER, SlotKind.LEFTOVERS, 2)
        val nowShort = PlanSlot(TODAY.plusDays(1), MealType.LUNCH, SlotKind.LEFTOVERS, 1)
        var eaten = false
        inventory.onAdjust = { adjust ->
            eaten = true
            com.asmahood.sous.data.inventory.AdjustResult.Updated(adjust.itemId, removed = false, lowOnStock = false, actionId = "eat-1")
        }
        plan.uncovered = { if (eaten) listOf(nowShort, alreadyShort) else listOf(alreadyShort) }

        viewModel.onEat(1)

        val ate = viewModel.messages.first() as TodayMessage.Ate
        assertEquals(listOf(ref(1, MealType.LUNCH)), ate.short)
        assertEquals(listOf(listOf<Any>("uncoveredLeftoverSlots", TODAY), listOf<Any>("uncoveredLeftoverSlots", TODAY)), plan.calls)
    }

    @Test
    fun `eating that leaves every slot covered warns of nothing`() = runWithState {
        inventory.inventory(null).emit(listOf(chili(2.0)))

        viewModel.onEat(1)

        assertEquals(emptyList<SlotRef>(), (viewModel.messages.first() as TodayMessage.Ate).short)
    }

}
