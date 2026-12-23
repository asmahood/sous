package com.asmahood.sous.ui.recipes

import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.entity.RecipeSuitsEntity
import com.asmahood.sous.data.grocery.FakeGroceryAdds
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.kitchen.KitchenFixture.Line
import com.asmahood.sous.data.plan.AddMealResult
import com.asmahood.sous.data.plan.OfflinePlanRepository
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.recipe.recipeRepository
import com.asmahood.sous.data.tag.OfflineTagRepository
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.MatchedDish
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The seasoning slot on the recipe view (#14 AC2-AC6, #15 AC2, #13 AC6), over a real database and
 * the real kitchen state.
 *
 * Garlic chicken (ready on its own: chicken, garlic, salt) is rubbed; the Cajun rub needs salt and
 * oil, and there's no oil. The view model, Room and the kitchen repository share one test scheduler,
 * so waits suspend on virtual time (docs/TESTING.md rule 5); runTest's timeout is the backstop.
 */
@RunWith(SousTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class RecipeDetailSeasoningTest {

    @get:Rule
    val main = MainDispatcherRule(StandardTestDispatcher())

    private val f = KitchenFixture(testDispatcher = main.dispatcher)
    private val tags = OfflineTagRepository(f.db)
    private val groceryAdds = FakeGroceryAdds()
    private val recipes: RecipeRepository = recipeRepository(f.db, f.clock)
    private val plans by lazy { OfflinePlanRepository(f.db, f.clock, f.settings, f.repository) }
    private val tomorrowDinner get() = SlotRef(f.today.plusDays(1), MealType.DINNER)

    @Before
    fun setUp() = runTest(main.dispatcher) {
        f.seed()
        f.setSettings { it.copy(dinnerPortions = 2, lunchPortions = 1) }
        // Comes with the Cajun rub, its default (#387).
        edit(f.garlicChicken) { it.copy(seasoning = Seasoning.RUBBED, defaultSeasoningId = f.cajunRub) }
        f.awaitState { it.snapshot.recipe(f.garlicChicken)?.defaultSeasoningId == f.cajunRub }
    }

    @After
    fun tearDown() = f.close()

    private suspend fun edit(recipeId: Long, change: (RecipeEntity) -> RecipeEntity) {
        f.db.recipeDao().update(change(f.db.planDao().getRecipes(listOf(recipeId)).single()))
    }

    /** A rub of salt only, so the chicken is ready with it. */
    private suspend fun saltRub(name: String = "Salt rub"): Long {
        val id = f.recipe(name, RecipeType.SPICE_RUB)
        f.lines(id, Line(f.inventory.salt, null))
        f.awaitState { it.snapshot.recipe(id) != null }
        return id
    }

    /** Plans [main] for tomorrow's dinner and waits until the kitchen state has the meal. */
    private suspend fun planned(main: Long): Long {
        val mealId = (plans.addMeal(tomorrowDinner, main) as AddMealResult.Added).mealId
        f.awaitState { state -> state.snapshot.plannedCookMeals().any { it.meal.id == mealId } }
        return mealId
    }

    private suspend fun seasonings(mealId: Long): List<Long?> =
        f.db.planDao().getDishes(mealId).filter { it.role == DishRole.SEASONING }.map { it.recipeId }

    private fun viewModel(handle: SavedStateHandle = SavedStateHandle(mapOf("recipeId" to f.garlicChicken))) =
        RecipeDetailViewModel(handle, recipes, f.repository, tags, groceryAdds, plans, com.asmahood.sous.data.note.OfflineCookNoteRepository(f.db, f.clock),
            com.asmahood.sous.ui.ingredient.FakeSubstitutionRepository(), aiSubstitutes())

    /**
     * Runs [block] while the state is collected, as the screen would. The collector lives in
     * [TestScope.backgroundScope], so wait by suspending (`awaitLoaded`, `first {}`).
     */
    private suspend fun TestScope.withState(vm: RecipeDetailViewModel, block: suspend () -> Unit) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        block()
    }

    private suspend fun RecipeDetailViewModel.awaitLoaded(predicate: (RecipeDetailUiState.Loaded) -> Boolean = { true }): RecipeDetailUiState.Loaded =
        uiState.first { it is RecipeDetailUiState.Loaded && predicate(it) } as RecipeDetailUiState.Loaded

    private val RecipeDetailUiState.Loaded.seasoningLines get() = recipe.lines.filter { it.dish == MatchedDish.SEASONING }

    // ---- The slot ----

    @Test
    fun `a recipe that isn't rubbed or marinated has no slot`() = runTest(main.dispatcher) {
        val vm = viewModel(SavedStateHandle(mapOf("recipeId" to f.chickenStew)))
        withState(vm) {
            val loaded = vm.awaitLoaded()
            assertNull(loaded.recipe.seasoning)
            assertNull(loaded.seasoningId)
            assertTrue(loaded.seasoningLines.isEmpty())
        }
    }

    @Test
    fun `a rubbed recipe starts with the pre-selected rub, its lines in their own group and in the bucket`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            val loaded = vm.awaitLoaded { it.seasoningId != null }
            val slot = loaded.recipe.seasoning!!
            assertEquals(Seasoning.RUBBED, slot.kind)
            assertEquals("Cajun rub", slot.name)
            assertEquals(f.cajunRub, loaded.seasoningId)
            // The base's three lines, then the rub's two.
            assertEquals(listOf(MatchedDish.BASE, MatchedDish.BASE, MatchedDish.BASE, MatchedDish.SEASONING, MatchedDish.SEASONING), loaded.recipe.lines.map { it.dish })
            assertEquals(LineStatusView.Staple(Level.OUT), loaded.seasoningLines[1].status)
            // The chicken is ready alone; with the rub, the oil is missing.
            assertEquals(Bucket.ALMOST, loaded.recipe.bucket)
            assertEquals(1, loaded.recipe.missingCount)
        }
    }

    @Test
    fun `None this time drops the rub, and the choice is kept`() = runTest(main.dispatcher) {
        val handle = SavedStateHandle(mapOf("recipeId" to f.garlicChicken))
        val vm = viewModel(handle)
        withState(vm) {
            vm.awaitLoaded { it.seasoningId != null }

            vm.onChooseSeasoning(null)

            val loaded = vm.awaitLoaded { it.seasoningId == null }
            assertNull(loaded.recipe.seasoning!!.name)
            assertTrue(loaded.seasoningLines.isEmpty())
            assertEquals(Bucket.READY, loaded.recipe.bucket)
        }
        // Rotation or process death: the same saved state.
        val again = viewModel(handle)
        withState(again) {
            val loaded = again.awaitLoaded()
            assertNull(loaded.seasoningId)
            assertNull(loaded.recipe.seasoning!!.name)
        }
    }

    @Test
    fun `choosing another rub matches with it instead`() = runTest(main.dispatcher) {
        val salt = saltRub()
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded { it.seasoningId != null }

            vm.onChooseSeasoning(salt)

            val loaded = vm.awaitLoaded { it.seasoningId == salt }
            assertEquals("Salt rub", loaded.recipe.seasoning!!.name)
            assertEquals(1, loaded.seasoningLines.size)
            assertEquals(Bucket.READY, loaded.recipe.bucket)
        }
    }

    @Test
    fun `the rub scales with the base's portions`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded { it.seasoningId != null }
            vm.onPortionsChange(4)
            val loaded = vm.awaitLoaded { it.recipe.portions == 4 && it.seasoningId != null }
            assertEquals(f.cajunRub, loaded.seasoningId)
            assertEquals(2, loaded.seasoningLines.size)
        }
    }

    @Test
    fun `Add missing to list includes the rub's missing ingredients`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded { it.seasoningId != null }

            vm.onAddMissingToList()
            advanceUntilIdle()

            assertEquals(listOf(f.inventory.oil), groceryAdds.recipeAdds.single().needs.map { it.ingredientId })
        }
    }

    @Test
    fun `a made-ahead batch stands in for the rub's ingredients`() = runTest(main.dispatcher) {
        f.db.inventoryItemDao().insert(
            InventoryItemEntity(
                kind = InventoryKind.PREPARED,
                ingredientId = null,
                mealId = null,
                recipeId = f.cajunRub,
                name = "Cajun rub",
                location = Location.PANTRY,
                amount = null,
                level = Level.LOW,
                useBy = f.today.plusDays(30),
                useByUserSet = false,
                addedAt = f.clock.now,
                openedAt = null,
                frozenAt = null,
            ),
        )
        val vm = viewModel()
        withState(vm) {
            val loaded = vm.awaitLoaded { it.recipe.seasoning?.madeAhead != null }
            assertEquals(Level.LOW, loaded.recipe.seasoning!!.madeAhead)
            assertEquals(listOf(LineStatusView.MadeAhead(Level.LOW), LineStatusView.MadeAhead(Level.LOW)), loaded.seasoningLines.map { it.status })
            assertEquals(Bucket.READY, loaded.recipe.bucket)
        }
    }

    @Test
    fun `a marinade says how long the dish marinates`() = runTest(main.dispatcher) {
        val id = f.recipe("Yogurt marinade", RecipeType.MARINADE)
        f.lines(id, Line(f.inventory.salt, null))
        // The time is the dish's (#387); the marinade's own is not read.
        edit(id) { it.copy(marinateMinHours = 12.0) }
        edit(f.garlicChicken) {
            it.copy(seasoning = Seasoning.MARINATED, marinateMinHours = 4.0, marinateMaxHours = 24.0, defaultSeasoningId = id)
        }
        f.awaitState { it.snapshot.recipe(f.garlicChicken)?.defaultSeasoningId == id }
        val vm = viewModel()
        withState(vm) {
            val slot = vm.awaitLoaded { it.recipe.seasoning?.marinate != null }.recipe.seasoning!!
            assertEquals(Seasoning.MARINATED, slot.kind)
            assertEquals("Yogurt marinade", slot.name)
            assertEquals(MarinateView(4.0, 24.0), slot.marinate)
        }
    }

    @Test
    fun `a rubbed recipe shows what it comes with (#388)`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            val slot = vm.awaitLoaded { it.recipe.seasoning != null }.recipe.seasoning!!
            assertEquals(ComesWithView(f.cajunRub, "Cajun rub"), slot.comesWith)
            // Not marinated: no time, and nothing saying it's not set.
            assertNull(slot.marinate)
            assertFalse(slot.marinateNotSet)
        }
    }

    @Test
    fun `a recipe that comes with nothing shows no Comes with (#388)`() = runTest(main.dispatcher) {
        edit(f.garlicChicken) { it.copy(defaultSeasoningId = null) }
        f.awaitState { it.snapshot.recipe(f.garlicChicken)?.defaultSeasoningId == null }
        val vm = viewModel()
        withState(vm) {
            assertNull(vm.awaitLoaded { it.recipe.seasoning != null }.recipe.seasoning!!.comesWith)
        }
    }

    @Test
    fun `a marinated dish shows its own time even with no marinade chosen (#388)`() = runTest(main.dispatcher) {
        edit(f.garlicChicken) { it.copy(seasoning = Seasoning.MARINATED, marinateMinHours = 1.0, defaultSeasoningId = null) }
        f.awaitState { it.snapshot.recipe(f.garlicChicken)?.marinateMinHours == 1.0 }
        val vm = viewModel()
        withState(vm) {
            val slot = vm.awaitLoaded { it.recipe.seasoning?.kind == Seasoning.MARINATED }.recipe.seasoning!!
            assertNull(slot.name)
            assertEquals(MarinateView(1.0, null), slot.marinate)
            assertFalse(slot.marinateNotSet)
        }
    }

    @Test
    fun `a marinated dish without a time says it's not set (#388)`() = runTest(main.dispatcher) {
        val id = f.recipe("Yogurt marinade", RecipeType.MARINADE)
        f.lines(id, Line(f.inventory.salt, null))
        edit(f.garlicChicken) { it.copy(seasoning = Seasoning.MARINATED, marinateMinHours = null, defaultSeasoningId = id) }
        f.awaitState { it.snapshot.recipe(f.garlicChicken)?.defaultSeasoningId == id }
        val vm = viewModel()
        withState(vm) {
            val slot = vm.awaitLoaded { it.recipe.seasoning?.comesWith != null }.recipe.seasoning!!
            assertEquals("Yogurt marinade", slot.comesWith!!.name)
            assertNull(slot.marinate)
            assertTrue(slot.marinateNotSet)
        }
    }

    @Test
    fun `a trial offers Save to library, which keeps it (#388)`() = runTest(main.dispatcher) {
        val trial = saltRub("AI citrus rub")
        edit(trial) { it.copy(libraryStatus = LibraryStatus.TRIAL) }
        f.awaitState { it.snapshot.recipe(trial)?.libraryStatus == LibraryStatus.TRIAL }
        val vm = viewModel(SavedStateHandle(mapOf("recipeId" to trial)))
        withState(vm) {
            assertTrue(vm.awaitLoaded().recipe.trial)

            vm.onSaveToLibrary()

            assertFalse(vm.awaitLoaded { !it.recipe.trial }.recipe.trial)
            assertEquals(LibraryStatus.LIBRARY, f.db.planDao().getRecipes(listOf(trial)).single().libraryStatus)
        }
    }

    @Test
    fun `a library recipe isn't a trial (#388)`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            assertFalse(vm.awaitLoaded().recipe.trial)
        }
    }

    // ---- The picker ----

    @Test
    fun `the picker offers what was used before, then the library suiting the protein first, hiding none`() = runTest(main.dispatcher) {
        val beefRub = run {
            edit(f.garlicChicken) { it.copy(mainProtein = Protein.CHICKEN) }
            val beef = saltRub("Beef rub")
            f.db.recipeDao().insertSuits(listOf(RecipeSuitsEntity(beef, Protein.BEEF)))
            val lemon = saltRub("Lemon rub")
            f.db.recipeDao().insertSuits(listOf(RecipeSuitsEntity(lemon, Protein.CHICKEN)))
            // Lemon rub was loved with it last time.
            val cooked = f.meal(f.garlicChicken, MealStatus.COOKED, f.today.minusDays(3))
            f.meals.dish(cooked, lemon, "Lemon rub", DishRole.SEASONING, Rating.UP)
            f.awaitState { state -> state.snapshot.pairingsOf(f.garlicChicken).any { it.rating == Rating.UP } && state.snapshot.suitsOf(beef).isNotEmpty() }
            beef
        }
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded()
            assertNull(vm.awaitLoaded().picker)

            vm.onOpenSeasoningPicker()

            val picker = vm.awaitLoaded { it.picker != null }.picker!!
            assertEquals(Protein.CHICKEN, picker.protein)
            // Used before: the Cajun rub it comes with (never used), then the lemon rub, loved with it last time.
            assertEquals(listOf("Cajun rub", "Lemon rub"), picker.usedBefore.map { it.option.name })
            assertEquals(listOf(true, false), picker.usedBefore.map { it.comesWith })
            assertEquals(listOf(null, f.today.minusDays(3)), picker.usedBefore.map { it.lastUsed })
            assertEquals(listOf(null, Rating.UP), picker.usedBefore.map { it.option.rating })
            // The library: the beef rub doesn't suit chicken, but it's still there.
            assertEquals(listOf("Beef rub" to false), picker.library.map { it.option.name to it.suits })
            assertEquals(f.garlicChicken, picker.askAi?.baseId)
            assertEquals(picker.usedBefore.map { it.option.recipeId }, picker.askAi?.avoid)

            vm.onChooseSeasoning(beefRub)
            vm.awaitLoaded { it.seasoningId == beefRub && it.picker == null }
            vm.onOpenSeasoningPicker()
            val back = vm.awaitLoaded { it.picker != null }.picker!!
            assertEquals(beefRub, back.selected)
        }
    }

    // ---- A planned meal ----

    @Test
    fun `opened from a planned meal it shows the meal's rub, and a change is saved to the meal`() = runTest(main.dispatcher) {
        val salt = saltRub()
        val mealId = planned(f.garlicChicken)
        // Planning pre-selected the rub the chicken comes with.
        assertEquals(listOf<Long?>(f.cajunRub), seasonings(mealId))
        val vm = viewModel(SavedStateHandle(mapOf("recipeId" to f.garlicChicken, "mealId" to mealId)))
        withState(vm) {
            vm.awaitLoaded { it.seasoningId == f.cajunRub }

            vm.onChooseSeasoning(salt)
            vm.awaitLoaded { it.seasoningId == salt }
            assertEquals(listOf<Long?>(salt), seasonings(mealId))

            vm.onChooseSeasoning(null)
            val none = vm.awaitLoaded { it.seasoningId == null }
            assertNull(none.recipe.seasoning!!.name)
            assertTrue(seasonings(mealId).isEmpty())
        }
    }

    @Test
    fun `a planned marinade chosen too late says so`() = runTest(main.dispatcher) {
        val overnight = run {
            // Tomorrow's dinner is 30 h away, and the chicken marinates 31 h (#387: the dish's time).
            edit(f.garlicChicken) { it.copy(seasoning = Seasoning.MARINATED, marinateMinHours = 31.0, defaultSeasoningId = null) }
            f.awaitState { it.snapshot.recipe(f.garlicChicken)?.marinateMinHours == 31.0 }
            val mealId = planned(f.garlicChicken)
            val id = f.recipe("Overnight marinade", RecipeType.MARINADE)
            f.lines(id, Line(f.inventory.salt, null))
            f.awaitState { it.snapshot.recipe(id) != null }
            mealId to id
        }
        val (mealId, marinade) = overnight
        val vm = viewModel(SavedStateHandle(mapOf("recipeId" to f.garlicChicken, "mealId" to mealId)))
        withState(vm) {
            vm.awaitLoaded()

            vm.onChooseSeasoning(marinade)

            vm.awaitLoaded { it.seasoningId == marinade }
            assertEquals(RecipeDetailEvent.SeasoningSet(emptyList(), 31.0), vm.events.first())
        }
    }

    // ---- Pairing history (#242) ----

    /** A cooked meal of [base] with [rub] (rated [pairing]) on [date]; returns its id. */
    private fun cookedWith(base: Long, baseName: String, rub: Long, date: java.time.LocalDate, pairing: Rating?): Long =
        f.db.runInTransaction<Long> {
            val mealId = f.meals.meal(MealStatus.COOKED)
            f.meals.dish(mealId, base, baseName, DishRole.MAIN)
            f.meals.dish(mealId, rub, "Cajun rub", DishRole.SEASONING, pairing)
            f.meals.slot(mealId, date)
            mealId
        }

    @Test
    fun `a rub's history lists the bases it was paired with and their latest pairing rating`() = runTest(main.dispatcher) {
        cookedWith(f.garlicChicken, "Garlic chicken", f.cajunRub, f.today.minusDays(9), Rating.UP)
        cookedWith(f.garlicChicken, "Garlic chicken", f.cajunRub, f.today.minusDays(6), null)
        cookedWith(f.chickenStew, "Chicken stew", f.cajunRub, f.today.minusDays(2), Rating.DOWN)
        val vm = viewModel(SavedStateHandle(mapOf("recipeId" to f.cajunRub)))
        withState(vm) {
            val history = vm.awaitLoaded { it.recipe.cookHistory.timesCooked == 3 }.recipe.cookHistory

            assertEquals(
                listOf(PairingView("Chicken stew", 1, Rating.DOWN), PairingView("Garlic chicken", 2, Rating.UP)),
                history.pairings,
            )
            assertEquals("each cook carries its pairing rating", listOf(Rating.DOWN, null, Rating.UP), history.entries.map { it.rating })
        }
    }

    @Test
    fun `a base's own history has no pairings`() = runTest(main.dispatcher) {
        cookedWith(f.garlicChicken, "Garlic chicken", f.cajunRub, f.today.minusDays(2), Rating.UP)
        val vm = viewModel()
        withState(vm) {
            val history = vm.awaitLoaded { it.recipe.cookHistory.timesCooked == 1 }.recipe.cookHistory
            assertTrue(history.pairings.isEmpty())
            assertEquals(listOf("Cajun rub"), history.entries.single().pairedWith)
        }
    }

    // ---- A side's seasoning, glaze or dressing (#364) ----

    /** A glazed side of salt with no main protein, and a salt glaze; returns (side, glaze). */
    private suspend fun glazedSide(): Pair<Long, Long> {
        val side = f.recipe("Roast carrots", RecipeType.SIDE)
        f.lines(side, Line(f.inventory.salt, null))
        val glaze = f.recipe("Honey glaze", RecipeType.GLAZE)
        f.lines(glaze, Line(f.inventory.salt, null))
        edit(side) { it.copy(seasoning = Seasoning.GLAZED, defaultSeasoningId = glaze) }
        f.awaitState { it.snapshot.recipe(glaze) != null && it.snapshot.recipe(side)?.defaultSeasoningId == glaze }
        return side to glaze
    }

    @Test
    fun `a glazed side's slot is its glaze, filtered by vegetables`() = runTest(main.dispatcher) {
        val (side, glaze) = glazedSide()
        val vm = viewModel(SavedStateHandle(mapOf("recipeId" to side)))
        withState(vm) {
            val loaded = vm.awaitLoaded { it.seasoningId != null }
            val slot = loaded.recipe.seasoning!!
            assertEquals(Seasoning.GLAZED, slot.kind)
            assertEquals(Protein.VEGETABLES, slot.protein)
            assertEquals("Honey glaze", slot.name)
            assertEquals(glaze, loaded.seasoningId)

            vm.onOpenSeasoningPicker()
            val picker = vm.awaitLoaded { it.picker != null }.picker!!
            assertEquals(Seasoning.GLAZED, picker.kind)
            assertEquals(listOf(glaze), picker.options.map { it.recipeId })
        }
    }

    @Test
    fun `a glaze's history lists the sides it was paired with`() = runTest(main.dispatcher) {
        val (side, glaze) = glazedSide()
        f.db.runInTransaction {
            val mealId = f.meals.meal(MealStatus.COOKED)
            f.meals.dish(mealId, side, "Roast carrots", DishRole.SIDE)
            f.meals.dish(mealId, glaze, "Honey glaze", DishRole.SEASONING, Rating.UP)
            f.meals.slot(mealId, f.today.minusDays(1))
        }
        val vm = viewModel(SavedStateHandle(mapOf("recipeId" to glaze)))
        withState(vm) {
            val history = vm.awaitLoaded { it.recipe.cookHistory.timesCooked == 1 }.recipe.cookHistory
            assertEquals(listOf(PairingView("Roast carrots", 1, Rating.UP)), history.pairings)
        }
    }
}
