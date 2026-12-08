package com.asmahood.sous.ui.history

import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.rating.OfflineRatingRepository
import com.asmahood.sous.data.tag.OfflineTagRepository
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.testing.MainDispatcherRule
import java.time.LocalDate
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * History's state over a real database, the real kitchen state and the real rating repository.
 * Runs on real dispatchers, so waits are wall-clock with timeouts.
 */
@RunWith(RobolectricTestRunner::class)
class HistoryViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val f = KitchenFixture()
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
    fun setUp(): Unit = runBlocking {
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

    private fun viewModel(handle: SavedStateHandle = SavedStateHandle()) = HistoryViewModel(f.repository, tags, ratings, handle)

    /** Runs [block] while the state is collected, as the screen would. */
    private fun withState(vm: HistoryViewModel, block: suspend CoroutineScope.() -> Unit) = runBlocking {
        val collector = launch(Dispatchers.Default) { vm.uiState.collect {} }
        try {
            block()
        } finally {
            collector.cancel()
        }
    }

    private suspend fun HistoryViewModel.awaitLoaded(predicate: (HistoryUiState.Loaded) -> Boolean = { true }): HistoryUiState.Loaded =
        withTimeout(5.seconds) { uiState.first { it is HistoryUiState.Loaded && predicate(it) } } as HistoryUiState.Loaded

    private val HistoryUiState.Loaded.mealIds get() = entries.map { it.mealId }

    // ---- What it shows ---------------------------------------------------------------------------

    @Test
    fun `every cook is listed newest first with its slot, portions and dishes, main then sides then seasonings`() {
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
    fun `filters offer the recipes cooked, and the mains' cuisines and proteins`() {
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
    fun `each filter narrows the list, OR within a field and AND across fields`() {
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
    fun `a side's cuisine, and choices no longer on offer, don't filter`() {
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
    fun `opened for a recipe, history starts filtered to it, and a later change wins over the argument`() {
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
    fun `rating a dish from history saves it, and it can be changed and cleared`() {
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
        val stillOpen = runBlocking { withTimeout(5.seconds) { ratings.unratedMeals.first() } }.map { it.mealId }
        assertTrue(chickenAgain !in stillOpen && chickenDinner !in stillOpen)
    }

    @Test
    fun `rating a cook deleted underneath says so`() {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded { it.totalCooks == 3 }
            f.db.runInTransaction {
                f.db.openHelper.writableDatabase.execSQL("DELETE FROM meal WHERE id = ?", arrayOf<Any>(chickenAgain))
            }

            vm.rate(chickenAgain, chickenAgainDish, Rating.UP)

            assertEquals(HistoryMessage.COOK_GONE, withTimeout(5.seconds) { vm.messages.first() })
        }
    }
}
