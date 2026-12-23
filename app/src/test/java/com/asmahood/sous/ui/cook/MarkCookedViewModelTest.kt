package com.asmahood.sous.ui.cook

import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.cook.CookSessionRecord
import com.asmahood.sous.data.cook.CookUndoStore
import com.asmahood.sous.data.cook.Leftovers
import com.asmahood.sous.data.cook.MarkCookedResult
import com.asmahood.sous.data.cook.TrialSeasoning
import com.asmahood.sous.data.cook.TrialSeasoningStore
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.note.FakeCookNoteRepository
import com.asmahood.sous.engine.cook.AllocationSource
import com.asmahood.sous.engine.cook.CookDish
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealSubstitution
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.notifications.reminder.CookReminderSpec
import com.asmahood.sous.notifications.reminder.FakeCookReminderScheduler
import com.asmahood.sous.notifications.reminder.FakeCookSessionStore
import com.asmahood.sous.notifications.timer.CookTimerTarget
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.compose.SeasoningUi
import com.asmahood.sous.ui.cook.CookFixtures.BY_LEEK
import com.asmahood.sous.ui.cook.CookFixtures.BY_ONION
import com.asmahood.sous.ui.cook.CookFixtures.CHICKEN_LINE
import com.asmahood.sous.ui.cook.CookFixtures.LEEK
import com.asmahood.sous.ui.cook.CookFixtures.ONION
import com.asmahood.sous.ui.cook.CookFixtures.PEPPER_LINE
import com.asmahood.sous.ui.cook.CookFixtures.RUB
import com.asmahood.sous.ui.cook.CookFixtures.SALT
import com.asmahood.sous.ui.cook.CookFixtures.SALT_BATCH_A
import com.asmahood.sous.ui.cook.CookFixtures.SALT_BATCH_B
import com.asmahood.sous.ui.cook.CookFixtures.SALT_LINE
import com.asmahood.sous.ui.cook.CookFixtures.SHALLOT
import com.asmahood.sous.ui.cook.CookFixtures.SHALLOT_LINE
import com.asmahood.sous.ui.cook.CookFixtures.SOUP
import com.asmahood.sous.ui.cook.CookFixtures.SOUR_CREAM_LINE
import com.asmahood.sous.ui.cook.CookFixtures.STEW
import com.asmahood.sous.ui.cook.CookFixtures.TODAY
import com.asmahood.sous.ui.cook.CookFixtures.TOMATO_LINE
import com.asmahood.sous.ui.navigation.MarkCooked
import com.asmahood.sous.ui.plan.FakePlanRepository
import com.asmahood.sous.ui.recipes.RecipeDetailViewModel
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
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

@RunWith(SousTestRunner::class)
class MarkCookedViewModelTest {

    private companion object {
        const val JAR = 400L
        const val RICE = 5L
    }

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val kitchen = FakeKitchenStateRepository()
    private val fakeCooks = FakeCookRepository()
    private val undoStore = CookUndoStore()
    private val fakeNotes = FakeCookNoteRepository()
    private val fakePlans = FakePlanRepository()
    private val trialStore = TrialSeasoningStore()
    private val sessionClock = Clock.fixed(Instant.parse("2026-12-12T17:00:00Z"), ZoneOffset.UTC)
    private val sessions = FakeCookSessionStore(sessionClock)
    private val reminders = FakeCookReminderScheduler(sessions, sessionClock)
    private val received = mutableListOf<MarkCookedEvent>()

    /** The fakes, once the work queued so far has run: what they recorded after the last call. */
    private val cooks get() = settle().let { fakeCooks }
    private val store get() = settle().let { undoStore }
    private val notes get() = settle().let { fakeNotes }

    /** The events so far, once the work queued so far has run. */
    private val events get() = settle().let { received }

    /** Runs the ViewModel work queued so far: a recompute, an edit or a save. */
    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private fun TestScope.viewModel(
        route: MarkCooked = MarkCooked(recipeId = STEW, portions = 4),
        state: KitchenState? = CookFixtures.state(),
        saved: Map<String, Any?> = emptyMap(),
    ): MarkCookedViewModel {
        kitchen.state.value = state
        val viewModel = MarkCookedViewModel(
            SavedStateHandle(
                listOfNotNull(
                    route.recipeId?.let { "recipeId" to it },
                    route.portions?.let { "portions" to it },
                    route.mealId?.let { "mealId" to it },
                    route.substitutes?.let { "substitutes" to it },
                    route.seasoningId?.let { "seasoningId" to it },
                    route.sideRecipeIds.takeIf { it.isNotEmpty() }?.let { "sideRecipeIds" to it.toLongArray() },
                    route.sideSeasoningIds.takeIf { it.isNotEmpty() }?.let { "sideSeasoningIds" to it.toLongArray() },
                ).toMap() + saved,
            ),
            kitchen,
            fakeCooks,
            undoStore,
            mainDispatcherRule.dispatcher,
            fakeNotes,
            fakePlans,
            trialStore,
            reminders,
        )
        backgroundScope.launch { viewModel.uiState.collect {} }
        backgroundScope.launch { viewModel.events.collect { received += it } }
        testScheduler.runCurrent()
        return viewModel
    }

    /** The loaded state, once the work queued so far has run. */
    private val MarkCookedViewModel.loaded: MarkCookedUiState.Loaded
        get() = settle().let { uiState.value as MarkCookedUiState.Loaded }

    private fun MarkCookedUiState.Loaded.line(id: Long) = lines.single { it.lineId == id }

    // ---- Defaults ----

    @Test
    fun `an evening cook is today's dinner, eaten at dinner portions, the rest left over`() = runTest(mainDispatcherRule.dispatcher) {
        val loaded = viewModel().loaded
        assertEquals("Stew", loaded.title)
        assertEquals(MealType.DINNER, loaded.mealType)
        assertFalse(loaded.planned)
        assertEquals(PortionsView(cooked = 4, eaten = 2, leftovers = 2, toFreezer = 0, showLeftovers = true), loaded.portions)
    }

    @Test
    fun `a midday cook is lunch, eaten at lunch portions`() = runTest(mainDispatcherRule.dispatcher) {
        val loaded = viewModel(state = CookFixtures.state(now = CookFixtures.NOON)).loaded
        assertEquals(MealType.LUNCH, loaded.mealType)
        assertEquals(1, loaded.portions.eaten)
        assertEquals(3, loaded.portions.leftovers)
    }

