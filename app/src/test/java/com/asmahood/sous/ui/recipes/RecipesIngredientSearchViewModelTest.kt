package com.asmahood.sous.ui.recipes

import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.tags.FakeTagRepository
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import com.asmahood.sous.ui.today.ingredient
import com.asmahood.sous.ui.today.kitchenState
import com.asmahood.sous.ui.today.recipe
import com.asmahood.sous.ui.today.suggestion
import java.time.Instant
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Searching the Recipes tab by ingredient (#12 AC1-AC4) and opening it pre-filled (AC5). */
@RunWith(SousJUnitRunner::class)
class RecipesIngredientSearchViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val recipes = FakeRecipeRepository()
    private val kitchen = FakeKitchenStateRepository()
    private val tags = FakeTagRepository()
    private val catalog = FakeCatalogRepository()
    private var savedStateHandle = SavedStateHandle()
    // Created on first use, after the rule has set the main dispatcher.
    private var current: RecipesViewModel? = null
    private val subject get() = current ?: newViewModel().also { current = it }

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private var viewModel: RecipesViewModel
        get() = subject.also { settle() }
        set(value) {
            current = value
        }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private fun newViewModel() = RecipesViewModel(recipes, kitchen, tags, catalog, savedStateHandle)

    private val state get() = viewModel.uiState.value
    private val ids get() = state.recipes.map { it.id }

    private val chicken = recipe(1, "Garlic chicken")
    private val beans = recipe(2, "Broccoli and beans", RecipeType.SIDE)
    private val rub = recipe(3, "Smoky rub", RecipeType.SPICE_RUB)
    private val brulee = recipe(4, "Crème brûlée", RecipeType.SIDE)

    private val broccoli = ingredient(50, "Broccoli")
    private val garlic = ingredient(51, "Garlic")
    private val lemon = ingredient(52, "Lemon")
    private val carrot = ingredient(53, "Carrot")

    /** Summaries in name order, like the repository. */
    private val allSummaries = listOf(beans, brulee, chicken, rub).map { RecipeSummary(it.id, it.name, it.type) }

    private fun line(id: Long, recipe: Recipe, ingredientId: Long, optional: Boolean = false) =
        RecipeIngredient(id, recipe.id, id.toInt(), "line $id", ingredientId, optional = optional)

    private fun cooked(id: Long, on: String) =
        Meal(id = id, status = MealStatus.COOKED, portions = 2, cookedAt = Instant.parse(on), createdAt = Instant.parse(on))

    private fun dish(id: Long, mealId: Long, recipe: Recipe, rating: Rating) =
        MealDish(id = id, mealId = mealId, recipeId = recipe.id, recipeName = recipe.name, role = DishRole.MAIN, rating = rating)

    /**
     * Chicken: garlic, lemon (optional), Ready, Loved it. Beans: broccoli, garlic (twice), Almost,
     * Didn't like it. Rub: garlic. Brûlée: nothing. Carrot is in no recipe.
     */
    private fun kitchenFixture(): KitchenState {
        val base = kitchenState(
            suggestions = listOf(suggestion(chicken, Bucket.READY), suggestion(beans, Bucket.ALMOST), suggestion(brulee, Bucket.READY)),
            others = listOf(rub),
        )
        return base.copy(
            snapshot = base.snapshot.copy(
                ingredients = listOf(broccoli, garlic, lemon, carrot),
                recipeIngredients = listOf(
                    line(1, chicken, garlic.id),
                    line(2, chicken, lemon.id, optional = true),
                    line(3, beans, broccoli.id),
                    line(4, beans, garlic.id),
                    line(5, beans, garlic.id),
                    line(6, rub, garlic.id),
                ),
                meals = listOf(cooked(1, "2026-11-10T19:00:00Z"), cooked(2, "2026-11-20T19:00:00Z")),
                mealDishes = listOf(dish(1, 1, beans, Rating.DOWN), dish(2, 2, chicken, Rating.UP)),
            ),
            matches = base.matches + (rub.id to suggestion(rub, Bucket.NEEDS_SHOPPING).match),
        )
    }

    private val produce = Category(
        id = 1,
        name = "Produce",
        sortOrder = 0,
        defaultTrackingMode = TrackingMode.EXACT,
        defaultBaseUnit = BaseUnit.EACH,
        defaultLocation = Location.FRIDGE,
    )

    /** Loads everything, then runs [block] with the state flows subscribed. */
    private fun runLoaded(block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        val searchCollector = launch { subject.ingredientSearch.collect {} }
        testScheduler.runCurrent()
        try {
            catalog.catalog.value = listOf(CategoryWithIngredients(produce, listOf(broccoli, carrot, garlic, lemon)))
            catalog.aliases.value = mapOf(broccoli.id to listOf("calabrese"))
            recipes.summaries.emit(allSummaries)
            kitchen.state.value = kitchenFixture()
            tags.cuisines.emit(emptyList())
            tags.tags.emit(emptyList())
            tags.recipeTagIds.emit(emptyMap())
            block()
        } finally {
            searchCollector.cancel()
            collector.cancel()
        }
    }

    private fun pick(vararg ingredientIds: Long, base: RecipeFilters = RecipeFilters()) =
        viewModel.onFiltersChange(base.copy(ingredientIds = ingredientIds.toCollection(LinkedHashSet())))

    @Test
    fun `one ingredient shows every recipe that uses it`() = runLoaded {
        pick(garlic.id)

        assertEquals(listOf(2L, 1L, 3L), ids)
        assertTrue(state.filters.isSet(FilterField.INGREDIENT))
        assertEquals(mapOf(garlic.id to "Garlic"), state.filterOptions.ingredientNames)
    }

    @Test
    fun `optional lines count`() = runLoaded {
        pick(lemon.id)

        assertEquals(listOf(1L), ids)
    }

    @Test
    fun `several ingredients show recipes that use all of them`() = runLoaded {
        pick(broccoli.id, garlic.id)
        assertEquals(listOf(2L), ids)

        pick(garlic.id, lemon.id)
        assertEquals(listOf(1L), ids)

        pick(broccoli.id, lemon.id)
        assertEquals(emptyList<Long>(), ids)
        assertTrue(state.hasRecipes)
    }

    @Test
    fun `picks keep their order`() = runLoaded {
        pick(lemon.id, garlic.id)

        assertEquals(listOf(lemon.id, garlic.id), state.filters.ingredientIds.toList())
    }

    @Test
    fun `ingredients combine with the other filters`() = runLoaded {
        pick(garlic.id, base = RecipeFilters(types = setOf(RecipeType.SIDE)))
        assertEquals(listOf(2L), ids)

        pick(garlic.id, base = RecipeFilters(types = setOf(RecipeType.MAIN, RecipeType.SPICE_RUB)))
        assertEquals(listOf(1L, 3L), ids)
    }

    @Test
    fun `ingredients combine with the name search and the sort`() = runLoaded {
        pick(garlic.id)
        viewModel.onSortChange(RecipeSort.RATING)
        assertEquals(listOf(1L, 2L, 3L), ids)

        viewModel.onQueryChange("smoky")
        assertEquals(listOf(3L), ids)
    }

    @Test
    fun `each result keeps its bucket`() = runLoaded {
        pick(garlic.id)

        assertEquals(listOf(Bucket.ALMOST, Bucket.READY, Bucket.NEEDS_SHOPPING), state.recipes.map { it.bucket })
    }

    @Test
    fun `clear all clears the ingredients too`() = runLoaded {
        pick(garlic.id, base = RecipeFilters(types = setOf(RecipeType.SIDE)))

        viewModel.onFiltersChange(RecipeFilters())

        assertFalse(state.filters.isActive)
        assertEquals(listOf(2L, 4L, 1L, 3L), ids)
    }

    @Test
    fun `an ingredient no longer in the catalog is dropped`() = runLoaded {
        pick(99L)

        assertTrue(state.filters.ingredientIds.isEmpty())
        assertEquals(listOf(2L, 4L, 1L, 3L), ids)
    }

    @Test
    fun `picks wait for the kitchen state rather than show nothing`() = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        try {
            recipes.summaries.emit(allSummaries)
            tags.cuisines.emit(emptyList())
            tags.tags.emit(emptyList())
            tags.recipeTagIds.emit(emptyMap())
            pick(garlic.id)
            assertFalse(state.isLoaded)

            kitchen.state.value = kitchenFixture()
            assertTrue(state.isLoaded)
            assertEquals(listOf(2L, 1L, 3L), ids)
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `picks survive process death`() = runLoaded {
        pick(broccoli.id, garlic.id)
        assertArrayEquals(longArrayOf(broccoli.id, garlic.id), savedStateHandle[RecipesViewModel.KEY_INGREDIENTS])

        viewModel = newViewModel()
        val collector = launch { subject.uiState.collect {} }
        try {
            assertEquals(listOf(broccoli.id, garlic.id), state.filters.ingredientIds.toList())
            assertEquals(listOf(2L), ids)
        } finally {
            collector.cancel()
        }
    }

    // ---- the picker's search ---------------------------------------------------

    @Test
    fun `the picker searches the catalog by name and says how many recipes use each match`() = runLoaded {
        viewModel.onIngredientQueryChange("gar")

        assertEquals("gar", viewModel.ingredientQuery.value)
        assertEquals(listOf(IngredientMatch(garlic.id, "Garlic", 3)), viewModel.ingredientSearch.value.matches)
    }

    @Test
    fun `the picker finds an ingredient by alias, and one in no recipe`() = runLoaded {
        viewModel.onIngredientQueryChange("calab")
        assertEquals(listOf(IngredientMatch(broccoli.id, "Broccoli", 1)), viewModel.ingredientSearch.value.matches)

        viewModel.onIngredientQueryChange("car")
        assertEquals(listOf(IngredientMatch(carrot.id, "Carrot", 0)), viewModel.ingredientSearch.value.matches)
    }

    @Test
    fun `a blank picker search matches nothing`() = runLoaded {
        viewModel.onIngredientQueryChange("  ")

        assertTrue(viewModel.ingredientSearch.value.matches.isEmpty())
    }

    @Test
    fun `the picker search survives process death`() = runLoaded {
        viewModel.onIngredientQueryChange("broc")

        viewModel = newViewModel()
        assertEquals("broc", viewModel.ingredientQuery.value)
    }

    // ---- opened pre-filled (RecipesUsing) --------------------------------------

    @Test
    fun `opened for an ingredient, it starts with just that ingredient`() {
        savedStateHandle = SavedStateHandle(mapOf(RecipesViewModel.ARG_INGREDIENT_ID to garlic.id))
        viewModel = newViewModel()
        runLoaded {
            assertEquals(setOf(garlic.id), state.filters.ingredientIds)
            assertEquals(listOf(2L, 1L, 3L), ids)
        }
    }

    @Test
    fun `opened for an ingredient, restored picks win over the argument`() {
        savedStateHandle = SavedStateHandle(
            mapOf(
                RecipesViewModel.ARG_INGREDIENT_ID to garlic.id,
                RecipesViewModel.KEY_INGREDIENTS to longArrayOf(broccoli.id),
            ),
        )
        viewModel = newViewModel()
        runLoaded {
            assertEquals(setOf(broccoli.id), state.filters.ingredientIds)
        }
    }

    @Test
    fun `opened for an ingredient, unpicking it sticks`() {
        savedStateHandle = SavedStateHandle(mapOf(RecipesViewModel.ARG_INGREDIENT_ID to garlic.id))
        viewModel = newViewModel()
        runLoaded {
            viewModel.onFiltersChange(RecipeFilters())
            viewModel = newViewModel()
            val collector = launch { subject.uiState.collect {} }
            try {
                assertNull(state.filters.ingredientIds.firstOrNull())
            } finally {
                collector.cancel()
            }
        }
    }
}
