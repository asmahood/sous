package com.asmahood.sous.ui.recipes

import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeCuisine
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.ui.tags.FakeTagRepository
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import com.asmahood.sous.ui.today.kitchenState
import com.asmahood.sous.ui.today.recipe
import com.asmahood.sous.ui.today.suggestion
import java.time.Instant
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

@RunWith(SousJUnitRunner::class)
class RecipesViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val recipes = FakeRecipeRepository()
    private val kitchen = FakeKitchenStateRepository()
    private val tags = FakeTagRepository()
    private var savedStateHandle = SavedStateHandle()
    private val subject by lazy { RecipesViewModel(recipes, kitchen, tags, FakeCatalogRepository(), savedStateHandle) }

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val viewModel get() = subject.also { settle() }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    /** Runs [block] with the state flow subscribed. */
    private fun runWithState(block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collector.cancel()
        }
    }

    private val state get() = viewModel.uiState.value

    private val chicken = recipe(1, "Garlic chicken", prepMinutes = 15, cookMinutes = 30, photoPath = "/photos/1.jpg")
    private val beans = recipe(2, "Baked beans", RecipeType.SIDE, cookMinutes = 40)
    private val rub = recipe(3, "Smoky rub", RecipeType.SPICE_RUB, prepMinutes = 5)
    private val brulee = recipe(4, "Crème brûlée", RecipeType.SIDE)

    private fun summary(recipe: Recipe) = RecipeSummary(recipe.id, recipe.name, recipe.type)

    /** Summaries in name order, like the repository. */
    private val allSummaries = listOf(beans, brulee, chicken, rub).map(::summary)

    private val cookedAt = Instant.parse("2026-11-20T19:00:00Z")

    /**
     * Every test recipe matched: chicken Ready, beans Almost, rub Needs shopping, brûlée Ready.
     * Chicken is Italian and Mexican; chicken was last rated Loved it, beans cooked but never rated.
     */
    private fun fullKitchen(): KitchenState {
        val base = kitchenState(
            suggestions = listOf(
                suggestion(chicken, Bucket.READY),
                suggestion(beans, Bucket.ALMOST),
                suggestion(brulee, Bucket.READY),
            ),
            others = listOf(rub),
        )
        val rubMatch = suggestion(rub, Bucket.NEEDS_SHOPPING).match
        return base.copy(
            snapshot = base.snapshot.copy(
                recipeCuisines = listOf(RecipeCuisine(1, 20), RecipeCuisine(1, 10)),
                meals = listOf(
                    Meal(id = 1, status = MealStatus.COOKED, portions = 2, cookedAt = cookedAt.minusSeconds(86_400 * 3), createdAt = cookedAt),
                    Meal(id = 2, status = MealStatus.COOKED, portions = 2, cookedAt = cookedAt, createdAt = cookedAt),
                ),
                mealDishes = listOf(
                    MealDish(id = 1, mealId = 1, recipeId = 1, recipeName = "Garlic chicken", role = DishRole.MAIN, rating = Rating.DOWN),
                    MealDish(id = 2, mealId = 2, recipeId = 1, recipeName = "Garlic chicken", role = DishRole.MAIN, rating = Rating.UP),
                    MealDish(id = 3, mealId = 2, recipeId = 2, recipeName = "Baked beans", role = DishRole.SIDE),
                ),
            ),
            matches = base.matches + (rub.id to rubMatch),
        )
    }

    private val cuisines = listOf(Cuisine(10, "Mexican"), Cuisine(20, "Italian"), Cuisine(30, "Thai"))

    private fun row(id: Long) = state.recipes.single { it.id == id }

    @Test
    fun `not loaded until the recipes load`() = runWithState {
        kitchen.state.value = fullKitchen()
        tags.cuisines.emit(cuisines)

        assertFalse(state.isLoaded)
    }

    @Test
    fun `no recipes is loaded with no library`() = runWithState {
        recipes.summaries.emit(emptyList())

        assertTrue(state.isLoaded)
        assertFalse(state.hasRecipes)
        assertEquals(emptyList<RecipeRow>(), state.recipes)
    }

    @Test
    fun `before the kitchen state the rows show name and type in the repository's order`() = runWithState {
        recipes.summaries.emit(allSummaries)

        assertTrue(state.isLoaded)
        assertTrue(state.hasRecipes)
        assertEquals(allSummaries.map { RecipeRow(it.id, it.name, it.type) }, state.recipes)
    }

    @Test
    fun `the kitchen state fills in each row`() = runWithState {
        recipes.summaries.emit(allSummaries)
        tags.cuisines.emit(cuisines)
        kitchen.state.value = fullKitchen()

        assertEquals(
            RecipeRow(
                id = 1,
                name = "Garlic chicken",
                type = RecipeType.MAIN,
                photoPath = "/photos/1.jpg",
                cuisines = listOf("Italian", "Mexican"),
                totalMinutes = 45,
                bucket = Bucket.READY,
                latestRating = Rating.UP,
            ),
            row(1),
        )
        assertEquals(listOf(2L, 4L, 1L, 3L), state.recipes.map { it.id })
    }

    @Test
    fun `cuisines appear once their names load`() = runWithState {
        recipes.summaries.emit(allSummaries)
        kitchen.state.value = fullKitchen()

        assertEquals(emptyList<String>(), row(1).cuisines)
        assertEquals(Bucket.READY, row(1).bucket)

        tags.cuisines.emit(cuisines)

        assertEquals(listOf("Italian", "Mexican"), row(1).cuisines)
    }

    @Test
    fun `total time is prep plus cook, null when neither is set`() = runWithState {
        recipes.summaries.emit(allSummaries)
        kitchen.state.value = fullKitchen()

        assertEquals(45, row(1).totalMinutes)
        assertEquals(40, row(2).totalMinutes)
        assertEquals(5, row(3).totalMinutes)
        assertNull(row(4).totalMinutes)
    }

    @Test
    fun `rubs get a bucket badge too`() = runWithState {
        recipes.summaries.emit(allSummaries)
        kitchen.state.value = fullKitchen()

        assertEquals(Bucket.ALMOST, row(2).bucket)
        assertEquals(Bucket.NEEDS_SHOPPING, row(3).bucket)
    }

    @Test
    fun `no rating when never rated or never cooked`() = runWithState {
        recipes.summaries.emit(allSummaries)
        kitchen.state.value = fullKitchen()

        assertNull(row(2).latestRating)
        assertNull(row(3).latestRating)
    }

    @Test
    fun `a recipe the kitchen state doesn't know yet shows name and type only`() = runWithState {
        kitchen.state.value = fullKitchen()
        recipes.summaries.emit(allSummaries + RecipeSummary(9, "Zucchini fritters", RecipeType.SIDE))

        assertEquals(RecipeRow(9, "Zucchini fritters", RecipeType.SIDE), row(9))
    }

    @Test
    fun `search narrows by name, ignoring case`() = runWithState {
        recipes.summaries.emit(allSummaries)

        viewModel.onQueryChange("CHICK")

        assertEquals("CHICK", state.query)
        assertEquals(listOf(1L), state.recipes.map { it.id })
    }

    @Test
    fun `search ignores accents both ways`() = runWithState {
        recipes.summaries.emit(allSummaries + RecipeSummary(5, "Pho", RecipeType.MAIN))

        viewModel.onQueryChange("creme")
        assertEquals(listOf(4L), state.recipes.map { it.id })

        viewModel.onQueryChange("phở")
        assertEquals(listOf(5L), state.recipes.map { it.id })
    }

    @Test
    fun `search matches anywhere in the name and trims the query`() = runWithState {
        recipes.summaries.emit(allSummaries)

        viewModel.onQueryChange("  beans ")

        assertEquals(listOf(2L), state.recipes.map { it.id })
    }

    @Test
    fun `a blank search shows everything`() = runWithState {
        recipes.summaries.emit(allSummaries)

        viewModel.onQueryChange("   ")

        assertEquals(allSummaries.map { it.id }, state.recipes.map { it.id })
    }

    @Test
    fun `no match keeps the library`() = runWithState {
        recipes.summaries.emit(allSummaries)

        viewModel.onQueryChange("lasagne")

        assertTrue(state.hasRecipes)
        assertEquals(emptyList<RecipeRow>(), state.recipes)
    }

    @Test
    fun `the search survives process death`() = runWithState {
        recipes.summaries.emit(allSummaries)
        viewModel.onQueryChange("rub")

        assertEquals("rub", savedStateHandle.get<String>(RecipesViewModel.KEY_QUERY))
    }

    @Test
    fun `a restored search applies straight away`() {
        savedStateHandle = SavedStateHandle(mapOf(RecipesViewModel.KEY_QUERY to "rub"))
        runWithState {
            recipes.summaries.emit(allSummaries)

            assertEquals("rub", viewModel.query.value)
            assertEquals(listOf(3L), state.recipes.map { it.id })
        }
    }

    @Test
    fun `the rows follow later changes`() = runWithState {
        recipes.summaries.emit(listOf(summary(chicken)))
        recipes.summaries.emit(listOf(summary(chicken), summary(rub)))

        assertEquals(listOf(1L, 3L), state.recipes.map { it.id })
    }
}