    @Test
    fun `eaten takes the slot's own portions, capped at cooked`() = runTest(mainDispatcherRule.dispatcher) {
        val override = PlanSlot(TODAY, MealType.DINNER, SlotKind.SKIP, portions = 6)
        val loaded = viewModel(state = CookFixtures.state(planSlots = listOf(override))).loaded
        assertEquals(4, loaded.portions.eaten)
        assertEquals(0, loaded.portions.leftovers)
    }

    @Test
    fun `portions default to the recipe's servings`() = runTest(mainDispatcherRule.dispatcher) {
        val loaded = viewModel(route = MarkCooked(recipeId = STEW)).loaded
        assertEquals(2, loaded.portions.cooked)
    }

    // ---- Lines ----

    @Test
    fun `lines are scaled, with batches, expired stock flagged and shortfalls`() = runTest(mainDispatcherRule.dispatcher) {
        val loaded = viewModel().loaded
        val chicken = loaded.line(CHICKEN_LINE)
        assertEquals("800 g chicken", chicken.text)
        assertEquals("800 g", chicken.amount)
        assertEquals(listOf("600 g", "200 g"), chicken.allocations.map { it.amount })
        assertEquals(AllocationSourceView.Free, chicken.allocations[0].source)
        assertEquals(AllocationSourceView.Expired, chicken.allocations[1].source)
        assertNull(chicken.short)
        val tomato = loaded.line(TOMATO_LINE)
        assertEquals("4", tomato.amount)
        assertEquals(Location.PANTRY, tomato.allocations.single().location)
        assertEquals("3", tomato.short)
        assertTrue(loaded.hasShortfall)
        assertEquals(listOf(NotDeductedView("pepper, to taste", toTaste = true, lineId = PEPPER_LINE)), loaded.notDeducted.map { it.copy(text = it.text.lowercase()) })
    }

    @Test
    fun `editing an amount plans again, and reset goes back to the recipe`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        viewModel.onEditAmount(CHICKEN_LINE)
        val editing = viewModel.loaded.editing!!
        assertEquals("g", editing.unit)
        assertEquals(800.0, editing.amount, 0.0)

        viewModel.onAmountChange(CHICKEN_LINE, 500.0)
        val edited = viewModel.loaded.line(CHICKEN_LINE)
        assertNull(viewModel.loaded.editing)
        assertEquals("500 g", edited.amount)
        assertTrue(edited.edited)
        assertEquals(listOf("500 g"), edited.allocations.map { it.amount })

