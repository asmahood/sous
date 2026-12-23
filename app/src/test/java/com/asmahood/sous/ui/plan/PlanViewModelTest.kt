package com.asmahood.sous.ui.plan

import android.database.sqlite.SQLiteConstraintException
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.plan.AssignLeftoversResult
import com.asmahood.sous.data.plan.CookPortions
import com.asmahood.sous.data.plan.LeftoverAssignment
import com.asmahood.sous.data.plan.LeftoverOption
import com.asmahood.sous.data.plan.LeftoverPortions
import com.asmahood.sous.data.plan.MoveMealResult
import com.asmahood.sous.data.plan.PlanChangeResult
import com.asmahood.sous.data.plan.RemoveMealResult
import com.asmahood.sous.data.plan.SetSeasoningResult
import com.asmahood.sous.data.plan.SetSlotPortionsResult
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.plan.SwapDishResult
import com.asmahood.sous.engine.grocery.BuyOriginal
import com.asmahood.sous.engine.grocery.SubstituteCover
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.pairing.MarinadeTiming
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.model.SlotPortions
import com.asmahood.sous.testing.LocaleRule
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.grocery.FakeGroceryRepository
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import com.asmahood.sous.ui.today.ingredient
import com.asmahood.sous.ui.today.recipe
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class PlanViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    /** Weeks start on Monday: TODAY (Tue 8 Dec) is in the week of Mon 7 Dec to Sun 13 Dec. */
    @get:Rule
    val localeRule = LocaleRule(Locale.UK)

    private val fakePlan = FakePlanRepository()
    private val kitchen = FakeKitchenStateRepository()
    private val days = MutableStateFlow(TODAY)
    private val fakeGrocery = FakeGroceryRepository()
    private val subject by lazy { PlanViewModel(fakePlan, kitchen, fakeGrocery, DayTicker { days }, mainDispatcherRule.dispatcher) }

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val viewModel get() = subject.also { settle() }

    /** The fakes, likewise: what they recorded after the work queued so far. */
    private val plan get() = settle().let { fakePlan }
    private val grocery get() = settle().let { fakeGrocery }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private fun runWithState(block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collector.cancel()
        }
    }

    private val week get() = viewModel.uiState.value as PlanUiState.Week

    @Test
    fun `loading until the kitchen state is computed`() = runWithState {
        assertEquals(PlanUiState.Loading, viewModel.uiState.value)

        kitchen.state.value = PlanFixture().kitchen()

        assertEquals(TODAY, week.today)
        assertEquals(listOf(MONDAY to FAR_FUTURE), plan.ranges)
    }

    // ---- Two weeks (#372) ----

    @Test
    fun `this week from today and next week, with this week's past days collapsed`() = runWithState {
        kitchen.state.value = PlanFixture().kitchen()

        assertEquals(listOf(0, 1), week.weeks.map { it.index })
        assertEquals((1L..6L).map { MONDAY.plusDays(it) }, week.weeks[0].days.map { it.date })
        assertEquals((7L..13L).map { MONDAY.plusDays(it) }, week.weeks[1].days.map { it.date })
        assertEquals(listOf(MONDAY), week.earlier.map { it.date })
        assertFalse(week.earlierExpanded)
        assertTrue(week.later.isEmpty())
    }

    @Test
    fun `the earlier days expand and collapse`() = runWithState {
        kitchen.state.value = PlanFixture().kitchen()

        viewModel.onToggleEarlier()
        assertTrue(week.earlierExpanded)

        viewModel.onToggleEarlier()
        assertFalse(week.earlierExpanded)
    }

    @Test
    fun `on the week's first day there are no earlier days`() = runWithState {
        days.value = MONDAY
        kitchen.state.value = PlanFixture().kitchen()

        assertTrue(week.earlier.isEmpty())
        assertEquals(MONDAY, week.weeks[0].days.first().date)
        assertEquals(MONDAY.plusDays(13), week.weeks[1].days.last().date)
    }

    @Test
    fun `weeks start on the locale's first day, read as the day changes`() = runWithState {
        kitchen.state.value = PlanFixture().kitchen()
        Locale.setDefault(Locale.US) // Sunday

        days.value = TODAY.plusDays(1) // Wed 9 Dec

        val sunday = MONDAY.minusDays(1)
        assertEquals(listOf(sunday, MONDAY, TODAY), week.earlier.map { it.date })
        assertEquals(sunday.plusDays(6), week.weeks[0].days.last().date) // Saturday
        assertEquals(sunday.plusDays(7), week.weeks[1].start)
    }

    @Test
    fun `meals beyond next week are listed under Later and open their sheet`() = runWithState {
        fixture.meal(1, "Lasagne", mainRecipeId = 100)
        fixture.cook(1, 20, DINNER) // Mon 28 Dec, the week after next
        fixture.skip(21, DINNER)
        fixture.meal(2, "Chili", mainRecipeId = 101)
        fixture.cook(2, 2, DINNER)
        plan.entries.value = fixture.entries()
        kitchen.state.value = fixture.kitchen(recipes = listOf(recipe(100, "Lasagne"), recipe(101, "Chili")))

        assertEquals(listOf(TODAY.plusDays(20)), week.later.map { it.date })
        assertEquals(listOf("Lasagne"), (week.later.single().dinner as SlotUi.Cook).dishes)
        assertTrue(week.weeks.flatMap { it.days }.none { it.date == TODAY.plusDays(20) })

        viewModel.onSlotClick(ref(20, DINNER))

        val cook = week.detail as SlotDetailUi.Cook
        assertEquals(1L, cook.mealId)
        // Move offers only this week from today and next week.
        assertTrue(cook.moveTargets.isNotEmpty())
        assertTrue(cook.moveTargets.all { !it.date.isBefore(TODAY) && !it.date.isAfter(MONDAY.plusDays(13)) })
    }

    @Test
    fun `a past day of this week doesn't open`() = runWithState {
        kitchen.state.value = PlanFixture().kitchen()

        viewModel.onSlotClick(SlotRef(MONDAY, DINNER))

        assertNull(week.detail)
    }

    @Test
    fun `when the week rolls over, next week becomes this week and a Later meal moves up`() = runWithState {
        fixture.meal(1, "Lasagne", mainRecipeId = 100)
        fixture.cook(1, 13, DINNER) // Mon 21 Dec
        plan.entries.value = fixture.entries()
        kitchen.state.value = fixture.kitchen(recipes = listOf(recipe(100, "Lasagne")))
        assertEquals(listOf(TODAY.plusDays(13)), week.later.map { it.date })

        val nextMonday = MONDAY.plusDays(7)
        days.value = nextMonday

        assertEquals(nextMonday, week.weeks[0].start)
        assertTrue(week.earlier.isEmpty())
        assertTrue(week.later.isEmpty())
        assertEquals(
            listOf("Lasagne"),
            (week.weeks[1].days.single { it.date == TODAY.plusDays(13) }.dinner as SlotUi.Cook).dishes,
        )
        assertEquals(nextMonday to FAR_FUTURE, plan.ranges.last())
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
    fun `today moves on when the day changes`() = runWithState {
        kitchen.state.value = PlanFixture().kitchen()

        days.value = TODAY.plusDays(1)

        assertEquals(TODAY.plusDays(1), week.today)
        assertEquals(TODAY.plusDays(1), week.weeks[0].days.first().date)
        assertEquals(listOf(MONDAY, TODAY), week.earlier.map { it.date })
    }

    // ---- Slot detail (#35 AC7) ----

    private val fixture = PlanFixture()

    /** Chili (& Rice) cooking 6 tonight with leftovers tomorrow lunch, and recipes to swap in. */
    private fun planChili() {
        fixture.meal(1, "Chili", "Rice", portions = 6, mainRecipeId = 100, sideRecipeIds = listOf(200))
        fixture.cook(1, 0, DINNER)
        fixture.leftovers(1, 1, LUNCH)
        fixture.skip(2, DINNER)
        plan.entries.value = fixture.entries()
        kitchen.state.value = fixture.kitchen(
            recipes = listOf(recipe(100, "Chili"), recipe(101, "Beef stew"), recipe(200, "Rice", RecipeType.SIDE), recipe(201, "Cornbread", RecipeType.SIDE)),
        )
    }

    private suspend fun nextMessage() = viewModel.messages.first()

    @Test
    fun `tapping a slot opens its detail and dismissing closes it`() = runWithState {
        planChili()

        viewModel.onSlotClick(ref(0, DINNER))
        assertEquals(1L, (week.detail as SlotDetailUi.Cook).mealId)

        viewModel.onSlotClick(ref(1, LUNCH))
        assertTrue(week.detail is SlotDetailUi.Leftovers)

        viewModel.onDismissDetail()
        assertNull(week.detail)
    }

    @Test
    fun `the detail follows plan changes`() = runWithState {
        planChili()
        viewModel.onSlotClick(ref(0, DINNER))

        fixture.meals[0] = fixture.meals[0].copy(portions = 8)
        plan.entries.value = fixture.entries()
        kitchen.state.value = fixture.kitchen()

        assertEquals(8, (week.detail as SlotDetailUi.Cook).portions)
    }

    @Test
    fun `moving the meal closes the detail and reports the cleared leftover slots`() = runWithState {
        planChili()
        viewModel.onSlotClick(ref(0, DINNER))
        plan.moveResult = MoveMealResult.Moved(listOf(ref(1, LUNCH)))

        viewModel.onMove(ref(3, DINNER))

        assertEquals(listOf("moveMeal", 1L, ref(3, DINNER)), plan.calls.single())
        assertNull(week.detail)
        assertEquals(PlanMessage.Moved(ref(3, DINNER), listOf(ref(1, LUNCH))), nextMessage())
    }

    @Test
    fun `a move to a slot filled meanwhile says so`() = runWithState {
        planChili()
        viewModel.onSlotClick(ref(0, DINNER))
        plan.moveResult = MoveMealResult.SlotTaken(PlanSlot(TODAY.plusDays(3), DINNER, SlotKind.SKIP))

        viewModel.onMove(ref(3, DINNER))

        assertEquals(PlanMessage.SlotTaken, nextMessage())
    }

    @Test
    fun `changing portions closes the detail and reports cleared slots, the same count does nothing`() = runWithState {
        planChili()
        viewModel.onSlotClick(ref(0, DINNER))
        plan.portionsResult = PlanChangeResult.Changed(listOf(ref(1, LUNCH)))

        viewModel.onSetPortions(6)
        assertTrue(plan.calls.isEmpty())

        viewModel.onSetPortions(3)

        assertEquals(listOf("setPortions", 1L, 3), plan.calls.single())
        assertNull(week.detail)
        assertEquals(PlanMessage.PortionsChanged(3, listOf(ref(1, LUNCH))), nextMessage())
    }

    @Test
    fun `a change to a meal gone meanwhile closes the detail`() = runWithState {
        planChili()
        viewModel.onSlotClick(ref(0, DINNER))
        plan.portionsResult = PlanChangeResult.NotPlanned

        viewModel.onSetPortions(3)

        assertNull(week.detail)
        assertEquals(PlanMessage.MealGone, nextMessage())
    }

    @Test
    fun `skipping the meal and removing it report the emptied leftover slots`() = runWithState {
        planChili()
        plan.removeResult = RemoveMealResult.Removed(listOf(ref(1, LUNCH)))

        viewModel.onSlotClick(ref(0, DINNER))
        viewModel.onSkipMeal()
        assertNull(week.detail)
        assertEquals(PlanMessage.MealSkipped(listOf(ref(1, LUNCH))), nextMessage())

        viewModel.onSlotClick(ref(0, DINNER))
        viewModel.onRemove()
        assertEquals(PlanMessage.Removed(listOf(ref(1, LUNCH))), nextMessage())

        assertEquals(listOf(listOf<Any>("skipMeal", 1L), listOf<Any>("removeMeal", 1L)), plan.calls)
    }

    @Test
    fun `swapping picks among recipes of the dish's type, then closes the detail`() = runWithState {
        planChili()
        viewModel.onSlotClick(ref(0, DINNER))

        viewModel.onPickSwap(11)
        assertEquals(listOf(201L), week.picker!!.candidates.map { it.id })
        viewModel.onPickSwap(10)
        assertEquals(listOf(101L), week.picker!!.candidates.map { it.id })
        viewModel.onPickerQueryChange("zzz")
        assertTrue(week.picker!!.candidates.isEmpty())

        viewModel.onSwap(101)

        assertEquals(listOf("swapDish", 1L, 10L, 101L), plan.calls.single())
        assertNull(week.picker)
        assertNull(week.detail)
        assertEquals(PlanMessage.Swapped("Beef stew", emptyList()), nextMessage())
    }

    @Test
    fun `a swap to a recipe deleted meanwhile says so, and the picker can be dismissed`() = runWithState {
        planChili()
        viewModel.onSlotClick(ref(0, DINNER))
        viewModel.onPickSwap(10)
        viewModel.onDismissPicker()
        assertNull(week.picker)

        plan.swapResult = SwapDishResult.RecipeNotFound
        viewModel.onPickSwap(10)
        viewModel.onSwap(101)

        assertEquals(PlanMessage.RecipeGone, nextMessage())
    }

    @Test
    fun `leftovers, skip and empty slots have their own actions`() = runWithState {
        planChili()

        viewModel.onSlotClick(ref(1, LUNCH))
        viewModel.onUnassign()
        assertEquals(PlanMessage.Unassigned, nextMessage())

        viewModel.onSlotClick(ref(2, DINNER))
        viewModel.onClearSkip()
        assertEquals(PlanMessage.SkipCleared, nextMessage())

        viewModel.onSlotClick(ref(2, LUNCH))
        viewModel.onSkipSlot()
        assertEquals(PlanMessage.SlotSkipped, nextMessage())
        assertNull(week.detail)

        assertEquals(
            listOf(listOf<Any>("unassignLeftovers", ref(1, LUNCH)), listOf<Any>("clearSkip", ref(2, DINNER)), listOf<Any>("skip", ref(2, LUNCH))),
            plan.calls,
        )
    }

    @Test
    fun `actions for another kind of slot do nothing`() = runWithState {
        planChili()
        viewModel.onSlotClick(ref(2, LUNCH))

        viewModel.onMove(ref(3, DINNER))
        viewModel.onRemove()
        viewModel.onUnassign()
        viewModel.onClearSkip()

        assertTrue(plan.calls.isEmpty())
        assertTrue(week.detail is SlotDetailUi.Empty)
    }

    // ---- Empty slot: leftovers and suggestions (#35 AC6, #36 AC4) ----

    private val askedFor = mutableListOf<SlotRef>()

    /** The slots leftover options were asked for, once the work queued so far has run. */
    private val asked get() = settle().let { askedFor }

    private fun option(mealId: Long, name: String, portions: Int) =
        LeftoverOption(mealId, name, MealStatus.COOKED, portions, lastDate = TODAY.plusDays(3), frozen = false)

    /** Chili planned, and [options] for any empty slot asked. */
    private fun planWithLeftovers(vararg options: LeftoverOption) {
        planChili()
        plan.leftoverOptions = { slot ->
            askedFor += slot
            options.toList()
        }
    }

    @Test
    fun `an empty slot offers leftovers and suggestions for its date and portions`() = runWithState {
        planWithLeftovers(option(7, "Lasagne", 2))

        viewModel.onSlotClick(ref(3, DINNER))

        val empty = week.detail as SlotDetailUi.Empty
        assertEquals(listOf(ref(3, DINNER)), asked)
        assertEquals(2, empty.portions)
        assertEquals(listOf(LeftoverOptionUi(7, "Lasagne", 2, TODAY.plusDays(3), frozen = false, toCook = false)), empty.leftovers)
        assertEquals(setOf(100L, 101L), empty.suggestions.map { it.recipeId }.toSet())
    }

    @Test
    fun `leftover options are asked again when the kitchen changes, and not for other slots`() = runWithState {
        planWithLeftovers(option(7, "Lasagne", 2))
        viewModel.onSlotClick(ref(0, DINNER))
        assertTrue(asked.isEmpty())

        viewModel.onSlotClick(ref(3, DINNER))
        fixture.skip(5, LUNCH)
        plan.entries.value = fixture.entries()
        // The plan change runs on its own, as it would on the main thread, before the kitchen's.
        settle()
        kitchen.state.value = fixture.kitchen()

        assertEquals(listOf(ref(3, DINNER), ref(3, DINNER)), asked)
    }

    @Test
    fun `assigning leftovers closes the detail and reports them`() = runWithState {
        planWithLeftovers(option(7, "Lasagne", 2))
        viewModel.onSlotClick(ref(3, LUNCH))

        viewModel.onAssignLeftovers(7)

        // Lunch eats 1 portion: Lasagne has enough, so the slot keeps its default portions.
        assertEquals(listOf("assignLeftovers", 7L, listOf(LeftoverAssignment(ref(3, LUNCH), null))), plan.calls.single())
        assertNull(week.detail)
        assertEquals(PlanMessage.LeftoversAssigned("Lasagne", ref(3, LUNCH)), nextMessage())
    }

    @Test
    fun `an accepted week is reported`() = runWithState {
        val accepted = WeekAccepted(2, emptyList(), listOf(ref(1, LUNCH)))

        viewModel.onWeekAccepted(accepted)

        assertEquals(PlanMessage.WeekAccepted(accepted), nextMessage())
    }

    /** Two marinated meals, as accepting a week planned them: day 1's and day 3's dinners. */
    private fun planTwoMarinated() {
        fixture.meal(2, "Pork chops", portions = 2, mainRecipeId = 300)
        fixture.seasoning(2, 320, "Teriyaki marinade")
        fixture.cook(2, 1, DINNER)
        fixture.meal(3, "Chicken thighs", portions = 2, mainRecipeId = 301)
        fixture.seasoning(3, 321, "Yogurt marinade")
        fixture.cook(3, 3, DINNER)
        plan.entries.value = fixture.entries()
        kitchen.state.value = fixture.kitchen(
            recipes = listOf(
                recipe(300, "Pork chops").copy(seasoning = Seasoning.MARINATED),
                recipe(301, "Chicken thighs").copy(seasoning = Seasoning.MARINATED),
                recipe(320, "Teriyaki marinade", RecipeType.MARINADE),
                recipe(321, "Yogurt marinade", RecipeType.MARINADE),
            ),
        )
    }

    private val porkTooLate = TooLateUi("Teriyaki marinade", 36.0, ref(1, DINNER))
    private val chickenTooLate = TooLateUi("Yogurt marinade", 60.0, ref(3, DINNER))

    @Test
    fun `an accepted week with no marinade too late opens nothing`() = runWithState {
        planTwoMarinated()

        viewModel.onWeekAccepted(WeekAccepted(2, emptyList(), emptyList()))

        assertNull(week.detail)
        assertNull(week.tooLate)
    }

    @Test
    fun `an accepted week opens each too-late marinade's meal with the warning in turn`() = runWithState {
        planTwoMarinated()
        val accepted = WeekAccepted(2, emptyList(), emptyList(), listOf(porkTooLate, chickenTooLate))

        viewModel.onWeekAccepted(accepted)

        assertEquals(PlanMessage.WeekAccepted(accepted), nextMessage())
        assertEquals(ref(1, DINNER), cook.ref)
        assertEquals(porkTooLate, week.tooLate)

        // Keep it: the meal stays open; closing it opens the next.
        viewModel.onDismissTooLate()
        assertNull(week.tooLate)
        assertEquals(ref(1, DINNER), cook.ref)
        viewModel.onDismissDetail()
        assertEquals(ref(3, DINNER), cook.ref)
        assertEquals(chickenTooLate, week.tooLate)

        viewModel.onDismissDetail()
        assertNull(week.detail)
        assertNull(week.tooLate)
    }

    @Test
    fun `another day on an accepted week's warning moves the meal, then the next one opens`() = runWithState {
        planTwoMarinated()
        viewModel.onWeekAccepted(WeekAccepted(2, emptyList(), emptyList(), listOf(porkTooLate, chickenTooLate)))
        viewModel.onDismissTooLate()

        viewModel.onMove(ref(5, DINNER))

        assertEquals(listOf("moveMeal", 2L, ref(5, DINNER)), plan.calls.last())
        assertEquals(ref(3, DINNER), cook.ref)
        assertEquals(chickenTooLate, week.tooLate)
    }

    @Test
    fun `another marinade on an accepted week's warning opens the picker`() = runWithState {
        planTwoMarinated()
        viewModel.onWeekAccepted(WeekAccepted(1, emptyList(), emptyList(), listOf(porkTooLate)))

        viewModel.onTooLateOtherMarinade()

        assertNull(week.tooLate)
        assertNotNull(week.seasoningPicker)
        assertEquals(ref(1, DINNER), cook.ref)
    }

    @Test
    fun `opening another slot drops the accepted week's warnings still to come`() = runWithState {
        planTwoMarinated()
        viewModel.onWeekAccepted(WeekAccepted(2, emptyList(), emptyList(), listOf(porkTooLate, chickenTooLate)))

        viewModel.onSlotClick(ref(2, LUNCH))
        viewModel.onDismissDetail()

        assertNull(week.detail)
        assertNull(week.tooLate)
    }

    @Test
    fun `leftovers fewer than the slot eats fill it with what is left`() = runWithState {
        planWithLeftovers(option(7, "Lasagne", 1))
        viewModel.onSlotClick(ref(3, DINNER))

        viewModel.onAssignLeftovers(7)

        assertEquals(listOf("assignLeftovers", 7L, listOf(LeftoverAssignment(ref(3, DINNER), 1))), plan.calls.single())
    }

    @Test
    fun `leftovers gone meanwhile say so`() = runWithState {
        planWithLeftovers(option(7, "Lasagne", 2))
        val refusals = listOf(
            AssignLeftoversResult.MealNotFound to PlanMessage.MealGone,
            AssignLeftoversResult.SlotTaken(ref(3, DINNER), PlanSlot(TODAY.plusDays(3), DINNER, SlotKind.SKIP)) to PlanMessage.SlotTaken,
            AssignLeftoversResult.NotAfterCook(ref(3, DINNER)) to PlanMessage.LeftoversUnavailable,
            AssignLeftoversResult.PastUseBy(ref(3, DINNER), TODAY.plusDays(2)) to PlanMessage.LeftoversUnavailable,
            AssignLeftoversResult.NotEnoughPortions(ref(3, DINNER), 1) to PlanMessage.LeftoversUnavailable,
        )
        for ((result, message) in refusals) {
            plan.assignResult = { result }
            viewModel.onSlotClick(ref(3, DINNER))

            viewModel.onAssignLeftovers(7)

            assertEquals(message, nextMessage())
        }
    }

    @Test
    fun `assigning a meal the slot doesn't offer, or on another slot, does nothing`() = runWithState {
        planWithLeftovers(option(7, "Lasagne", 2))
        viewModel.onSlotClick(ref(3, DINNER))
        viewModel.onAssignLeftovers(8)
        viewModel.onSlotClick(ref(0, DINNER))
        viewModel.onAssignLeftovers(7)

        assertTrue(plan.calls.isEmpty())
    }

    // ---- Buy the original instead (#25 AC4) ----

    /** Chili tonight, its shallot covered by onion; [bought] when the user buys the shallot instead. */
    private fun planCovered(bought: Boolean = false) {
        fixture.meal(1, "Chili", portions = 4, mainRecipeId = 100)
        fixture.cook(1, 0, DINNER)
        plan.entries.value = fixture.entries()
        kitchen.state.value = fixture.kitchen(
            recipes = listOf(recipe(100, "Chili")),
            ingredients = listOf(ingredient(5, "Shallot"), ingredient(6, "Onion")),
            covers = listOf(SubstituteCover(mealId = 1, ingredientId = 5, substituteIds = listOf(6))),
            buyOriginal = if (bought) setOf(BuyOriginal(1, 5)) else emptySet(),
        )
    }

    @Test
    fun `buying the original saves the choice for the open meal and keeps the detail open`() = runWithState {
        planCovered()
        viewModel.onSlotClick(ref(0, DINNER))

        viewModel.onSetBuyOriginal(5, buy = true)

        assertEquals(listOf("buyOriginal(1,5,true)"), grocery.calls)
        assertEquals(1L, (week.detail as SlotDetailUi.Cook).mealId)
    }

    @Test
    fun `going back to the substitute clears the choice`() = runWithState {
        planCovered(bought = true)
        viewModel.onSlotClick(ref(0, DINNER))
        assertTrue((week.detail as SlotDetailUi.Cook).substitutes.single().boughtOriginal)

        viewModel.onSetBuyOriginal(5, buy = false)

        assertEquals(listOf("buyOriginal(1,5,false)"), grocery.calls)
    }

    @Test
    fun `buying an original no substitute covers, or with no meal open, does nothing`() = runWithState {
        planCovered()
        viewModel.onSetBuyOriginal(5, buy = true)
        viewModel.onSlotClick(ref(0, DINNER))
        viewModel.onSetBuyOriginal(6, buy = true)

        assertTrue(grocery.calls.isEmpty())
    }

    @Test
    fun `buying the original for a meal gone meanwhile closes the detail and says so`() = runWithState {
        planCovered()
        viewModel.onSlotClick(ref(0, DINNER))
        grocery.buyOriginalFailure = SQLiteConstraintException("FOREIGN KEY constraint failed")

        viewModel.onSetBuyOriginal(5, buy = true)

        assertNull(week.detail)
        assertEquals(PlanMessage.MealGone, nextMessage())
    }

    // ---- The pairing row (#38 AC2) and the too-late warning (#15 AC5) ----

    /** Pork chops (rubbed, Cajun rub) tomorrow dinner, with Jerk rub and Teriyaki marinade saved too. */
    private fun planRubbed() {
        fixture.meal(2, "Pork chops", portions = 2, mainRecipeId = 300)
        fixture.seasoning(2, 310, "Cajun rub")
        fixture.cook(2, 1, DINNER)
        fixture.leftovers(2, 2, LUNCH)
        plan.entries.value = fixture.entries()
        kitchen.state.value = fixture.kitchen(
            recipes = listOf(
                recipe(300, "Pork chops").copy(seasoning = Seasoning.RUBBED),
                recipe(310, "Cajun rub", RecipeType.SPICE_RUB),
                recipe(311, "Jerk rub", RecipeType.SPICE_RUB),
                recipe(320, "Teriyaki marinade", RecipeType.MARINADE),
            ),
        )
    }

    private val cook get() = week.detail as SlotDetailUi.Cook

    @Test
    fun `a rubbed meal's detail has its pairing row`() = runWithState {
        planRubbed()

        viewModel.onSlotClick(ref(1, DINNER))

        assertEquals(listOf(PairingUi(Seasoning.RUBBED, 300, 310, "Cajun rub", null, dishId = cook.dishes.first().id)), cook.pairings)
        assertNull(week.seasoningPicker)
    }

    @Test
    fun `a glazed side's Change opens its own picker and saves to that side`() = runWithState {
        fixture.meal(2, "Pork chops", "Carrots", portions = 2, mainRecipeId = 300, sideRecipeIds = listOf(400))
        fixture.seasoning(2, 330, "Honey glaze", forDishId = 21, id = 28)
        fixture.cook(2, 1, DINNER)
        plan.entries.value = fixture.entries()
        kitchen.state.value = fixture.kitchen(
            recipes = listOf(
                recipe(300, "Pork chops"),
                recipe(400, "Carrots", RecipeType.SIDE).copy(seasoning = Seasoning.GLAZED),
                recipe(330, "Honey glaze", RecipeType.GLAZE),
                recipe(331, "Maple glaze", RecipeType.GLAZE),
            ),
        )
        viewModel.onSlotClick(ref(1, DINNER))
        assertEquals(listOf(21L), cook.pairings.map { it.dishId })

        viewModel.onOpenSeasoningPicker(21)
        val picker = week.seasoningPicker!!
        assertEquals(Seasoning.GLAZED, picker.kind)
        assertEquals(330L, picker.selected)

        viewModel.onChooseSeasoning(331)
        assertEquals(listOf("setSeasoning", 2L, 331L, "for 21"), plan.calls.last())
        assertNull(week.seasoningPicker)
    }

    @Test
    fun `Change opens the picker with the meal's rubs, its own selected`() = runWithState {
        planRubbed()
        viewModel.onSlotClick(ref(1, DINNER))

        viewModel.onOpenSeasoningPicker(cook.dishes.first().id)

        val picker = week.seasoningPicker!!
        assertEquals(listOf(310L, 311L), picker.options.map { it.recipeId })
        assertEquals(310L, picker.selected)
        // Used before with this meal's dish, then the rest of the library (#389).
        assertEquals(listOf(310L), picker.usedBefore.map { it.option.recipeId })
        assertEquals(listOf(311L), picker.library.map { it.option.recipeId })
        assertEquals(2L, picker.askAi?.mealId)

        viewModel.onDismissSeasoningPicker()
        assertNull(week.seasoningPicker)
        assertNotNull(week.detail)
    }

    @Test
    fun `choosing saves the seasoning to the meal and keeps the detail open`() = runWithState {
        planRubbed()
        viewModel.onSlotClick(ref(1, DINNER))
        viewModel.onOpenSeasoningPicker(cook.dishes.first().id)

        viewModel.onChooseSeasoning(311)

        assertEquals(listOf("setSeasoning", 2L, 311L), plan.calls.last())
        assertNull(week.seasoningPicker)
        assertNull(week.tooLate)
        assertEquals(2L, cook.mealId)

        viewModel.onChooseSeasoning(null)
        assertEquals(listOf("setSeasoning", 2L, "none"), plan.calls.last())
    }

    @Test
    fun `a change that empties leftover slots says so`() = runWithState {
        planRubbed()
        plan.setSeasoningResult = SetSeasoningResult.Set(clearedSlots = listOf(ref(2, LUNCH)))
        viewModel.onSlotClick(ref(1, DINNER))

        viewModel.onChooseSeasoning(311)

        assertEquals(PlanMessage.SeasoningChanged(listOf(ref(2, LUNCH))), nextMessage())
        assertNotNull(week.detail)
    }

    @Test
    fun `a marinade too late to marinate raises the warning, which can go back to the picker or keep it`() = runWithState {
        planRubbed()
        val mealAt = TODAY.plusDays(1).atTime(18, 0).atZone(ZoneOffset.UTC)
        plan.setSeasoningResult = SetSeasoningResult.Set(tooLate = MarinadeTiming(320, dishId = 0, mealAt = mealAt, marinateMinHours = 36.0, marinateMaxHours = null))
        viewModel.onSlotClick(ref(1, DINNER))

        viewModel.onChooseSeasoning(320)

        assertEquals(TooLateUi("Teriyaki marinade", 36.0, ref(1, DINNER)), week.tooLate)

        viewModel.onTooLateOtherMarinade()
        assertNull(week.tooLate)
        assertNotNull(week.seasoningPicker)

        viewModel.onChooseSeasoning(320)
        assertNotNull(week.tooLate)
        viewModel.onDismissTooLate()
        assertNull(week.tooLate)
        assertNotNull(week.detail)
    }

    @Test
    fun `the warning goes with the detail`() = runWithState {
        planRubbed()
        val mealAt = TODAY.plusDays(1).atTime(18, 0).atZone(ZoneOffset.UTC)
        plan.setSeasoningResult = SetSeasoningResult.Set(tooLate = MarinadeTiming(320, dishId = 0, mealAt = mealAt, marinateMinHours = 36.0, marinateMaxHours = null))
        viewModel.onSlotClick(ref(1, DINNER))
        viewModel.onChooseSeasoning(320)

        viewModel.onMove(ref(3, DINNER))

        assertNull(week.detail)
        assertNull(week.tooLate)
        assertEquals(listOf("moveMeal", 2L, ref(3, DINNER)), plan.calls.last())
    }

    @Test
    fun `a seasoning change for a meal gone meanwhile closes the detail and says so`() = runWithState {
        planRubbed()
        plan.setSeasoningResult = SetSeasoningResult.MealNotFound
        viewModel.onSlotClick(ref(1, DINNER))

        viewModel.onChooseSeasoning(311)

        assertEquals(PlanMessage.MealGone, nextMessage())
        assertNull(week.detail)
    }

    @Test
    fun `a rub deleted meanwhile says so`() = runWithState {
        planRubbed()
        plan.setSeasoningResult = SetSeasoningResult.RecipeNotFound
        viewModel.onSlotClick(ref(1, DINNER))

        viewModel.onChooseSeasoning(311)

        assertEquals(PlanMessage.RecipeGone, nextMessage())
        assertNotNull(week.detail)
    }

    @Test
    fun `a meal whose main isn't seasoned has no pairing row and no picker`() = runWithState {
        planChili()
        viewModel.onSlotClick(ref(0, DINNER))

        viewModel.onOpenSeasoningPicker(cook.dishes.first().id)
        viewModel.onChooseSeasoning(311)

        assertTrue(cook.pairings.isEmpty())
        assertNull(week.seasoningPicker)
        assertTrue(plan.calls.none { it.first() == "setSeasoning" })
    }

    @Test
    fun `a seasoning change that can't be saved closes the detail and says so`() = runWithState {
        planRubbed()
        plan.failing = setOf("setSeasoning")
        viewModel.onSlotClick(ref(1, DINNER))

        viewModel.onChooseSeasoning(311)

        assertEquals(PlanMessage.MealGone, nextMessage())
        assertNull(week.detail)
    }

    // ---- Portions eaten at a slot (#39) ----

    @Test
    fun `an empty slot's portions are set, and reset only once overridden`() = runWithState {
        planChili()
        viewModel.onSlotClick(ref(3, DINNER))

        viewModel.onSetSlotPortions(2)
        viewModel.onSetSlotPortions(null)
        viewModel.onSetSlotPortions(0)
        assertTrue(plan.calls.isEmpty())

        viewModel.onSetSlotPortions(5)

        assertEquals(listOf("setSlotPortions", ref(3, DINNER), 5), plan.calls.single())
        assertTrue(week.detail is SlotDetailUi.Empty)
        assertNull(week.slotPortionsPrompt)

        kitchen.state.value = fixture.kitchen(slotPortions = listOf(SlotPortions(TODAY.plusDays(3), DINNER, 5)))
        assertEquals(5, (week.detail as SlotDetailUi.Empty).portions)
        viewModel.onSetSlotPortions(null)
        assertEquals(listOf("setSlotPortions", ref(3, DINNER), "default"), plan.calls.last())
    }

    @Test
    fun `a cook slot that now eats more than is cooked asks to cook more, and yes scales it`() = runWithState {
        planChili()
        viewModel.onSlotClick(ref(0, DINNER))
        plan.setSlotPortionsResult = SetSlotPortionsResult.Set(cook = CookPortions(1, cooks = 6, eaten = 7), uncoveredSlots = listOf(ref(1, LUNCH)))
        plan.portionsResult = PlanChangeResult.Changed()

        viewModel.onSetSlotPortions(6)

        assertEquals(listOf("setSlotPortions", ref(0, DINNER), 6), plan.calls.single())
        assertEquals(SlotPortionsPrompt.ScaleCook(ref(0, DINNER), 1, 6, 7, listOf(ref(1, LUNCH))), week.slotPortionsPrompt)
        assertTrue(week.detail is SlotDetailUi.Cook)

        viewModel.onScaleCook()

        assertEquals(listOf("setPortions", 1L, 7), plan.calls.last())
        assertNull(week.detail)
        assertNull(week.slotPortionsPrompt)
        assertEquals(PlanMessage.PortionsChanged(7, emptyList()), nextMessage())
    }

    @Test
    fun `keeping the cooked portions leaves the sheet open, and a cook that still covers what's eaten asks nothing`() = runWithState {
        planChili()
        viewModel.onSlotClick(ref(0, DINNER))
        plan.setSlotPortionsResult = SetSlotPortionsResult.Set(cook = CookPortions(1, cooks = 6, eaten = 7))
        viewModel.onSetSlotPortions(6)

        viewModel.onDismissSlotPortionsPrompt()

        assertNull(week.slotPortionsPrompt)
        assertTrue(week.detail is SlotDetailUi.Cook)

        plan.setSlotPortionsResult = SetSlotPortionsResult.Set(cook = CookPortions(1, cooks = 6, eaten = 4))
        viewModel.onSetSlotPortions(1)
        assertNull(week.slotPortionsPrompt)
        assertTrue(plan.calls.none { it.first() == "setPortions" })
    }

    @Test
    fun `a leftovers slot warns of the slots its leftovers no longer cover`() = runWithState {
        planChili()
        viewModel.onSlotClick(ref(1, LUNCH))
        plan.setSlotPortionsResult = SetSlotPortionsResult.Set(leftovers = LeftoverPortions(1, 0), uncoveredSlots = listOf(ref(4, LUNCH)))

        viewModel.onSetSlotPortions(3)

        assertEquals(listOf("setSlotPortions", ref(1, LUNCH), 3), plan.calls.single())
        assertEquals(SlotPortionsPrompt.Uncovered(ref(1, LUNCH), listOf("Chili", "Rice"), listOf(ref(4, LUNCH))), week.slotPortionsPrompt)

        // The prompt belongs to the slot: another slot doesn't show it, and coming back doesn't bring it back.
        viewModel.onSlotClick(ref(0, DINNER))
        assertNull(week.slotPortionsPrompt)
        viewModel.onSlotClick(ref(1, LUNCH))
        assertNull(week.slotPortionsPrompt)
    }

    @Test
    fun `a leftovers slot shows its meal's unassigned portions`() = runWithState {
        planChili()
        viewModel.onSlotClick(ref(1, LUNCH))

        // 6 cooked, 2 eaten at dinner, 1 at tomorrow's lunch.
        assertEquals(3, (week.detail as SlotDetailUi.Leftovers).unassigned)
    }

    @Test
    fun `skip slots and cooked meals have no portions to set`() = runWithState {
        planChili()
        fixture.meal(2, "Stew", status = MealStatus.COOKED, leftoverPortions = 0)
        fixture.cook(2, 0, LUNCH)
        plan.entries.value = fixture.entries()
        kitchen.state.value = fixture.kitchen()

        viewModel.onSlotClick(ref(2, DINNER))
        viewModel.onSetSlotPortions(3)
        viewModel.onSlotClick(ref(0, LUNCH))
        viewModel.onSetSlotPortions(3)

        assertTrue(plan.calls.isEmpty())
    }

    @Test
    fun `a slot changed meanwhile closes the detail and says so`() = runWithState {
        planChili()
        viewModel.onSlotClick(ref(1, LUNCH))
        plan.setSlotPortionsResult = SetSlotPortionsResult.NotEditable

        viewModel.onSetSlotPortions(3)

        assertNull(week.detail)
        assertEquals(PlanMessage.SlotTaken, nextMessage())
    }

    @Test
    fun `portions that can't be saved close the detail and say so`() = runWithState {
        planChili()
        plan.failing = setOf("setSlotPortions")
        viewModel.onSlotClick(ref(3, DINNER))

        viewModel.onSetSlotPortions(4)

        assertNull(week.detail)
        assertEquals(PlanMessage.SaveFailed, nextMessage())
    }

    @Test
    fun `cooking more that can't be saved says so`() = runWithState {
        planChili()
        plan.failing = setOf("setPortions")
        viewModel.onSlotClick(ref(0, DINNER))
        plan.setSlotPortionsResult = SetSlotPortionsResult.Set(cook = CookPortions(1, cooks = 6, eaten = 7))
        viewModel.onSetSlotPortions(6)

        viewModel.onScaleCook()

        assertEquals(listOf("setPortions", 1L, 7), plan.calls.last())
        assertNull(week.detail)
        assertEquals(PlanMessage.SaveFailed, nextMessage())
    }

    private companion object {
        val MONDAY: LocalDate = TODAY.minusDays(1)
        val FAR_FUTURE: LocalDate = LocalDate.of(9999, 12, 31)
    }
}
