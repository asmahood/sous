package com.asmahood.sous.ui.plan

import com.asmahood.sous.data.plan.AddMealResult
import com.asmahood.sous.data.plan.AssignLeftoversResult
import com.asmahood.sous.data.plan.LeftoverAssignment
import com.asmahood.sous.data.plan.LeftoverOption
import com.asmahood.sous.data.plan.MoveMealResult
import com.asmahood.sous.data.plan.SetSeasoningResult
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.ui.compose.SeasoningUi
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.pairing.MarinadeTiming
import com.asmahood.sous.engine.plan.LeftoverFill
import com.asmahood.sous.engine.plan.LeftoverSlot
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.navigation.AddMeal
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import com.asmahood.sous.ui.today.recipe
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import com.asmahood.sous.testing.LocaleRule
import java.util.Locale
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class AddMealViewModelTest {

    /** Weeks start on Monday: next week ends on Sun 20 Dec, 12 days after TODAY. */
    @get:Rule
    val localeRule = LocaleRule(Locale.UK)


    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val fakePlan = FakePlanRepository()
    private val kitchen = FakeKitchenStateRepository()
    private val fixture = PlanFixture()
    private val received = mutableListOf<AddMealEvent>()

    /** Tonight's dinner: 2 portions eaten here (PLAN_SETTINGS), max leftover days 2. */
    private val tonight = ref(0, DINNER)
    private var route = AddMeal(tonight)
    private val subject by lazy { AddMealViewModel(route, fakePlan, kitchen, mainDispatcherRule.dispatcher) }

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val viewModel get() = settle().let { subject }

    /** The plan fake, likewise: what it recorded after the work queued so far. */
    private val plan get() = settle().let { fakePlan }

    /** The events so far, once the work queued so far has run. */
    private val events get() = settle().let { received }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private val recipes = listOf(
        recipe(100, "Chili"),
        recipe(101, "Beef stew"),
        recipe(200, "Rice", RecipeType.SIDE),
        recipe(201, "Cornbread", RecipeType.SIDE),
    )

    private fun runWithState(route: AddMeal = AddMeal(tonight), block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        this@AddMealViewModelTest.route = route
        kitchen.state.value = fixture.kitchen(recipes = recipes)
        val collectors = listOf(
            launch { subject.uiState.collect {} },
            launch { subject.events.collect { received += it } },
        )
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collectors.forEach { it.cancel() }
        }
    }

    private val form get() = viewModel.uiState.value as AddMealUiState.Form
    private val leftovers get() = viewModel.uiState.value as AddMealUiState.Leftovers
    private val pick get() = leftovers.pick!!

    private fun row(ref: SlotRef) = pick.rows.single { it.ref == ref }

    private fun option(mealId: Long = 1, lastDate: LocalDate? = TODAY.plusDays(2)) =
        LeftoverOption(mealId, "Chili", MealStatus.PLANNED, portions = 4, lastDate = lastDate, frozen = false)

    // ---- The meal (AC1, AC2) ----

    @Test
    fun `loading until the kitchen state is computed`() = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        try {
            testScheduler.runCurrent()

            assertEquals(AddMealUiState.Loading, viewModel.uiState.value)
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `an empty form eats the slot's portions and can't be saved`() = runWithState {
        assertEquals(tonight, form.slot)
        assertNull(form.main)
        assertEquals(2, form.portions)
        assertEquals(2, form.eatsHere)
        assertEquals(0, form.leftovers)
        assertFalse(form.canSave)
    }

    @Test
    fun `the route pre-fills the main and sides, with the main's default portions`() {
        plan.defaultPortions = { type, id -> if (type == DINNER && id == 100L) 4 else null }
        runWithState(AddMeal(tonight, recipeId = 100, sideRecipeIds = listOf(200))) {
            assertEquals("Chili", form.main?.name)
            assertEquals(listOf("Rice"), form.sides.map { it.name })
            assertEquals(4, form.portions)
            assertEquals(2, form.leftovers)
            assertTrue(form.canSave)
        }
    }

    @Test
    fun `portions from the route stick when the main changes`() {
        plan.defaultPortions = { _, _ -> 4 }
        runWithState(AddMeal(tonight, recipeId = 100, portions = 6)) {
            assertEquals(6, form.portions)

            viewModel.onPickMain()
            viewModel.onPick(101)

            assertEquals("Beef stew", form.main?.name)
            assertEquals(6, form.portions)
        }
    }

    @Test
    fun `portions follow the main until they are changed by hand`() = runWithState {
        plan.defaultPortions = { _, id -> if (id == 100L) 4 else 8 }

        viewModel.onPickMain()
        viewModel.onPick(100)
        assertEquals(4, form.portions)

        viewModel.onPickMain()
        viewModel.onPick(101)
        assertEquals(8, form.portions)

        viewModel.onPortionsChange(5)
        viewModel.onPickMain()
        viewModel.onPick(100)
        assertEquals(5, form.portions)
    }

    @Test
    fun `portions stay between 1 and 99`() = runWithState {
        viewModel.onPortionsChange(0)
        assertEquals(1, form.portions)

        viewModel.onPortionsChange(100)
        assertEquals(99, form.portions)
    }

    @Test
    fun `the main picker searches mains with their buckets`() = runWithState {
        viewModel.onPickMain()

        assertEquals(DishRole.MAIN, form.picker?.role)
        assertEquals(setOf("Chili", "Beef stew"), form.picker!!.candidates.map { it.name }.toSet())

        viewModel.onPickerQueryChange("stew")

        assertEquals(listOf("Beef stew"), form.picker!!.candidates.map { it.name })
        assertEquals(form.picker!!.candidates.single().bucket, viewModel.let { kitchen.state.value!!.matches[101]?.bucket })

        viewModel.onDismissPicker()
        assertNull(form.picker)
        assertNull(form.main)
    }

    @Test
    fun `the side picker leaves out the sides already picked, and sides can be removed`() = runWithState {
        viewModel.onAddSide()
        viewModel.onPick(200)
        viewModel.onAddSide()

        assertEquals(listOf("Cornbread"), form.picker!!.candidates.map { it.name })

        viewModel.onPick(201)
        assertEquals(listOf("Rice", "Cornbread"), form.sides.map { it.name })

        viewModel.onRemoveSide(200)
        assertEquals(listOf("Cornbread"), form.sides.map { it.name })
    }

    @Test
    fun `saving plans the meal and finishes when it has no leftovers`() {
        plan.defaultPortions = { _, _ -> 2 }
        runWithState(AddMeal(tonight, recipeId = 100, sideRecipeIds = listOf(200))) {
            plan.addResult = AddMealResult.Added(7, 2)

            viewModel.onSave()

            assertEquals(listOf("addMeal", tonight, 100L, listOf(200L), 2), plan.calls.single())
            assertEquals(listOf(AddMealEvent.Finished(MealAdded(listOf("Chili", "Rice"), tonight, emptyList()))), events)
        }
    }

    @Test
    fun `saving before the default portions load leaves them to the plan`() = runWithState(AddMeal(tonight, recipeId = 100)) {
        viewModel.onSave()

        assertEquals(listOf("addMeal", tonight, 100L, emptyList<Long>(), "default"), plan.calls.single())
    }

    @Test
    fun `a slot filled meanwhile is reported and the form stays`() = runWithState(AddMeal(tonight, recipeId = 100)) {
        plan.addResult = AddMealResult.SlotTaken(PlanSlot(tonight.date, DINNER, SlotKind.SKIP))

        viewModel.onSave()

        assertEquals(listOf(AddMealEvent.Message(AddMealMessage.SlotTaken)), events)
        assertFalse(form.saving)
        assertTrue(form.canSave)
    }

    @Test
    fun `a deleted recipe is reported`() = runWithState(AddMeal(tonight, recipeId = 100)) {
        plan.addResult = AddMealResult.RecipeNotFound

        viewModel.onSave()

        assertEquals(listOf(AddMealEvent.Message(AddMealMessage.RecipeGone)), events)
    }

    @Test
    fun `a pre-filled recipe that no longer exists isn't picked`() = runWithState(AddMeal(tonight, recipeId = 999, sideRecipeIds = listOf(998))) {
        assertNull(form.main)
        assertTrue(form.sides.isEmpty())
        assertFalse(form.canSave)
    }

    // ---- Leftovers (AC3) ----

    /** Chili (& Rice) planned tonight cooking 6: 4 leftover, the fill taking tomorrow's lunch and dinner. */
    private fun saveWithLeftovers(fill: LeftoverFill = LeftoverFill(listOf(LeftoverSlot(TODAY.plusDays(1), LUNCH, 1), LeftoverSlot(TODAY.plusDays(1), DINNER, 2)), 1)) {
        plan.addResult = AddMealResult.Added(1, 6)
        plan.fill = fill
        viewModel.onPickMain()
        viewModel.onPick(100)
        viewModel.onAddSide()
        viewModel.onPick(200)
        viewModel.onPortionsChange(6)
        viewModel.onSave()
    }

    @Test
    fun `leftovers show the suggested fill`() = runWithState {
        saveWithLeftovers()

        assertEquals(4, leftovers.total)
        assertEquals(listOf("Chili", "Rice"), leftovers.dishes)
        assertEquals(listOf(LeftoverSlotUi(ref(1, LUNCH), 1), LeftoverSlotUi(ref(1, DINNER), 2)), leftovers.suggestion)
        assertEquals(1, leftovers.suggestionUnassigned)
        assertNull(leftovers.pick)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `a suggested slot after next week isn't offered, its portions left unassigned`() = runWithState {
        // Next week ends on Sun 20 Dec, 12 days after TODAY.
        saveWithLeftovers(LeftoverFill(listOf(LeftoverSlot(TODAY.plusDays(12), LUNCH, 1), LeftoverSlot(TODAY.plusDays(13), LUNCH, 2)), 1))

        assertEquals(4, leftovers.total)
        assertEquals(listOf(LeftoverSlotUi(ref(12, LUNCH), 1)), leftovers.suggestion)
        assertEquals(3, leftovers.suggestionUnassigned)
    }

    @Test
    fun `accepting assigns the suggested slots and finishes`() = runWithState {
        saveWithLeftovers()
        plan.assignResult = { slots ->
            AssignLeftoversResult.Assigned(slots.map { PlanSlot(it.slot.date, it.slot.mealType, SlotKind.LEFTOVERS, 1) })
        }

        viewModel.onAcceptSuggestion()

        assertEquals(listOf("assignLeftovers", 1L, listOf(LeftoverAssignment(ref(1, LUNCH)), LeftoverAssignment(ref(1, DINNER)))), plan.calls.last())
        assertEquals(
            AddMealEvent.Finished(MealAdded(listOf("Chili", "Rice"), tonight, listOf(ref(1, LUNCH), ref(1, DINNER)))),
            events.single(),
        )
    }

    @Test
    fun `not now keeps the meal with its leftovers unassigned`() = runWithState {
        saveWithLeftovers()

        viewModel.onNotNow()

        assertEquals(AddMealEvent.Finished(MealAdded(listOf("Chili", "Rice"), tonight, emptyList())), events.single())
        assertEquals(1, plan.calls.size)
    }

    @Test
    fun `picking slots says why each slot that can't take them is disabled`() = runWithState {
        fixture.meal(2, "Roast chicken", portions = 2)
        fixture.cook(2, 1, DINNER)
        fixture.skip(2, DINNER)
        kitchen.state.value = fixture.kitchen(recipes = recipes)
        // Good through tomorrow only: the day after is past use-by.
        plan.leftoverOptions = { slot -> if (slot == ref(1, LUNCH)) listOf(option(mealId = 9), option(lastDate = TODAY.plusDays(1))) else emptyList() }
        saveWithLeftovers(LeftoverFill(listOf(LeftoverSlot(TODAY.plusDays(1), LUNCH, 1)), 3))

        viewModel.onPickSlots()

        assertEquals(
            listOf(ref(0, LUNCH), ref(1, LUNCH), ref(1, DINNER), ref(2, LUNCH), ref(2, DINNER)),
            pick.rows.map { it.ref },
        )
        assertEquals(DisabledReason.BeforeCook, row(ref(0, LUNCH)).disabled)
        assertNull(row(ref(1, LUNCH)).disabled)
        assertTrue(row(ref(1, LUNCH)).checked)
        assertEquals(DisabledReason.Taken(listOf("Roast chicken")), row(ref(1, DINNER)).disabled)
        assertEquals(DisabledReason.PastUseBy(TODAY.plusDays(1)), row(ref(2, LUNCH)).disabled)
        assertEquals(DisabledReason.Skipped, row(ref(2, DINNER)).disabled)
        assertEquals(3, pick.unassigned)
        assertFalse(pick.loading)
    }

    @Test
    fun `ticking counts the unassigned portions and disables slots that need more`() = runWithState {
        plan.leftoverOptions = { listOf(option()) }
        saveWithLeftovers(LeftoverFill(listOf(LeftoverSlot(TODAY.plusDays(1), DINNER, 2)), 2))
        viewModel.onPickSlots()

        viewModel.onToggleSlot(ref(1, LUNCH))
        viewModel.onToggleSlot(ref(2, LUNCH))

        // 4 - 2 - 1 - 1: nothing left for the day after's dinner.
        assertEquals(0, pick.unassigned)
        assertEquals(DisabledReason.NotEnough, row(ref(2, DINNER)).disabled)
        assertTrue(row(ref(1, DINNER)).checked)

        viewModel.onToggleSlot(ref(2, DINNER))
        assertFalse(row(ref(2, DINNER)).checked)

        viewModel.onToggleSlot(ref(1, DINNER))
        assertEquals(2, pick.unassigned)
        assertNull(row(ref(2, DINNER)).disabled)

        viewModel.onAssign()

        assertEquals(listOf("assignLeftovers", 1L, listOf(LeftoverAssignment(ref(1, LUNCH)), LeftoverAssignment(ref(2, LUNCH)))), plan.calls.last())
    }

    @Test
    fun `nothing ticked can't be assigned`() = runWithState {
        plan.leftoverOptions = { listOf(option()) }
        saveWithLeftovers(LeftoverFill(emptyList(), 4))
        viewModel.onPickSlots()

        assertFalse(pick.canAssign)
        viewModel.onAssign()
        assertEquals(1, plan.calls.size)

        viewModel.onDismissPick()
        assertNull(leftovers.pick)
    }

    @Test
    fun `a refused assignment is reported and the slots shown as they are now`() = runWithState {
        plan.leftoverOptions = { listOf(option()) }
        saveWithLeftovers()
        plan.assignResult = { AssignLeftoversResult.NotEnoughPortions(ref(1, DINNER), 1) }

        viewModel.onAcceptSuggestion()

        assertEquals(AddMealEvent.Message(AddMealMessage.NotEnough(ref(1, DINNER), 1)), events.single())
        assertFalse(leftovers.saving)
        assertTrue(row(ref(1, LUNCH)).checked)
        assertTrue(row(ref(1, DINNER)).checked)
    }

    @Test
    fun `a meal removed meanwhile finishes with nothing to report`() = runWithState {
        saveWithLeftovers()
        plan.assignResult = { AssignLeftoversResult.MealNotFound }

        viewModel.onAcceptSuggestion()

        assertEquals(
            listOf(AddMealEvent.Message(AddMealMessage.MealGone), AddMealEvent.Finished(null)),
            events,
        )
    }

    // ---- Too late to marinate (#15 AC5) ----

    /** Pork chops, marinated 12 h, planned tonight with Teriyaki marinade, but it's 9:00 and dinner is at 18:00. */
    private fun tooLateTonight() {
        kitchen.state.value = fixture.kitchen(
            recipes = recipes + listOf(
                // The chops marinate 12 h: the time is the dish's (#387).
                recipe(300, "Pork chops").copy(seasoning = Seasoning.MARINATED, marinateMinHours = 12.0),
                recipe(320, "Teriyaki marinade", RecipeType.MARINADE),
                recipe(321, "Lemon marinade", RecipeType.MARINADE),
            ),
        )
        plan.addResult = AddMealResult.Added(7, 2, seasoningId = 320, tooLate = timing(320, tonight, 12.0))
    }

    private fun timing(id: Long, slot: SlotRef, hours: Double) =
        MarinadeTiming(id, dishId = 0, mealAt = slot.date.atTime(18, 0).atZone(ZoneOffset.UTC), marinateMinHours = hours, marinateMaxHours = null)

    private val porkChops = AddMeal(tonight, recipeId = 300, portions = 2)

    @Test
    fun `a marinade too late to marinate is warned about before the leftovers`() = runWithState(porkChops) {
        tooLateTonight()

        viewModel.onSave()

        assertEquals(TooLateUi("Teriyaki marinade", 12.0, tonight), form.tooLate)
        assertTrue(form.saving)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `keeping it goes on as planned`() = runWithState(porkChops) {
        tooLateTonight()
        viewModel.onSave()

        viewModel.onTooLateKeep()

        assertEquals(listOf(AddMealEvent.Finished(MealAdded(listOf("Pork chops"), tonight, emptyList()))), events)
    }

    @Test
    fun `another day offers the empty slots with time to marinate, and moves the meal there`() = runWithState(porkChops) {
        tooLateTonight()
        viewModel.onSave()

        viewModel.onTooLateMove()

        val targets = form.moveTargets!!
        assertNull(form.tooLate)
        assertEquals(ref(1, LUNCH), targets.first()) // tomorrow noon: started by midnight
        assertFalse(ref(0, LUNCH) in targets)
        assertFalse(ref(0, DINNER) in targets)
        // Today through the end of next week (Sun 20 Dec), less tonight and today's lunch.
        assertEquals(13 * 2 - 2, targets.size)
        assertEquals(ref(12, DINNER), targets.last())

        viewModel.onMoveTo(ref(1, DINNER))

        assertEquals(listOf("moveMeal", 7L, ref(1, DINNER)), plan.calls.last())
        assertEquals(listOf(AddMealEvent.Finished(MealAdded(listOf("Pork chops"), ref(1, DINNER), emptyList()))), events)
    }

    @Test
    fun `backing out of the slots or the picker shows the warning again`() = runWithState(porkChops) {
        tooLateTonight()
        viewModel.onSave()

        viewModel.onTooLateMove()
        viewModel.onDismissTooLateChoice()
        assertNull(form.moveTargets)
        assertEquals("Teriyaki marinade", form.tooLate?.marinade)

        viewModel.onTooLateOtherMarinade()
        assertNull(form.tooLate)
        viewModel.onDismissTooLateChoice()
        assertNull(form.seasoningPicker)
        assertEquals("Teriyaki marinade", form.tooLate?.marinade)
    }

    @Test
    fun `another marinade is saved to the meal, then planning goes on`() = runWithState(porkChops) {
        tooLateTonight()
        viewModel.onSave()

        viewModel.onTooLateOtherMarinade()

        val picker = form.seasoningPicker!!
        assertEquals(listOf(320L, 321L), picker.options.map { it.recipeId }.sorted())
        assertEquals(320L, picker.selected)

        viewModel.onChooseSeasoning(321)

        assertEquals(listOf("setSeasoning", 7L, 321L), plan.calls.last())
        assertEquals(listOf(AddMealEvent.Finished(MealAdded(listOf("Pork chops"), tonight, emptyList()))), events)
    }

    @Test
    fun `another marinade that is too late as well is warned about again`() = runWithState(porkChops) {
        tooLateTonight()
        plan.setSeasoningResult = SetSeasoningResult.Set(tooLate = timing(321, tonight, 2.0).copy(marinateMinHours = 10.0))
        viewModel.onSave()
        viewModel.onTooLateOtherMarinade()

        viewModel.onChooseSeasoning(321)

        assertEquals(TooLateUi("Lemon marinade", 10.0, tonight), form.tooLate)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `the meal gone meanwhile finishes with nothing to report`() = runWithState(porkChops) {
        tooLateTonight()
        plan.moveResult = MoveMealResult.NotFound
        viewModel.onSave()
        viewModel.onTooLateMove()

        viewModel.onMoveTo(ref(1, DINNER))

        assertEquals(
            listOf(AddMealEvent.Message(AddMealMessage.MealGone), AddMealEvent.Finished(null)),
            events,
        )
    }

    @Test
    fun `a move that can't be saved goes back to the slots and says so`() = runWithState(porkChops) {
        tooLateTonight()
        plan.failing = setOf("moveMeal")
        viewModel.onSave()
        viewModel.onTooLateMove()

        viewModel.onMoveTo(ref(1, DINNER))

        assertEquals(listOf<AddMealEvent>(AddMealEvent.Message(AddMealMessage.SaveFailed)), events)
        assertTrue(form.moveTargets!!.isNotEmpty())

        // Not stuck: a second try goes through.
        plan.failing = emptySet()
        viewModel.onMoveTo(ref(1, DINNER))
        assertEquals(AddMealEvent.Finished(MealAdded(listOf("Pork chops"), ref(1, DINNER), emptyList())), events.last())
    }

    @Test
    fun `another marinade that can't be saved goes back to the picker and says so`() = runWithState(porkChops) {
        tooLateTonight()
        plan.failing = setOf("setSeasoning")
        viewModel.onSave()
        viewModel.onTooLateOtherMarinade()

        viewModel.onChooseSeasoning(321)

        assertEquals(listOf<AddMealEvent>(AddMealEvent.Message(AddMealMessage.SaveFailed)), events)
        assertEquals(320L, form.seasoningPicker!!.selected)
        assertNull(form.tooLate)

        plan.failing = emptySet()
        viewModel.onChooseSeasoning(321)
        assertEquals(AddMealEvent.Finished(MealAdded(listOf("Pork chops"), tonight, emptyList())), events.last())
    }

    // ---- A chosen rub or marinade (a composed meal's, #34 AC6) ----

    /** Pork chops with rice, Lemon marinade chosen while composing; Add meal pre-selects Teriyaki. */
    private fun composed(seasoningId: Long?) =
        AddMeal(tonight, recipeId = 300, sideRecipeIds = listOf(200), portions = 2, seasoningId = seasoningId, seasoningChosen = true)

    private fun porkChopsKitchen() {
        kitchen.state.value = fixture.kitchen(
            recipes = recipes + listOf(
                // The chops marinate 12 h: the time is the dish's (#387).
                recipe(300, "Pork chops").copy(seasoning = Seasoning.MARINATED, marinateMinHours = 12.0),
                recipe(320, "Teriyaki marinade", RecipeType.MARINADE),
                recipe(321, "Lemon marinade", RecipeType.MARINADE),
            ),
        )
    }

    private val plannedPorkChops = AddMealEvent.Finished(MealAdded(listOf("Pork chops", "Rice"), tonight, emptyList()))

    @Test
    fun `a chosen marinade replaces the pre-selected one, then planning goes on`() = runWithState(composed(321)) {
        porkChopsKitchen()
        plan.addResult = AddMealResult.Added(7, 2, seasoningId = 320)

        viewModel.onSave()

        assertEquals(
            listOf(listOf("addMeal", tonight, 300L, listOf(200L), 2), listOf<Any>("setSeasoning", 7L, 321L)),
            plan.calls,
        )
        assertEquals(listOf(plannedPorkChops), events)
    }

    @Test
    fun `a side's chosen glaze replaces the pre-selected one on that side's dish`() = runWithState(
        composed(320).copy(sideSeasoningIds = listOf(331L)),
    ) {
        porkChopsKitchen()
        plan.addResult = AddMealResult.Added(7, 2, seasoningId = 320, sideSeasoningIds = mapOf(200L to 330L), sideDishIds = mapOf(200L to 72L))

        viewModel.onSave()

        assertEquals(
            listOf(listOf("addMeal", tonight, 300L, listOf(200L), 2), listOf<Any>("setSeasoning", 7L, 331L, "for 72")),
            plan.calls,
        )
        assertEquals(listOf(plannedPorkChops), events)
    }

    @Test
    fun `a side's None this time removes its glaze, and one chosen as pre-selected changes nothing`() = runWithState(
        composed(320).copy(sideRecipeIds = listOf(200, 201), sideSeasoningIds = listOf(0L, 340L)),
    ) {
        porkChopsKitchen()
        plan.addResult = AddMealResult.Added(
            7,
            2,
            seasoningId = 320,
            sideSeasoningIds = mapOf(200L to 330L, 201L to 340L),
            sideDishIds = mapOf(200L to 72L, 201L to 73L),
        )

        viewModel.onSave()

        assertEquals(listOf(listOf<Any>("setSeasoning", 7L, "none", "for 72")), plan.calls.filter { it.first() == "setSeasoning" })
    }

    @Test
    fun `None this time removes the pre-selected marinade, so the meal has no seasoning dish`() = runWithState(composed(null)) {
        porkChopsKitchen()
        plan.addResult = AddMealResult.Added(7, 2, seasoningId = 320, tooLate = timing(320, tonight, 12.0))

        viewModel.onSave()

        assertEquals(listOf<Any>("setSeasoning", 7L, "none"), plan.calls.last())
        // The pre-selected marinade's too-late warning went with it.
        assertNull(form.tooLate)
        assertEquals(listOf(plannedPorkChops), events)
    }

    @Test
    fun `a chosen marinade that is the pre-selected one is left as it is`() = runWithState(composed(320)) {
        porkChopsKitchen()
        plan.addResult = AddMealResult.Added(7, 2, seasoningId = 320)

        viewModel.onSave()

        assertEquals("addMeal", plan.calls.single().first())
        assertEquals(listOf(plannedPorkChops), events)
    }

    @Test
    fun `without a chosen seasoning the pre-selected one stays`() =
        runWithState(AddMeal(tonight, recipeId = 300, sideRecipeIds = listOf(200), portions = 2)) {
            porkChopsKitchen()
            plan.addResult = AddMealResult.Added(7, 2, seasoningId = 320)

            viewModel.onSave()

            assertEquals("addMeal", plan.calls.single().first())
            assertEquals(listOf(plannedPorkChops), events)
        }

    @Test
    fun `a chosen marinade too late to marinate is warned about, selected in the picker`() = runWithState(composed(321)) {
        porkChopsKitchen()
        plan.addResult = AddMealResult.Added(7, 2, seasoningId = 320)
        plan.setSeasoningResult = SetSeasoningResult.Set(tooLate = timing(321, tonight, 10.0))

        viewModel.onSave()

        assertEquals(TooLateUi("Lemon marinade", 10.0, tonight), form.tooLate)
        assertTrue(events.isEmpty())
        viewModel.onTooLateOtherMarinade()
        assertEquals(321L, form.seasoningPicker!!.selected)
    }

    @Test
    fun `a chosen marinade on time takes away the pre-selected one's warning`() = runWithState(composed(321)) {
        porkChopsKitchen()
        plan.addResult = AddMealResult.Added(7, 2, seasoningId = 320, tooLate = timing(320, tonight, 12.0))

        viewModel.onSave()

        assertNull(form.tooLate)
        assertEquals(listOf(plannedPorkChops), events)
    }

    @Test
    fun `a chosen marinade deleted meanwhile is reported and the pre-selected one is checked instead`() =
        runWithState(composed(321)) {
            porkChopsKitchen()
            plan.addResult = AddMealResult.Added(7, 2, seasoningId = 320, tooLate = timing(320, tonight, 12.0))
            plan.setSeasoningResult = SetSeasoningResult.RecipeNotFound

            viewModel.onSave()

            assertEquals(listOf<AddMealEvent>(AddMealEvent.Message(AddMealMessage.RecipeGone)), events)
            assertEquals(TooLateUi("Teriyaki marinade", 12.0, tonight), form.tooLate)
        }

    @Test
    fun `a chosen marinade that can't be saved says so and goes on with the pre-selected one`() = runWithState(composed(321)) {
        porkChopsKitchen()
        plan.addResult = AddMealResult.Added(7, 2, seasoningId = 320)
        plan.failing = setOf("setSeasoning")

        viewModel.onSave()

        assertEquals(listOf(AddMealEvent.Message(AddMealMessage.SaveFailed), plannedPorkChops), events)
    }

    @Test
    fun `a meal removed before its marinade is set is gone`() = runWithState(composed(321)) {
        porkChopsKitchen()
        plan.addResult = AddMealResult.Added(7, 2, seasoningId = 320)
        plan.setSeasoningResult = SetSeasoningResult.MealNotFound

        viewModel.onSave()

        assertEquals(listOf(AddMealEvent.Message(AddMealMessage.MealGone), AddMealEvent.Finished(null)), events)
    }

    // ---- Each seasoned dish's seasoning on the form (#389) ----

    private fun seasonedKitchen() {
        kitchen.state.value = fixture.kitchen(
            recipes = recipes + listOf(
                recipe(300, "Pork chops").copy(seasoning = Seasoning.RUBBED),
                recipe(310, "Cajun rub", RecipeType.SPICE_RUB),
                recipe(311, "Jerk rub", RecipeType.SPICE_RUB),
                recipe(400, "Carrots", RecipeType.SIDE).copy(seasoning = Seasoning.GLAZED),
                recipe(330, "Honey glaze", RecipeType.GLAZE),
            ),
        )
    }

    private val chopsAndCarrots = AddMeal(tonight, recipeId = 300, sideRecipeIds = listOf(400), portions = 2)

    @Test
    fun `a seasoned dish with nothing to start from says so, and saving doesn't need one`() = runWithState(chopsAndCarrots) {
        seasonedKitchen()

        assertEquals(
            listOf(SeasoningUi(Seasoning.RUBBED, null, null, 300), SeasoningUi(Seasoning.GLAZED, null, null, 400)),
            form.seasonings,
        )
        assertTrue(form.canSave)

        plan.addResult = AddMealResult.Added(7, 2, sideDishIds = mapOf(400L to 21L))
        viewModel.onSave()

        assertTrue(plan.calls.none { it.first() == "setSeasoning" })
        assertEquals(listOf(AddMealEvent.Finished(MealAdded(listOf("Pork chops", "Carrots"), tonight, emptyList()))), events)
    }

    @Test
    fun `the picker offers the main's library, and its choice is saved with the meal`() = runWithState(chopsAndCarrots) {
        seasonedKitchen()

        viewModel.onOpenSeasoningPicker(300)
        val picker = form.seasoningPicker!!
        assertEquals(Seasoning.RUBBED, picker.kind)
        assertTrue(picker.usedBefore.isEmpty())
        assertEquals(listOf(310L, 311L), picker.library.map { it.option.recipeId })
        assertNull(picker.askAi?.mealId)

        viewModel.onChooseSeasoning(311)

        assertNull(form.seasoningPicker)
        assertEquals(SeasoningUi(Seasoning.RUBBED, 311, "Jerk rub", 300), form.seasonings.first())

        plan.addResult = AddMealResult.Added(7, 2, sideDishIds = mapOf(400L to 21L))
        viewModel.onSave()

        assertTrue(listOf("setSeasoning", 7L, 311L) in plan.calls)
    }

    @Test
    fun `a side's choice is saved to that side, and None this time replaces the pre-selected one`() = runWithState(chopsAndCarrots) {
        seasonedKitchen()

        viewModel.onOpenSeasoningPicker(400)
        assertEquals(Seasoning.GLAZED, form.seasoningPicker!!.kind)
        viewModel.onChooseSeasoning(330)
        viewModel.onOpenSeasoningPicker(300)
        viewModel.onChooseSeasoning(null)

        assertEquals(
            listOf(SeasoningUi(Seasoning.RUBBED, null, null, 300, noneChosen = true), SeasoningUi(Seasoning.GLAZED, 330, "Honey glaze", 400)),
            form.seasonings,
        )

        // Add meal pre-selected the Cajun rub for the chops.
        plan.addResult = AddMealResult.Added(7, 2, seasoningId = 310, sideDishIds = mapOf(400L to 21L))
        viewModel.onSave()

        assertTrue(listOf("setSeasoning", 7L, 330L, "for 21") in plan.calls)
        assertTrue(listOf("setSeasoning", 7L, "none") in plan.calls)
    }

    @Test
    fun `taking a side off drops its choice, and dismissing the picker keeps the form`() = runWithState(chopsAndCarrots) {
        seasonedKitchen()

        viewModel.onOpenSeasoningPicker(400)
        viewModel.onDismissSeasoningPicker()
        assertNull(form.seasoningPicker)

        viewModel.onOpenSeasoningPicker(400)
        viewModel.onChooseSeasoning(330)
        viewModel.onRemoveSide(400)

        assertEquals(listOf(300L), form.seasonings.map { it.baseId })
        plan.addResult = AddMealResult.Added(7, 2)
        viewModel.onSave()
        assertTrue(plan.calls.none { it.first() == "setSeasoning" })
    }
}
