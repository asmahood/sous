package com.asmahood.sous.ui.history

import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.cook.CookRepository
import com.asmahood.sous.data.cook.DeleteCookResult
import com.asmahood.sous.data.cook.OfflineCookRepository
import com.asmahood.sous.data.db.entity.MealSubstitutionEntity
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.rating.OfflineRatingRepository
import com.asmahood.sous.data.tag.OfflineTagRepository
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.cook.FakeCookRepository
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * History's state over a real database, the real kitchen state and the real rating repository.
 * The view model, Room and the kitchen repository share one test scheduler, so waits suspend
 * on virtual time (docs/TESTING.md rule 5); runTest's timeout is the backstop.
 */
@RunWith(SousTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModelTest {

    @get:Rule
    val main = MainDispatcherRule(StandardTestDispatcher())

    private val f = KitchenFixture(testDispatcher = main.dispatcher)
    private val tags = OfflineTagRepository(f.db)
    private val ratings = OfflineRatingRepository(f.db, f.clock)

    private var italian = 0L
    private var thai = 0L
    private var mexican = 0L

    /** Chicken stew for lunch ten days ago, rated It was OK. */
    private var stewLunch = 0L

    /** Garlic chicken with garlic bread and Cajun rub, two days ago; nothing rated. */
    private var chickenDinner = 0L

    /** Garlic chicken alone yesterday. */
    private var chickenAgain = 0L

    private var breadDish = 0L
    private var chickenAgainDish = 0L

    @Before
    fun setUp() = runTest(main.dispatcher) {
        f.seed()
        italian = tags.addCuisine("Italian")
        thai = tags.addCuisine("Thai")
        mexican = tags.addCuisine("Mexican")
        tags.setRecipeCuisines(f.garlicChicken, setOf(italian))
        tags.setRecipeCuisines(f.chickenStew, setOf(thai))
        // A side's cuisine and protein don't file the meal under them.
        tags.setRecipeCuisines(f.garlicBread, setOf(mexican))
        protein(f.garlicChicken, Protein.CHICKEN)
        protein(f.chickenStew, Protein.PORK)
        protein(f.garlicBread, Protein.VEGETABLES)

        stewLunch = cook(f.today.minusDays(10), MealType.LUNCH, Dish(f.chickenStew, "Chicken stew", DishRole.MAIN, Rating.MEH)).first
        val dinner = cook(
            f.today.minusDays(2),
            MealType.DINNER,
            Dish(f.garlicChicken, "Garlic chicken", DishRole.MAIN),
            Dish(f.cajunRub, "Cajun rub", DishRole.SEASONING),
            Dish(f.garlicBread, "Garlic bread", DishRole.SIDE),
        )
        chickenDinner = dinner.first
        breadDish = dinner.second[2]
        val again = cook(f.today.minusDays(1), MealType.DINNER, Dish(f.garlicChicken, "Garlic chicken", DishRole.MAIN))
        chickenAgain = again.first
        chickenAgainDish = again.second.single()
        f.meal(f.bigFeast, MealStatus.PLANNED, f.today.plusDays(1))
    }

    @After
    fun tearDown() = f.close()

    private data class Dish(val recipeId: Long, val name: String, val role: DishRole, val rating: Rating? = null)

    /** A cooked meal in a COOK slot on [date]: its id and its dishes' ids, in the order given. */
    private fun cook(date: LocalDate, type: MealType, vararg dishes: Dish): Pair<Long, List<Long>> =
        f.db.runInTransaction<Pair<Long, List<Long>>> {
            val mealId = f.meals.meal(MealStatus.COOKED)
            val ids = dishes.map { f.meals.dish(mealId, it.recipeId, it.name, it.role, it.rating) }
            f.meals.slot(mealId, date, type = type)
            mealId to ids
        }

    private fun protein(recipeId: Long, protein: Protein) = f.db.runInTransaction {
        f.db.openHelper.writableDatabase.execSQL("UPDATE recipe SET main_protein = ? WHERE id = ?", arrayOf<Any>(protein.name, recipeId))
    }

    private val realCooks by lazy { OfflineCookRepository(f.db, f.clock, f.settings, f.inventory.repository) }

    private fun viewModel(handle: SavedStateHandle = SavedStateHandle(), cooks: CookRepository = realCooks) =
        HistoryViewModel(f.repository, tags, ratings, cooks, f.clock, handle)

    private fun setCookedAt(mealId: Long, at: Instant) = f.db.runInTransaction {
        f.db.openHelper.writableDatabase.execSQL("UPDATE meal SET cooked_at = ? WHERE id = ?", arrayOf<Any>(at.toEpochMilli(), mealId))
    }

    /**
     * Runs [block] while the state is collected, as the screen would. The collector lives in
     * [TestScope.backgroundScope], so wait by suspending (`awaitLoaded`, `first {}`), not with
     * `advanceUntilIdle()`.
     */
    private suspend fun TestScope.withState(vm: HistoryViewModel, block: suspend () -> Unit) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        block()
    }

    private suspend fun HistoryViewModel.awaitLoaded(predicate: (HistoryUiState.Loaded) -> Boolean = { true }): HistoryUiState.Loaded =
        uiState.first { it is HistoryUiState.Loaded && predicate(it) } as HistoryUiState.Loaded

    private val HistoryUiState.Loaded.mealIds get() = entries.map { it.mealId }

    // ---- What it shows ---------------------------------------------------------------------------

    @Test
    fun `every cook is listed newest first with its slot, portions and dishes, main then sides then seasonings`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            val state = vm.awaitLoaded { it.totalCooks == 3 && it.options.cuisines.isNotEmpty() }

            assertEquals(listOf(chickenAgain, chickenDinner, stewLunch), state.mealIds)
            val dinner = state.entries[1]
            assertEquals(f.today.minusDays(2), dinner.date)
            assertEquals(MealType.DINNER, dinner.mealType)
            assertEquals(4, dinner.portions)
            assertEquals(listOf("Garlic chicken", "Garlic bread", "Cajun rub"), dinner.dishes.map { it.name })
            assertEquals(listOf("Garlic chicken", "Garlic bread"), dinner.rateable.map { it.name })
            assertEquals(listOf("Cajun rub"), dinner.seasonings.map { it.name })
            val lunch = state.entries[2]
            assertEquals(MealType.LUNCH, lunch.mealType)
            assertEquals(Rating.MEH, lunch.dishes.single().rating)
            assertEquals(HistoryFilters(), state.filters)
        }
    }

    @Test
    fun `a seasoning that went with a side is filed under that side, the main's under the main`() = runTest(main.dispatcher) {
        val (mealId, ids) = cook(
            f.today.minusDays(3),
            MealType.DINNER,
            Dish(f.garlicChicken, "Garlic chicken", DishRole.MAIN),
            Dish(f.garlicBread, "Garlic bread", DishRole.SIDE),
            Dish(f.cajunRub, "Cajun rub", DishRole.SEASONING),
            Dish(f.cajunRub, "Cajun rub", DishRole.SEASONING),
        )
        f.db.runInTransaction {
            f.db.openHelper.writableDatabase.execSQL("UPDATE meal_dish SET for_dish_id = ? WHERE id = ?", arrayOf<Any>(ids[1], ids[3]))
        }
        val vm = viewModel()
        withState(vm) {
            val entry = vm.awaitLoaded { state -> state.entries.any { it.mealId == mealId } }.entries.single { it.mealId == mealId }
            val (main, side) = entry.rateable
            assertEquals(listOf(ids[2]), entry.seasoningsOf(main).map { it.dishId })
            assertEquals(listOf(ids[3]), entry.seasoningsOf(side).map { it.dishId })
        }
    }

    @Test
    fun `a cook lists the substitutes it used`() = runTest(main.dispatcher) {
        val i = f.inventory
        val bySoy = f.substitution(i.salsa, 50.0, "ml", KitchenFixture.Line(i.soySauce, 1.0, "tbsp"))
        val byTwo =
            f.substitution(i.cannedTomatoes, 1.0, "each", KitchenFixture.Line(i.chicken, 50.0, "g"), KitchenFixture.Line(i.garlic, 1.0, "clove"))
        val lines = f.db.recipeDao().getIngredients(f.chickenStew)
        f.db.mealSubstitutionDao().insertAll(
            listOf(MealSubstitutionEntity(stewLunch, lines[1].id, byTwo), MealSubstitutionEntity(stewLunch, lines[2].id, bySoy)),
        )
        val vm = viewModel()
        withState(vm) {
            val state = vm.awaitLoaded { s -> s.entries.any { it.substitutions.size == 2 } }
            val stew = state.entries.single { it.mealId == stewLunch }
            assertEquals(
                listOf(UsedSubstituteView("chicken thigh + garlic", "canned tomatoes"), UsedSubstituteView("soy sauce", "salsa")),
                stew.substitutions,
            )
            assertTrue(state.entries.filter { it.mealId != stewLunch }.all { it.substitutions.isEmpty() })
        }
    }

    @Test
    fun `filters offer the recipes cooked, and the mains' cuisines and proteins`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            val options = vm.awaitLoaded { it.options.cuisines.isNotEmpty() }.options

            assertEquals(
                listOf("Cajun rub", "Chicken stew", "Garlic bread", "Garlic chicken"),
                options.recipes.map { it.name },
            )
            assertEquals(listOf(HistoryOption(italian, "Italian"), HistoryOption(thai, "Thai")), options.cuisines)
            assertEquals(listOf(Protein.CHICKEN, Protein.PORK), options.proteins)
        }
    }

    @Test
    fun `each filter narrows the list, OR within a field and AND across fields`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded { it.options.cuisines.isNotEmpty() }

            vm.onFiltersChange(HistoryFilters(recipeIds = setOf(f.garlicBread)))
            assertEquals(listOf(chickenDinner), vm.awaitLoaded { it.filters.recipeIds == setOf(f.garlicBread) }.mealIds)

            vm.onFiltersChange(HistoryFilters(recipeIds = setOf(f.garlicBread, f.chickenStew)))
            assertEquals(listOf(chickenDinner, stewLunch), vm.awaitLoaded { it.filters.recipeIds.size == 2 }.mealIds)

            vm.onFiltersChange(HistoryFilters(cuisineIds = setOf(italian)))
            assertEquals(listOf(chickenAgain, chickenDinner), vm.awaitLoaded { it.filters.cuisineIds == setOf(italian) }.mealIds)

            vm.onFiltersChange(HistoryFilters(proteins = setOf(Protein.PORK)))
            assertEquals(listOf(stewLunch), vm.awaitLoaded { it.filters.proteins == setOf(Protein.PORK) }.mealIds)

            vm.onFiltersChange(HistoryFilters(recipeIds = setOf(f.garlicChicken), proteins = setOf(Protein.PORK)))
            val none = vm.awaitLoaded { it.filters.recipeIds == setOf(f.garlicChicken) && it.filters.proteins.isNotEmpty() }
            assertTrue(none.entries.isEmpty())
            assertEquals(3, none.totalCooks)

            vm.onFiltersChange(HistoryFilters())
            assertEquals(3, vm.awaitLoaded { !it.filters.isActive }.entries.size)
        }
    }

    @Test
    fun `a side's cuisine, and choices no longer on offer, don't filter`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded { it.options.cuisines.isNotEmpty() }

            vm.onFiltersChange(HistoryFilters(cuisineIds = setOf(mexican), recipeIds = setOf(f.bigFeast)))
            // Neither is on offer, so both are dropped and every cook shows.
            val state = vm.awaitLoaded { it.entries.size == 3 }
            assertEquals(HistoryFilters(), state.filters)
        }
    }

    @Test
    fun `opened for a recipe, history starts filtered to it, and a later change wins over the argument`() = runTest(main.dispatcher) {
        val handle = SavedStateHandle(mapOf(HistoryViewModel.ARG_RECIPE_ID to f.chickenStew))
        val vm = viewModel(handle)
        withState(vm) {
            val state = vm.awaitLoaded { it.options.recipes.isNotEmpty() }
            assertEquals(setOf(f.chickenStew), state.filters.recipeIds)
            assertEquals(listOf(stewLunch), state.mealIds)

            vm.onFiltersChange(HistoryFilters())
            assertEquals(3, vm.awaitLoaded { !it.filters.isActive }.entries.size)
        }
        // Restored after process death: the cleared filter, not the argument.
        val restored = viewModel(handle)
        withState(restored) {
            assertEquals(3, restored.awaitLoaded { it.options.recipes.isNotEmpty() }.entries.size)
        }
    }

    // ---- Rating ----------------------------------------------------------------------------------

    @Test
    fun `rating a dish from history saves it, and it can be changed and cleared`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded { it.totalCooks == 3 }
            fun HistoryUiState.Loaded.rating(mealId: Long, dishId: Long) =
                entries.first { it.mealId == mealId }.dishes.first { it.dishId == dishId }.rating

            vm.rate(chickenAgain, chickenAgainDish, Rating.UP)
            vm.awaitLoaded { it.rating(chickenAgain, chickenAgainDish) == Rating.UP }

            vm.rate(chickenDinner, breadDish, Rating.DOWN)
            val state = vm.awaitLoaded { it.rating(chickenDinner, breadDish) == Rating.DOWN }
            // Only the side: the main of that meal stays unrated.
            assertNull(state.entries.first { it.mealId == chickenDinner }.dishes.first().rating)

            vm.rate(chickenAgain, chickenAgainDish, null)
            vm.awaitLoaded { it.rating(chickenAgain, chickenAgainDish) == null }
        }
        // Rating from history also closes the meal's rating prompt.
        val stillOpen = ratings.unratedMeals.first().map { it.mealId }
        assertTrue(chickenAgain !in stillOpen && chickenDinner !in stillOpen)
    }

    @Test
    fun `rating a cook deleted underneath says so`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded { it.totalCooks == 3 }
            f.db.runInTransaction {
                f.db.openHelper.writableDatabase.execSQL("DELETE FROM meal WHERE id = ?", arrayOf<Any>(chickenAgain))
            }

            vm.rate(chickenAgain, chickenAgainDish, Rating.UP)

            assertEquals(HistoryMessage.COOK_GONE, vm.messages.first())
        }
    }

    // ---- Deleting --------------------------------------------------------------------------------

    @Test
    fun `restoring is offered only for a cook marked cooked less than 24 hours ago`() = runTest(main.dispatcher) {
        setCookedAt(chickenAgain, f.clock.now.minus(Duration.ofHours(24)).plusMillis(1))
        setCookedAt(chickenDinner, f.clock.now.minus(Duration.ofHours(24)))
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded { state -> state.entries.count { it.cookedAt != null } == 2 }

            vm.requestDelete(chickenAgain)
            assertEquals(DeleteDialog(chickenAgain, canRestore = true), vm.deleteDialog.value)
            vm.requestDelete(chickenDinner)
            assertEquals(DeleteDialog(chickenDinner, canRestore = false), vm.deleteDialog.value)
            // No cook time recorded: nothing to measure the window from.
            vm.requestDelete(stewLunch)
            assertEquals(DeleteDialog(stewLunch, canRestore = false), vm.deleteDialog.value)

            vm.dismissDelete()
            assertNull(vm.deleteDialog.value)
        }
    }

    @Test
    fun `confirming deletes the cook, which leaves the list, and says so`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded { it.totalCooks == 3 }

            vm.requestDelete(chickenAgain)
            vm.confirmDelete(restore = true)

            assertEquals(HistoryMessage.DELETED, vm.messages.first())
            assertNull(vm.deleteDialog.value)
            assertEquals(listOf(chickenDinner, stewLunch), vm.awaitLoaded { it.totalCooks == 2 }.mealIds)
        }
    }

    @Test
    fun `the message says whether the inventory was restored in full or in part`() = runTest(main.dispatcher) {
        val cooks = FakeCookRepository()
        setCookedAt(chickenAgain, f.clock.now.minus(Duration.ofHours(1)))
        val vm = viewModel(cooks = cooks)
        withState(vm) {
            vm.awaitLoaded { state -> state.entries.any { it.cookedAt != null } }
            suspend fun deleteWith(result: DeleteCookResult, restore: Boolean): HistoryMessage {
                cooks.deleteResults += result
                vm.requestDelete(chickenAgain)
                vm.confirmDelete(restore)
                return vm.messages.first()
            }

            assertEquals(HistoryMessage.DELETED_RESTORED, deleteWith(DeleteCookResult.Deleted(restored = 3), restore = true))
            assertEquals(
                HistoryMessage.DELETED_PARTLY_RESTORED,
                deleteWith(DeleteCookResult.Deleted(restored = 2, leftAsIs = 1), restore = true),
            )
            assertEquals(HistoryMessage.DELETED, deleteWith(DeleteCookResult.Deleted(), restore = false))
            assertEquals(listOf(chickenAgain to true, chickenAgain to true, chickenAgain to false), cooks.deletes)
        }
    }

    @Test
    fun `restore is never asked for a cook outside the window`() = runTest(main.dispatcher) {
        val cooks = FakeCookRepository()
        val vm = viewModel(cooks = cooks)
        withState(vm) {
            vm.awaitLoaded { it.totalCooks == 3 }

            vm.requestDelete(chickenAgain)
            vm.confirmDelete(restore = true)

            vm.messages.first()
            assertEquals(listOf(chickenAgain to false), cooks.deletes)
        }
    }

    @Test
    fun `when the window passes meanwhile, the confirmation stays open without the offer`() = runTest(main.dispatcher) {
        val cooks = FakeCookRepository().apply { deleteResults += DeleteCookResult.RestoreExpired }
        setCookedAt(chickenAgain, f.clock.now.minus(Duration.ofHours(1)))
        val vm = viewModel(cooks = cooks)
        withState(vm) {
            vm.awaitLoaded { state -> state.entries.any { it.cookedAt != null } }

            vm.requestDelete(chickenAgain)
            vm.confirmDelete(restore = true)
            vm.deleteDialog.first { it?.expired == true }
            assertEquals(DeleteDialog(chickenAgain, canRestore = false, expired = true), vm.deleteDialog.value)

            vm.confirmDelete(restore = true)
            assertEquals(HistoryMessage.DELETED, vm.messages.first())
            assertEquals(listOf(chickenAgain to true, chickenAgain to false), cooks.deletes)
            assertNull(vm.deleteDialog.value)
        }
    }

    @Test
    fun `deleting a cook already gone says so`() = runTest(main.dispatcher) {
        val cooks = FakeCookRepository().apply { deleteResults += DeleteCookResult.NotFound }
        val vm = viewModel(cooks = cooks)
        withState(vm) {
            vm.awaitLoaded { it.totalCooks == 3 }

            vm.requestDelete(chickenAgain)
            vm.confirmDelete(restore = false)

            assertEquals(HistoryMessage.COOK_GONE, vm.messages.first())
            assertNull(vm.deleteDialog.value)
        }
    }
}