        viewModel.onResetAmount(CHICKEN_LINE)
        assertEquals("800 g", viewModel.loaded.line(CHICKEN_LINE).amount)
        assertFalse(viewModel.loaded.line(CHICKEN_LINE).edited)
    }

    @Test
    fun `setting the recipe's own amount isn't an edit`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        viewModel.onAmountChange(CHICKEN_LINE, 800.0)
        assertFalse(viewModel.loaded.line(CHICKEN_LINE).edited)
    }

    @Test
    fun `changing portions cooked rescales the lines and keeps edits`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        viewModel.onAmountChange(TOMATO_LINE, 1.0)
        viewModel.onCookedChange(2)
        assertEquals("400 g", viewModel.loaded.line(CHICKEN_LINE).amount)
        assertEquals("1", viewModel.loaded.line(TOMATO_LINE).amount)
        assertTrue(viewModel.loaded.line(TOMATO_LINE).edited)
    }

    @Test
    fun `optional lines start unused and deduct once ticked`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        val sourCream = viewModel.loaded.optional.single()
        assertFalse(sourCream.used)
        assertEquals("100 ml", sourCream.line.amount)

        viewModel.onOptionalUsedChange(SOUR_CREAM_LINE, true)
        assertTrue(viewModel.loaded.optional.single().used)
        viewModel.onConfirm()
        val plan = cooks.requests.single().plan
        assertTrue(plan.lines.any { it.recipeLineId == SOUR_CREAM_LINE })
    }

    @Test
    fun `an unused optional line isn't deducted`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        viewModel.onConfirm()
        val plan = cooks.requests.single().plan
        assertTrue(plan.lines.none { it.recipeLineId == SOUR_CREAM_LINE })
    }

    // ---- Portions ----

    @Test
    fun `leftovers follow cooked and eaten, can be corrected, and the freezer share stays within them`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        viewModel.onEatenChange(1)
        assertEquals(3, viewModel.loaded.portions.leftovers)
        viewModel.onToFreezerChange(2)
        assertEquals(1, viewModel.loaded.portions.toFridge)

        viewModel.onLeftoversChange(1)
        assertEquals(PortionsView(4, 1, 1, 1, true), viewModel.loaded.portions)

        viewModel.onCookedChange(6)
        assertEquals(PortionsView(6, 1, 5, 1, true), viewModel.loaded.portions)

        viewModel.onCookedChange(1)
        assertEquals(PortionsView(1, 1, 0, 0, true), viewModel.loaded.portions)

        viewModel.onToFreezerChange(3)
        assertEquals(0, viewModel.loaded.portions.toFreezer)
        viewModel.onEatenChange(-1)
        assertEquals(0, viewModel.loaded.portions.eaten)
    }

    // ---- Staples ----

    @Test
    fun `staples show their level, unchanged by default`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        assertEquals(listOf(StapleView(SALT, "Salt", Level.FULL, null)), viewModel.loaded.staples)
        viewModel.onConfirm()
        assertEquals(emptyMap<Long, Level>(), cooks.requests.single().stapleLevels)
    }

    @Test
    fun `a staple set Out sets every batch of it`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        viewModel.onStapleLevelChange(SALT, Level.OUT)
        assertEquals(Level.OUT, viewModel.loaded.staples.single().chosen)
        viewModel.onConfirm()
        assertEquals(mapOf(SALT_BATCH_A to Level.OUT, SALT_BATCH_B to Level.OUT), cooks.requests.single().stapleLevels)
    }

    @Test
    fun `a staple set Low leaves batches already Low alone, and tapping again undoes it`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        viewModel.onStapleLevelChange(SALT, Level.LOW)
        viewModel.onConfirm()
        assertEquals(mapOf(SALT_BATCH_A to Level.LOW), cooks.requests.single().stapleLevels)

        val again = viewModel()
        again.onStapleLevelChange(SALT, Level.LOW)
        again.onStapleLevelChange(SALT, null)
        assertNull(again.loaded.staples.single().chosen)
    }

    // ---- Seasoning (#14) ----

    @Test
    fun `a recipe cooked with the rub chosen on its view cooks both, the rub at the base's portions`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = MarkCooked(recipeId = STEW, portions = 4, seasoningId = RUB))
        assertEquals("Stew & Cajun rub", viewModel.loaded.title)
        assertTrue(viewModel.loaded.portions.showLeftovers)

        viewModel.onConfirm()
        val plan = cooks.requests.single().plan
        assertEquals(listOf(CookDish(STEW, 4), CookDish(RUB, 4)), plan.dishes)
        assertNull(plan.mealId)
    }

    @Test
    fun `a seasoning that isn't a rub or marinade, or is gone, is left out`() = runTest(mainDispatcherRule.dispatcher) {
        assertEquals("Stew", viewModel(route = MarkCooked(recipeId = STEW, portions = 4, seasoningId = SOUP)).loaded.title)
        assertEquals("Stew", viewModel(route = MarkCooked(recipeId = STEW, portions = 4, seasoningId = 999L)).loaded.title)
    }

    // ---- Sides off the plan (#298) ----

    /** The fixture recipes plus [RICE], a side with no lines. */
    private fun withRice(): KitchenState = CookFixtures.state(
        recipes = listOf(
            recipe(STEW, "Stew", RecipeType.MAIN, 2),
            recipe(RUB, "Cajun rub", RecipeType.SPICE_RUB, 1),
            recipe(SOUP, "Soup", RecipeType.MAIN, 2),
            recipe(RICE, "Rice", RecipeType.SIDE, 2),
        ),
    )

    private fun recipe(id: Long, name: String, type: RecipeType, servings: Int) = Recipe(
        id = id,
        name = name,
        type = type,
        servings = servings,
        source = RecipeSource.MANUAL,
        createdAt = CookFixtures.EVENING,
        updatedAt = CookFixtures.EVENING,
    )

    @Test
    fun `an off-plan cook with sides and a rub cooks them all at the review's portions`() = runTest(mainDispatcherRule.dispatcher) {
        val route = MarkCooked(recipeId = STEW, portions = 4, seasoningId = RUB, sideRecipeIds = listOf(RICE, SOUP))
        val viewModel = viewModel(route = route, state = withRice())
        assertEquals("Stew & Rice & Soup & Cajun rub", viewModel.loaded.title)
        assertFalse(viewModel.loaded.planned)
        assertTrue(viewModel.loaded.portions.showLeftovers)

        viewModel.onConfirm()
        val request = cooks.requests.single()
        assertEquals(listOf(CookDish(STEW, 4), CookDish(RICE, 4), CookDish(SOUP, 4), CookDish(RUB, 4)), request.plan.dishes)
        assertNull(request.plan.mealId)
        assertEquals(MealType.DINNER, request.mealType)
    }

    @Test
    fun `an off-plan side's own seasoning is cooked with it and saved for that side`() = runTest(mainDispatcherRule.dispatcher) {
        val route = MarkCooked(recipeId = STEW, portions = 4, sideRecipeIds = listOf(RICE), sideSeasoningIds = listOf(RUB))
        val viewModel = viewModel(route = route, state = withRice())
        assertEquals("Stew & Rice & Cajun rub", viewModel.loaded.title)

        viewModel.onConfirm()
        val request = cooks.requests.single()
        assertEquals(listOf(CookDish(STEW, 4), CookDish(RICE, 4), CookDish(RUB, 4)), request.plan.dishes)
        assertEquals(listOf(RICE to RUB), request.sideSeasonings)
    }

    @Test
    fun `the same rub on the main and a side is cooked for each`() = runTest(mainDispatcherRule.dispatcher) {
        val route = MarkCooked(recipeId = STEW, portions = 4, seasoningId = RUB, sideRecipeIds = listOf(RICE), sideSeasoningIds = listOf(RUB))
        val viewModel = viewModel(route = route, state = withRice())
        assertEquals("Stew & Rice & Cajun rub", viewModel.loaded.title)

        viewModel.onConfirm()
        val request = cooks.requests.single()
        assertEquals(listOf(CookDish(STEW, 4), CookDish(RICE, 4), CookDish(RUB, 4), CookDish(RUB, 4)), request.plan.dishes)
        assertEquals(listOf(RICE to RUB), request.sideSeasonings)
    }

    @Test
    fun `no side seasoning cooks with 0, a list that doesn't match the sides, or a recipe that isn't one`() = runTest(mainDispatcherRule.dispatcher) {
        listOf(listOf(0L), listOf(RUB, RUB), listOf(SOUP), listOf(999L)).forEach { seasonings ->
            fakeCooks.requests.clear()
            val route = MarkCooked(recipeId = STEW, portions = 4, sideRecipeIds = listOf(RICE), sideSeasoningIds = seasonings)
            val viewModel = viewModel(route = route, state = withRice())

            viewModel.onConfirm()
            val request = cooks.requests.single()
            assertEquals("for $seasonings", listOf(CookDish(STEW, 4), CookDish(RICE, 4)), request.plan.dishes)
            assertEquals("for $seasonings", emptyList<Pair<Long, Long>>(), request.sideSeasonings)
        }
    }

    @Test
    fun `a deleted side is dropped, and the main or a repeat isn't cooked twice`() = runTest(mainDispatcherRule.dispatcher) {
        val route = MarkCooked(recipeId = STEW, portions = 4, sideRecipeIds = listOf(RICE, 999L, STEW, RICE))
        val viewModel = viewModel(route = route, state = withRice())
        assertEquals("Stew & Rice", viewModel.loaded.title)
        viewModel.onConfirm()
        assertEquals(listOf(CookDish(STEW, 4), CookDish(RICE, 4)), cooks.requests.single().plan.dishes)
    }

    @Test
    fun `a seasoning given as a side is ignored`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = MarkCooked(recipeId = STEW, portions = 4, sideRecipeIds = listOf(RUB)), state = withRice())
        assertEquals("Stew", viewModel.loaded.title)
        viewModel.onConfirm()
        assertEquals(listOf(CookDish(STEW, 4)), cooks.requests.single().plan.dishes)
    }

    @Test
    fun `the note for next time of a cook with sides goes to the main`() = runTest(mainDispatcherRule.dispatcher) {
        cooks.results += CookFixtures.cooked(mealId = 61)
        val viewModel = viewModel(route = MarkCooked(recipeId = STEW, portions = 4, sideRecipeIds = listOf(RICE)), state = withRice())
        assertEquals("Stew", viewModel.loaded.noteRecipe)
        viewModel.onNoteChange("More rice")
        viewModel.onConfirm()
        assertEquals(listOf(FakeCookNoteRepository.Added(STEW, "More rice", 61)), notes.added)
    }

    // ---- Made-ahead batch (#257) ----

    @Test
    fun `a made-ahead rub stands in for its salt and is left as it is by default`() = runTest(mainDispatcherRule.dispatcher) {
        val stock = CookFixtures.defaultStock() + CookFixtures.prepared(JAR, RUB, "Cajun rub")
        val viewModel = viewModel(route = MarkCooked(recipeId = STEW, portions = 4, seasoningId = RUB), state = CookFixtures.state(stock = stock))
        assertEquals(listOf(MadeAheadView(JAR, "Cajun rub", Level.FULL, null)), viewModel.loaded.madeAhead)

        viewModel.onConfirm()
        val request = cooks.requests.single()
        assertEquals(listOf(SALT_LINE), request.plan.staples.single().recipeLineIds)
        assertEquals(listOf(JAR), request.plan.madeAhead.map { it.batch.id })
        assertEquals(emptyMap<Long, Level>(), request.stapleLevels)
    }

    @Test
    fun `a planned meal's made-ahead marinade is set Out by default`() = runTest(mainDispatcherRule.dispatcher) {
        val (meal, main, slot) = CookFixtures.plannedStew(id = 7, portions = 2)
        val marinade = MealDish(id = 8, mealId = 7, recipeId = CookFixtures.MARINADE, recipeName = "Lemon marinade", role = DishRole.SEASONING)
        val state = CookFixtures.state(
            stock = CookFixtures.defaultStock() + CookFixtures.prepared(JAR, CookFixtures.MARINADE, "Lemon marinade"),
            meals = listOf(meal),
            mealDishes = listOf(main, marinade),
            planSlots = listOf(slot),
            recipes = CookFixtures.recipesWithMarinade(),
        )
        val viewModel = viewModel(route = MarkCooked(mealId = 7), state = state)
        assertEquals(listOf(MadeAheadView(JAR, "Lemon marinade", Level.FULL, Level.OUT)), viewModel.loaded.madeAhead)

        viewModel.onConfirm()
        assertEquals(mapOf(JAR to Level.OUT), cooks.requests.single().stapleLevels)
    }

    @Test
    fun `tapping the selected chip keeps the batch as it is, and Low can be picked instead`() = runTest(mainDispatcherRule.dispatcher) {
        val stock = CookFixtures.defaultStock() + CookFixtures.prepared(JAR, CookFixtures.MARINADE, "Lemon marinade")
        val state = CookFixtures.state(stock = stock, recipes = CookFixtures.recipesWithMarinade())
        val route = MarkCooked(recipeId = STEW, portions = 4, seasoningId = CookFixtures.MARINADE)

        val kept = viewModel(route = route, state = state)
        kept.onMadeAheadLevelChange(JAR, null)
        assertNull(kept.loaded.madeAhead.single().chosen)
        kept.onConfirm()
        assertEquals(emptyMap<Long, Level>(), cooks.requests.single().stapleLevels)

        val low = viewModel(route = route, state = state)
        low.onMadeAheadLevelChange(JAR, Level.LOW)
        assertEquals(Level.LOW, low.loaded.madeAhead.single().chosen)
        low.onConfirm()
        assertEquals(mapOf(JAR to Level.LOW), cooks.requests.last().stapleLevels)
    }

    @Test
    fun `a rub cooked on its own lists no made-ahead batch`() = runTest(mainDispatcherRule.dispatcher) {
        val stock = CookFixtures.defaultStock() + CookFixtures.prepared(JAR, RUB, "Cajun rub")
        val viewModel = viewModel(route = MarkCooked(recipeId = RUB, portions = 1), state = CookFixtures.state(stock = stock))
        assertTrue(viewModel.loaded.madeAhead.isEmpty())
    }

    // ---- Results ----

    @Test
    fun `confirm saves the plan, portions, slot and leftovers, offers the undo and closes`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        viewModel.onToFreezerChange(1)
        viewModel.onConfirm()
        val request = cooks.requests.single()
        assertEquals(4, request.portions)
        assertEquals(MealType.DINNER, request.mealType)
        assertEquals(Leftovers(portions = 2, toFreezer = 1), request.leftovers)
        assertNull(request.plan.mealId)
        assertEquals(800.0, request.plan.lines.single { it.recipeLineId == CHICKEN_LINE }.needed, 0.0)
        assertEquals("Stew", store.pending.value?.title)
        assertEquals(listOf<MarkCookedEvent>(MarkCookedEvent.Done), events)
    }

    // ---- Note for next time (#45) ----

    @Test
    fun `a note for next time is saved to the recipe, linked to the cooked meal`() = runTest(mainDispatcherRule.dispatcher) {
        cooks.results += CookFixtures.cooked(mealId = 61)
        val viewModel = viewModel(route = MarkCooked(recipeId = STEW, portions = 4, seasoningId = RUB))
        assertEquals("Stew", viewModel.loaded.noteRecipe)
        viewModel.onNoteChange("  Less salt  ")
        viewModel.onConfirm()
        assertEquals(listOf(FakeCookNoteRepository.Added(STEW, "Less salt", 61)), notes.added)
        assertFalse(store.pending.value!!.noteFailed)
        assertEquals(listOf<MarkCookedEvent>(MarkCookedEvent.Done), events)
    }

    @Test
    fun `no note, or a blank one, saves none`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        viewModel.onNoteChange("   ")
        viewModel.onConfirm()
        assertTrue(notes.added.isEmpty())
        assertFalse(store.pending.value!!.noteFailed)
    }

    @Test
    fun `a planned meal's note goes to its main, not its sides or rub`() = runTest(mainDispatcherRule.dispatcher) {
        val (meal, _, slot) = CookFixtures.plannedStew(id = 7, portions = 2)
        val dishes = listOf(
            MealDish(id = 1, mealId = 7, recipeId = SOUP, recipeName = "Soup", role = DishRole.SIDE),
            MealDish(id = 2, mealId = 7, recipeId = RUB, recipeName = "Cajun rub", role = DishRole.SEASONING),
            MealDish(id = 3, mealId = 7, recipeId = STEW, recipeName = "Stew", role = DishRole.MAIN),
        )
        cooks.results += CookFixtures.cooked(mealId = 7)
        val viewModel = viewModel(
            route = MarkCooked(mealId = 7),
            state = CookFixtures.state(meals = listOf(meal), mealDishes = dishes, planSlots = listOf(slot)),
        )
        assertEquals("Stew", viewModel.loaded.noteRecipe)
        viewModel.onNoteChange("Good with soup")
        viewModel.onConfirm()
        assertEquals(listOf(FakeCookNoteRepository.Added(STEW, "Good with soup", 7)), notes.added)
    }

    /** A cook session of [key] with a reminder still to fire, as cook mode leaves it (#395). */
    private suspend fun sessionWithReminder(key: String, target: CookTimerTarget) {
        val now = sessionClock.instant()
        sessions.update(key) {
            CookSessionRecord(key, target, now.toEpochMilli(), routeEatAt = null, eatAtMillis = now.plusSeconds(3600).toEpochMilli())
        }
        reminders.replace(key, listOf(CookReminderSpec(now.plusSeconds(600), recipeId = SOUP, dishes = listOf("Soup"))))
    }

    @Test
    fun `cooking a planned meal ends its cook session, so no reminder fires after`() = runTest(mainDispatcherRule.dispatcher) {
        val (meal, _, slot) = CookFixtures.plannedStew(id = 7, portions = 2)
        val dishes = listOf(
            MealDish(id = 1, mealId = 7, recipeId = STEW, recipeName = "Stew", role = DishRole.MAIN),
            MealDish(id = 2, mealId = 7, recipeId = SOUP, recipeName = "Soup", role = DishRole.SIDE),
        )
        sessionWithReminder("meal:7", CookTimerTarget(mealId = 7))
        sessionWithReminder("meal:8", CookTimerTarget(mealId = 8))
        cooks.results += CookFixtures.cooked(mealId = 7)
        val viewModel = viewModel(
            route = MarkCooked(mealId = 7),
            state = CookFixtures.state(meals = listOf(meal), mealDishes = dishes, planSlots = listOf(slot)),
        )

        viewModel.onConfirm()
        settle()

        assertEquals(listOf("meal:7"), reminders.cleared)
        assertEquals(setOf("meal:8"), sessions.stored.value.keys)
    }

    @Test
    fun `cooking a meal off the plan ends the session of its main and sides`() = runTest(mainDispatcherRule.dispatcher) {
        sessionWithReminder("cook:$STEW:$SOUP", CookTimerTarget(recipeId = STEW, sideRecipeIds = listOf(SOUP)))
        val viewModel = viewModel(route = MarkCooked(recipeId = STEW, portions = 4, sideRecipeIds = listOf(SOUP)))

        viewModel.onConfirm()
        settle()

        assertTrue(sessions.stored.value.isEmpty())
    }

    @Test
    fun `a cook that isn't saved leaves the session and its reminders`() = runTest(mainDispatcherRule.dispatcher) {
        sessionWithReminder("cook:$STEW:", CookTimerTarget(recipeId = STEW))
        cooks.results += MarkCookedResult.Stale
        val viewModel = viewModel()

        viewModel.onConfirm()
        settle()

        assertTrue(reminders.cleared.isEmpty())
        assertEquals(1, sessions.stored.value.getValue("cook:$STEW:").reminders.size)
    }

    @Test
    fun `a meal of sides only files its note under the first side`() = runTest(mainDispatcherRule.dispatcher) {
        val (meal, _, slot) = CookFixtures.plannedStew(id = 7, portions = 2)
        val dishes = listOf(
            MealDish(id = 1, mealId = 7, recipeId = SOUP, recipeName = "Soup", role = DishRole.SIDE),
            MealDish(id = 2, mealId = 7, recipeId = STEW, recipeName = "Stew", role = DishRole.SIDE),
        )
        val viewModel = viewModel(
            route = MarkCooked(mealId = 7),
            state = CookFixtures.state(meals = listOf(meal), mealDishes = dishes, planSlots = listOf(slot)),
        )
        assertEquals("Soup", viewModel.loaded.noteRecipe)
    }

    @Test
    fun `a note that can't be saved leaves the cook saved, closes, and the undo snackbar says so`() = runTest(mainDispatcherRule.dispatcher) {
        notes.failing = true
        val viewModel = viewModel()
        viewModel.onNoteChange("Less salt")
        viewModel.onConfirm()
        assertEquals(1, cooks.requests.size)
        assertTrue(store.pending.value!!.noteFailed)
        assertEquals(listOf<MarkCookedEvent>(MarkCookedEvent.Done), events)
    }

    @Test
    fun `the note survives in the saved state`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(saved = mapOf("note" to "Half the chili"))
        assertEquals("Half the chili", viewModel.note)
        viewModel.onNoteChange("Half the chili, more garlic")
        assertEquals("Half the chili, more garlic", viewModel.note)
    }

    @Test
    fun `stale plans again and says so, saving nothing`() = runTest(mainDispatcherRule.dispatcher) {
        cooks.results += MarkCookedResult.Stale
        val viewModel = viewModel()
        viewModel.onConfirm()
        assertEquals(listOf<MarkCookedEvent>(MarkCookedEvent.Replanned), events)
        assertNull(store.pending.value)
        assertFalse(viewModel.loaded.saving)

        // The kitchen changes (the chicken was used elsewhere): the plan follows it.
        kitchen.state.value = CookFixtures.state(stock = CookFixtures.defaultStock().filterNot { it.id == 200L })
        assertEquals(listOf("300 g"), viewModel.loaded.line(CHICKEN_LINE).allocations.map { it.amount })
    }

    @Test
    fun `a taken slot offers the other, and saving again uses it`() = runTest(mainDispatcherRule.dispatcher) {
        cooks.results += MarkCookedResult.SlotTaken(TODAY, MealType.DINNER, SlotKind.COOK, mealId = 9)
        val viewModel = viewModel()
        viewModel.onConfirm()
        assertEquals(CookDialog.SlotTaken(taken = MealType.DINNER, other = MealType.LUNCH), viewModel.loaded.dialog)

        viewModel.onUseOtherSlot()
        assertEquals(MealType.LUNCH, cooks.requests.last().mealType)
        assertEquals(listOf<MarkCookedEvent>(MarkCookedEvent.Done), events)
    }

    @Test
    fun `both slots taken says nothing can be saved`() = runTest(mainDispatcherRule.dispatcher) {
        cooks.results += MarkCookedResult.SlotTaken(TODAY, MealType.DINNER, SlotKind.COOK, mealId = 9)
        cooks.results += MarkCookedResult.SlotTaken(TODAY, MealType.LUNCH, SlotKind.LEFTOVERS, mealId = 8)
        val viewModel = viewModel()
        viewModel.onConfirm()
        settle()
        viewModel.onUseOtherSlot()
        assertEquals(CookDialog.NoFreeSlot, viewModel.loaded.dialog)
        viewModel.onDismissDialog()
        assertNull(viewModel.loaded.dialog)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `already cooked and meal not found say so, then close`() = runTest(mainDispatcherRule.dispatcher) {
        cooks.results += MarkCookedResult.AlreadyCooked
        cooks.results += MarkCookedResult.MealNotFound
        val viewModel = viewModel()
        viewModel.onConfirm()
        assertEquals(CookDialog.AlreadyCooked, viewModel.loaded.dialog)
        viewModel.onDismissDialog()
        assertEquals(listOf<MarkCookedEvent>(MarkCookedEvent.Done), events)

        events.clear()
        val other = viewModel()
        other.onConfirm()
        assertEquals(CookDialog.MealNotFound, other.loaded.dialog)
        other.onDismissDialog()
        assertEquals(listOf<MarkCookedEvent>(MarkCookedEvent.Done), events)
        assertNull(store.pending.value)
    }

    // ---- Other targets ----

    @Test
    fun `a rub on its own has no leftovers and no slot`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = MarkCooked(recipeId = RUB))
        val loaded = viewModel.loaded
        assertFalse(loaded.portions.showLeftovers)
        assertNull(loaded.mealType)
        assertEquals(SALT, loaded.staples.single().ingredientId)
        viewModel.onConfirm()
        assertEquals(Leftovers.NONE, cooks.requests.single().leftovers)
        assertNull(cooks.requests.single().mealType)
    }

    // ---- A snack or dessert made (#368) ----

    private fun snack(servings: Int, keepDays: Int? = null, type: RecipeType = RecipeType.SNACK) = Recipe(
        id = 7,
        name = "Protein balls",
        type = type,
        servings = servings,
        leftoversKeepDays = keepDays,
        source = RecipeSource.MANUAL,
        createdAt = CookFixtures.EVENING,
        updatedAt = CookFixtures.EVENING,
    )

    private fun stateWith(recipe: Recipe) =
        CookFixtures.state().let { it.copy(snapshot = it.snapshot.copy(recipes = it.snapshot.recipes + recipe)) }

    @Test
    fun `a snack is made at its servings, one eaten now and the rest to the kitchen, with no slot`() = runTest(mainDispatcherRule.dispatcher) {
        val loaded = viewModel(route = MarkCooked(recipeId = 7), state = stateWith(snack(12))).loaded
        assertEquals(PortionsView(cooked = 12, eaten = 1, leftovers = 11, toFreezer = 0, showLeftovers = true), loaded.portions)
        assertNull(loaded.mealType)
        assertTrue(loaded.made)
        assertEquals(4, loaded.madeKeepDays)
    }

    @Test
    fun `a snack takes its own keep days, and a one-serving smoothie leaves none`() = runTest(mainDispatcherRule.dispatcher) {
        val loaded = viewModel(route = MarkCooked(recipeId = 7), state = stateWith(snack(1, keepDays = 1))).loaded
        assertEquals(PortionsView(cooked = 1, eaten = 1, leftovers = 0, toFreezer = 0, showLeftovers = true), loaded.portions)
        assertEquals(1, loaded.madeKeepDays)
    }

    @Test
    fun `making a dessert saves its servings left, split with the freezer, with no slot, and offers a made undo`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModel(route = MarkCooked(recipeId = 7, portions = 9), state = stateWith(snack(9, type = RecipeType.DESSERT)))
            viewModel.onEatenChange(2)
            viewModel.onToFreezerChange(3)
            viewModel.onConfirm()
            val request = cooks.requests.single()
            assertEquals(9, request.portions)
            assertNull(request.mealType)
            assertEquals(Leftovers(portions = 7, toFreezer = 3), request.leftovers)
            assertEquals(listOf(7L), request.plan.dishes.map { it.recipeId })
            assertEquals(true, store.pending.value?.made)
            assertEquals("Protein balls", store.pending.value?.title)
        }

    @Test
    fun `a cooked meal's undo isn't worded as made`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        assertFalse(viewModel.loaded.made)
        viewModel.onConfirm()
        assertEquals(false, store.pending.value?.made)
    }

    @Test
    fun `a planned meal cooks its dishes at its portions in its own slot`() = runTest(mainDispatcherRule.dispatcher) {
        val (meal, dish, slot) = CookFixtures.plannedStew(id = 7, portions = 6)
        val viewModel = viewModel(
            route = MarkCooked(mealId = 7),
            state = CookFixtures.state(meals = listOf(meal), mealDishes = listOf(dish), planSlots = listOf(slot)),
        )
        val loaded = viewModel.loaded
        assertTrue(loaded.planned)
        assertEquals(MealType.DINNER, loaded.mealType)
        assertEquals(PortionsView(6, 2, 4, 0, true), loaded.portions)
        viewModel.onConfirm()
        assertEquals(7L, cooks.requests.single().plan.mealId)
        assertNull(cooks.requests.single().mealType)
    }

    // ---- Reserved stock (#40 AC3, AC5) ----

    /** The stew planned for 2 today (meal 7) and tomorrow (meal 8): 600 g of good chicken covers today's 400 g and 200 g of tomorrow's. */
    private fun twoPlannedStews(): KitchenState {
        val (todayMeal, todayDish, todaySlot) = CookFixtures.plannedStew(id = 7, portions = 2)
        val (tomorrowMeal, tomorrowDish, tomorrowSlot) = CookFixtures.plannedStew(id = 8, portions = 2, date = TODAY.plusDays(1))
        return CookFixtures.state(
            meals = listOf(todayMeal, tomorrowMeal),
            mealDishes = listOf(todayDish, tomorrowDish),
            planSlots = listOf(todaySlot, tomorrowSlot),
        )
    }

    private val today = ReservedMealView(mealId = 7, date = TODAY, daysAway = 0, mealType = MealType.DINNER, name = "Stew")
    private val tomorrow = ReservedMealView(mealId = 8, date = TODAY.plusDays(1), daysAway = 1, mealType = MealType.DINNER, name = "Stew")

    @Test
    fun `an off-plan cook that takes planned meals' stock names them, latest first, and still saves`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(state = twoPlannedStews())
        val loaded = viewModel.loaded
        val chicken = loaded.line(CHICKEN_LINE)
        assertEquals(listOf(ReservedUseView(tomorrow, "200 g"), ReservedUseView(today, "400 g")), chicken.reserved)
        assertEquals(
            listOf(AllocationSourceView.OtherMeal(tomorrow), AllocationSourceView.OtherMeal(today), AllocationSourceView.Expired),
            chicken.allocations.map { it.source },
        )
        assertEquals(listOf(ReservedUseView(today, "1")), loaded.line(TOMATO_LINE).reserved)
        assertEquals(listOf(tomorrow, today), loaded.reservedMeals)
        viewModel.onConfirm()
        assertEquals(listOf(MarkCookedEvent.Done), events)
        assertNull(cooks.requests.single().plan.mealId)
    }

    @Test
    fun `cooking a planned meal uses its own reservations first and warns of nothing`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = MarkCooked(mealId = 7), state = twoPlannedStews())
        val loaded = viewModel.loaded
        val chicken = loaded.line(CHICKEN_LINE)
        assertEquals(listOf("400 g"), chicken.allocations.map { it.amount })
        assertEquals(AllocationSourceView.Free, chicken.allocations.single().source)
        assertTrue(chicken.reserved.isEmpty())
        assertTrue(loaded.reservedMeals.isEmpty())
        viewModel.onConfirm()
        val plan = cooks.requests.single().plan
        assertEquals(7L, plan.mealId)
        assertTrue(plan.lines.flatMap { it.allocations }.all { it.source == AllocationSource.ThisMeal })
    }

    @Test
    fun `only used lines count towards the meals warned of`() {
        val line = DeductLineView(1, "Sour cream", "50 ml sour cream", "50 ml", false, emptyList(), null, reserved = listOf(ReservedUseView(tomorrow, "50 ml")))
        val loaded = MarkCookedUiState.Loaded(
            title = "Stew",
            mealType = MealType.DINNER,
            planned = false,
            portions = PortionsView(2, 2, 0, 0, showLeftovers = true),
            lines = emptyList(),
            optional = listOf(OptionalLineView(line, used = false)),
            staples = emptyList(),
            notDeducted = emptyList(),
        )
        assertTrue(loaded.reservedMeals.isEmpty())
        val used = loaded.copy(optional = listOf(OptionalLineView(line, used = true)))
        assertEquals(listOf(tomorrow), used.reservedMeals)
    }

    @Test
    fun `a missing recipe or a cooked meal is gone`() = runTest(mainDispatcherRule.dispatcher) {
        assertEquals(MarkCookedUiState.Gone, viewModel(route = MarkCooked(recipeId = 999)).uiState.value)
        val (meal, dish, slot) = CookFixtures.plannedStew(id = 7, portions = 2, status = MealStatus.COOKED)
        val cooked = viewModel(
            route = MarkCooked(mealId = 7),
            state = CookFixtures.state(meals = listOf(meal), mealDishes = listOf(dish), planSlots = listOf(slot)),
        )
        assertEquals(MarkCookedUiState.Gone, cooked.uiState.value)
    }

    @Test
    fun `the saved screen stays as it was while it closes`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        val before = viewModel.loaded
        viewModel.onConfirm()
        settle()
        kitchen.state.value = CookFixtures.state(recipes = emptyList())
        settle()
        assertEquals(before.lines, (viewModel.uiState.value as MarkCookedUiState.Loaded).lines)
    }

    // ---- Substitutes (#30) ----

    private val soup = MarkCooked(recipeId = SOUP, portions = 2)

    @Test
    fun `a line a substitute covers deducts it, says what it stands in for, and offers the others`() = runTest(mainDispatcherRule.dispatcher) {
        val loaded = viewModel(route = soup).loaded
        val shallot = loaded.line(SHALLOT_LINE)
        assertEquals(ONION, shallot.ingredientId)
        assertEquals("Onion", shallot.name)
        assertEquals("shallot", shallot.substituteFor)
        assertEquals("Cook it a little longer", shallot.substituteNote)
        assertEquals("150 g", shallot.amount)
        assertEquals(listOf("150 g"), shallot.allocations.map { it.amount })
        val choices = loaded.substitutes.getValue(SHALLOT_LINE)
        assertFalse(choices.originalChosen)
        assertEquals("shallot", choices.original)
        assertEquals(listOf(BY_ONION, BY_LEEK), choices.options.map { it.substitutionId })
        assertEquals(setOf(SHALLOT_LINE), loaded.substitutes.keys)
    }

    @Test
    fun `switching to another substitute deducts it, and the cook records it`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = soup)
        viewModel.onOpenSwitch(SHALLOT_LINE)
        assertEquals(SHALLOT_LINE, viewModel.loaded.switching)
        viewModel.onSwitchSubstitute(SHALLOT_LINE, BY_LEEK)
        viewModel.onDismissSwitch()
        assertNull(viewModel.loaded.switching)
        val leek = viewModel.loaded.line(SHALLOT_LINE)
        assertEquals(LEEK, leek.ingredientId)
        assertNull(leek.substituteNote)
        assertEquals(BY_LEEK, viewModel.loaded.substitutes.getValue(SHALLOT_LINE).selected)

        viewModel.onConfirm()
        val plan = cooks.requests.single().plan
        assertEquals(mapOf(SHALLOT_LINE to BY_LEEK), plan.substitutions)
        assertEquals(listOf(207L), plan.batches.map { it.batch.id })
    }

    @Test
    fun `switching back to the original deducts it and offers the substitute again`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = soup)
        viewModel.onSwitchSubstitute(SHALLOT_LINE, null)
        val shallot = viewModel.loaded.line(SHALLOT_LINE)
        assertEquals(SHALLOT, shallot.ingredientId)
        assertNull(shallot.substituteFor)
        assertEquals("150 g", shallot.short)
        val offered = viewModel.loaded.substitutes.getValue(SHALLOT_LINE)
        assertTrue(offered.originalChosen)
        assertNull(offered.selected)
        assertEquals(BY_ONION, offered.options.first().substitutionId)

        viewModel.onSwitchSubstitute(SHALLOT_LINE, BY_ONION)
        assertEquals(ONION, viewModel.loaded.line(SHALLOT_LINE).ingredientId)
        viewModel.onSwitchSubstitute(SHALLOT_LINE, null)
        viewModel.onConfirm()
        assertEquals(emptyMap<Long, Long>(), cooks.requests.single().plan.substitutions)
    }

    @Test
    fun `switching a line's substitute drops its amount edit`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = soup)
        viewModel.onAmountChange(SHALLOT_LINE, 100.0)
        assertEquals("100 g", viewModel.loaded.line(SHALLOT_LINE).amount)
        assertTrue(viewModel.loaded.line(SHALLOT_LINE).edited)

        viewModel.onSwitchSubstitute(SHALLOT_LINE, BY_LEEK)
        val leek = viewModel.loaded.line(SHALLOT_LINE)
        assertEquals("150 g", leek.amount)
        assertFalse(leek.edited)
    }

    @Test
    fun `an off-plan cook starts with the substitutes chosen on the recipe view`() = runTest(mainDispatcherRule.dispatcher) {
        val leek = soup.copy(substitutes = RecipeDetailViewModel.encodeChosen(mapOf(SHALLOT_LINE to BY_LEEK)))
        assertEquals(LEEK, viewModel(route = leek).loaded.line(SHALLOT_LINE).ingredientId)
    }

    @Test
    fun `an off-plan cook can start on the original the recipe view chose`() = runTest(mainDispatcherRule.dispatcher) {
        val original = soup.copy(substitutes = RecipeDetailViewModel.encodeChosen(mapOf(SHALLOT_LINE to null)))
        val loaded = viewModel(route = original).loaded
        assertEquals(SHALLOT, loaded.line(SHALLOT_LINE).ingredientId)
        assertTrue(loaded.substitutes.getValue(SHALLOT_LINE).originalChosen)
    }

    @Test
    fun `a planned meal starts with its saved substitute, and a switch on the review overrides it`() = runTest(mainDispatcherRule.dispatcher) {
        val (meal, dish, slot) = CookFixtures.plannedStew(7, portions = 2, recipeId = SOUP, name = "Soup")
        val state = CookFixtures.state(
            meals = listOf(meal),
            mealDishes = listOf(dish),
            planSlots = listOf(slot),
            mealSubstitutions = listOf(MealSubstitution(7, SHALLOT_LINE, BY_LEEK)),
        )
        val viewModel = viewModel(route = MarkCooked(mealId = 7), state = state)
        assertEquals(LEEK, viewModel.loaded.line(SHALLOT_LINE).ingredientId)

        viewModel.onSwitchSubstitute(SHALLOT_LINE, BY_ONION)
        viewModel.onConfirm()
        assertEquals(mapOf(SHALLOT_LINE to BY_ONION), cooks.requests.single().plan.substitutions)
    }

    @Test
    fun `a planned meal on the original by its saved choice offers the substitute`() = runTest(mainDispatcherRule.dispatcher) {
        val (meal, dish, slot) = CookFixtures.plannedStew(7, portions = 2, recipeId = SOUP, name = "Soup")
        val state = CookFixtures.state(
            meals = listOf(meal),
            mealDishes = listOf(dish),
            planSlots = listOf(slot),
            mealSubstitutions = listOf(MealSubstitution(7, SHALLOT_LINE, null)),
        )
        val loaded = viewModel(route = MarkCooked(mealId = 7), state = state).loaded
        assertEquals(SHALLOT, loaded.line(SHALLOT_LINE).ingredientId)
        assertTrue(loaded.substitutes.getValue(SHALLOT_LINE).originalChosen)
    }

    // ---- Seasonings (#389) ----

    private val jerk = 9L

    /** The stew is rubbed; the Cajun rub is [cajun]'s status, and there's a Jerk rub too. */
    private fun rubbedState(
        cajun: LibraryStatus = LibraryStatus.LIBRARY,
        meals: List<Meal> = emptyList(),
        mealDishes: List<MealDish> = emptyList(),
        planSlots: List<PlanSlot> = emptyList(),
    ): KitchenState {
        val recipes = CookFixtures.state().snapshot.recipes.map {
            when (it.id) {
                STEW -> it.copy(seasoning = Seasoning.RUBBED)
                RUB -> it.copy(libraryStatus = cajun)
                else -> it
            }
        } + CookFixtures.state().snapshot.recipes.single { it.id == RUB }.copy(id = jerk, name = "Jerk rub")
        return CookFixtures.state(recipes = recipes, meals = meals, mealDishes = mealDishes, planSlots = planSlots)
    }

    @Test
    fun `off the plan the rub the card showed is cooked with, and can be changed here`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = MarkCooked(recipeId = STEW, portions = 4, seasoningId = RUB), state = rubbedState())
        assertEquals(listOf(SeasoningUi(Seasoning.RUBBED, RUB, "Cajun rub", STEW)), viewModel.loaded.seasonings)
        assertEquals("Stew & Cajun rub", viewModel.loaded.title)

        viewModel.onOpenSeasoningPicker(STEW)
        val picker = viewModel.loaded.seasoningPicker!!
        assertEquals(setOf(RUB, jerk), picker.options.map { it.recipeId }.toSet())
        assertEquals(RUB, picker.selected)

        viewModel.onChooseSeasoning(jerk)

        assertNull(viewModel.loaded.seasoningPicker)
        assertEquals(listOf(SeasoningUi(Seasoning.RUBBED, jerk, "Jerk rub", STEW)), viewModel.loaded.seasonings)
        assertEquals("Stew & Jerk rub", viewModel.loaded.title)

        viewModel.onOpenSeasoningPicker(STEW)
        viewModel.onChooseSeasoning(null)

        assertEquals(listOf(SeasoningUi(Seasoning.RUBBED, null, null, STEW, noneChosen = true)), viewModel.loaded.seasonings)
        assertEquals("Stew", viewModel.loaded.title)
        assertTrue(fakePlans.calls.isEmpty())
    }

    @Test
    fun `a planned meal's seasoning is changed on the meal`() = runTest(mainDispatcherRule.dispatcher) {
        val (meal, main, slot) = CookFixtures.plannedStew(id = 7, portions = 2)
        val viewModel = viewModel(route = MarkCooked(mealId = 7), state = rubbedState(meals = listOf(meal), mealDishes = listOf(main), planSlots = listOf(slot)))
        // A planned meal with none can't tell None this time from nothing chosen: it asks to choose.
        assertEquals(listOf(SeasoningUi(Seasoning.RUBBED, null, null, STEW)), viewModel.loaded.seasonings)

        viewModel.onOpenSeasoningPicker(STEW)
        assertEquals(7L, viewModel.loaded.seasoningPicker?.askAi?.mealId)
        viewModel.onChooseSeasoning(jerk)
        settle()

        assertEquals(listOf(listOf<Any>("setSeasoning", 7L, jerk)), fakePlans.calls)
    }

    @Test
    fun `cooking with a trial seasoning asks to keep it, once saved`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(route = MarkCooked(recipeId = STEW, portions = 4, seasoningId = RUB), state = rubbedState(cajun = LibraryStatus.TRIAL))
        assertTrue(trialStore.pending.value.isEmpty())

        viewModel.onConfirm()
        settle()

        assertEquals(listOf(TrialSeasoning(RUB, "Cajun rub", "Stew")), trialStore.pending.value)
    }

    @Test
    fun `cooking with library seasonings asks nothing`() = runTest(mainDispatcherRule.dispatcher) {
        viewModel(route = MarkCooked(recipeId = STEW, portions = 4, seasoningId = RUB), state = rubbedState()).onConfirm()
        settle()

        assertEquals(1, cooks.requests.size)
        assertTrue(trialStore.pending.value.isEmpty())
    }
}

