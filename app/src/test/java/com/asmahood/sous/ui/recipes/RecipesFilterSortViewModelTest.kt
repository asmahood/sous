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
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeCuisine
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Tag
import com.asmahood.sous.engine.score.Score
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
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Recipes tab's filters (#11 AC2) and sorts (#11 AC4). */
@RunWith(SousJUnitRunner::class)
class RecipesFilterSortViewModelTest {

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

    private val state get() = viewModel.uiState.value
    private val ids get() = state.recipes.map { it.id }

    private val chicken = recipe(1, "Garlic chicken", prepMinutes = 15, cookMinutes = 30).copy(mainProtein = Protein.CHICKEN)
    private val beans = recipe(2, "Baked beans", RecipeType.SIDE, cookMinutes = 40).copy(mainProtein = Protein.LEGUMES)
    private val rub = recipe(3, "Smoky rub", RecipeType.SPICE_RUB, prepMinutes = 5)
    private val brulee = recipe(4, "Crème brûlée", RecipeType.SIDE)

    private val italian = 20L
    private val mexican = 10L
    private val thai = 30L
    private val mediterranean = 40L
    private val cuisines = listOf(
        Cuisine(mexican, "Mexican"),
        Cuisine(italian, "Italian"),
        Cuisine(thai, "Thai"),
        Cuisine(mediterranean, "Mediterranean"),
    )

    private val weeknight = Tag(100, "Weeknight")
    private val grill = Tag(101, "grill")
    private val unusedTag = Tag(102, "Party")

    /** Summaries in name order, like the repository. */
    private val allSummaries = listOf(beans, brulee, chicken, rub).map { RecipeSummary(it.id, it.name, it.type) }

    private fun cooked(id: Long, on: String) =
        Meal(id = id, status = MealStatus.COOKED, portions = 2, cookedAt = Instant.parse(on), createdAt = Instant.parse(on))

    private fun dish(id: Long, mealId: Long, recipe: Recipe, rating: Rating?) =
        MealDish(id = id, mealId = mealId, recipeId = recipe.id, recipeName = recipe.name, role = DishRole.MAIN, rating = rating)

    private fun scored(recipe: Recipe, bucket: Bucket, score: Double) =
        suggestion(recipe, bucket).copy(score = Score(score, emptyList(), emptyList()))

    /**
     * Chicken: Ready (5 pts), Italian, 45 min, cooked Nov 20, Loved it. Beans: Almost (9 pts),
     * Mexican, 40 min, cooked Nov 10, Didn't like it. Brûlée: Ready (8 pts), Mediterranean, no time,
     * never cooked. Rub: Needs shopping (no score), 5 min, never cooked.
     */
    private fun kitchenFixture(): KitchenState {
        val base = kitchenState(
            suggestions = listOf(
                scored(brulee, Bucket.READY, 8.0),
                scored(chicken, Bucket.READY, 5.0),
                scored(beans, Bucket.ALMOST, 9.0),
            ),
            others = listOf(rub),
        )
        return base.copy(
            snapshot = base.snapshot.copy(
                recipeCuisines = listOf(
                    RecipeCuisine(chicken.id, italian),
                    RecipeCuisine(beans.id, mexican),
                    RecipeCuisine(brulee.id, mediterranean),
                ),
                meals = listOf(cooked(1, "2026-11-10T19:00:00Z"), cooked(2, "2026-11-20T19:00:00Z")),
                mealDishes = listOf(dish(1, 1, beans, Rating.DOWN), dish(2, 2, chicken, Rating.UP)),
            ),
            matches = base.matches + (rub.id to suggestion(rub, Bucket.NEEDS_SHOPPING).match),
        )
    }

    /** Loads everything, then runs [block] with the state flow subscribed. */
    private fun runLoaded(block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        testScheduler.runCurrent()
        try {
            recipes.summaries.emit(allSummaries)
            kitchen.state.value = kitchenFixture()
            tags.cuisines.emit(cuisines)
            tags.tags.emit(listOf(grill, weeknight, unusedTag))
            tags.recipeTagIds.emit(mapOf(chicken.id to setOf(weeknight.id), rub.id to setOf(grill.id, weeknight.id)))
            block()
        } finally {
            collector.cancel()
        }
    }

    private fun filter(filters: RecipeFilters) = viewModel.onFiltersChange(filters)

    // ---- filters -------------------------------------------------------------

    @Test
    fun `no filters show everything`() = runLoaded {
        assertFalse(state.filters.isActive)
        assertEquals(listOf(2L, 4L, 1L, 3L), ids)
    }

    @Test
    fun `values within a field combine with OR`() = runLoaded {
        filter(RecipeFilters(cuisineIds = setOf(italian, mediterranean)))

        assertEquals(listOf(4L, 1L), ids)
    }

    @Test
    fun `fields combine with AND`() = runLoaded {
        filter(RecipeFilters(types = setOf(RecipeType.MAIN), cuisineIds = setOf(italian, mediterranean)))
        assertEquals(listOf(1L), ids)

        filter(RecipeFilters(types = setOf(RecipeType.SIDE), cuisineIds = setOf(italian, mediterranean)))
        assertEquals(listOf(4L), ids)

        filter(RecipeFilters(types = setOf(RecipeType.SIDE), cuisineIds = setOf(italian), maxMinutes = 60))
        assertEquals(emptyList<Long>(), ids)
        assertTrue(state.hasRecipes)
    }

    @Test
    fun `type filter`() = runLoaded {
        filter(RecipeFilters(types = setOf(RecipeType.SIDE, RecipeType.SPICE_RUB)))

        assertEquals(listOf(2L, 4L, 3L), ids)
    }

    @Test
    fun `filtering by Glaze or Dressing alone finds none here, and nothing else`() = runLoaded {
        filter(RecipeFilters(types = setOf(RecipeType.GLAZE, RecipeType.DRESSING)))

        assertEquals(emptyList<Long>(), ids)
        assertTrue(state.hasRecipes)
    }

    @Test
    fun `protein filter leaves out rubs and recipes without a protein`() = runLoaded {
        filter(RecipeFilters(proteins = setOf(Protein.CHICKEN, Protein.LEGUMES)))

        assertEquals(listOf(2L, 1L), ids)
    }

    @Test
    fun `tag filter`() = runLoaded {
        filter(RecipeFilters(tagIds = setOf(grill.id)))
        assertEquals(listOf(3L), ids)

        filter(RecipeFilters(tagIds = setOf(grill.id, weeknight.id)))
        assertEquals(listOf(1L, 3L), ids)
    }

    @Test
    fun `max time includes the limit and leaves out recipes with no time`() = runLoaded {
        filter(RecipeFilters(maxMinutes = 40))

        assertEquals(listOf(2L, 3L), ids)
    }

    @Test
    fun `filters and the name search apply together`() = runLoaded {
        viewModel.onQueryChange("b")
        filter(RecipeFilters(types = setOf(RecipeType.SIDE)))
        assertEquals(listOf(2L, 4L), ids)

        viewModel.onQueryChange("beans")
        assertEquals(listOf(2L), ids)

        filter(RecipeFilters(types = setOf(RecipeType.MAIN)))
        assertEquals(emptyList<Long>(), ids)
    }

    @Test
    fun `clearing the filters shows everything again`() = runLoaded {
        filter(RecipeFilters(types = setOf(RecipeType.MAIN), maxMinutes = 15))
        assertEquals(emptyList<Long>(), ids)

        filter(RecipeFilters())

        assertEquals(listOf(2L, 4L, 1L, 3L), ids)
        assertFalse(state.filters.isActive)
    }

    @Test
    fun `choices no longer on offer are dropped`() = runLoaded {
        filter(RecipeFilters(cuisineIds = setOf(italian, thai, 999L), tagIds = setOf(unusedTag.id), proteins = setOf(Protein.FISH)))

        assertEquals(RecipeFilters(cuisineIds = setOf(italian)), state.filters)
        assertEquals(listOf(1L), ids)
    }

    @Test
    fun `options are the cuisines, proteins and tags some recipe has`() = runLoaded {
        val options = state.filterOptions

        assertEquals(RecipeType.entries, options.types)
        assertEquals(
            listOf(NamedOption(italian, "Italian"), NamedOption(mediterranean, "Mediterranean"), NamedOption(mexican, "Mexican")),
            options.cuisines,
        )
        assertEquals(listOf(Protein.CHICKEN, Protein.LEGUMES), options.proteins)
        assertEquals(listOf(NamedOption(grill.id, "grill"), NamedOption(weeknight.id, "Weeknight")), options.tags)
    }

    @Test
    fun `the list loads before tags do`() = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        try {
            recipes.summaries.emit(allSummaries)
            kitchen.state.value = kitchenFixture()

            assertTrue(state.isLoaded)
            assertEquals(4, state.recipes.size)
            assertEquals(emptyList<NamedOption>(), state.filterOptions.tags)
        } finally {
            collector.cancel()
        }
    }

    // ---- sorts ---------------------------------------------------------------

    private fun sortedIds(sort: RecipeSort): List<Long> {
        viewModel.onSortChange(sort)
        assertEquals(sort, state.sort)
        return ids
    }

    @Test
    fun `name sort is the default`() = runLoaded {
        assertEquals(RecipeSort.NAME, state.sort)
        assertEquals(listOf(2L, 4L, 1L, 3L), sortedIds(RecipeSort.NAME))
    }

    @Test
    fun `readiness sorts by bucket, then score`() = runLoaded {
        assertEquals(listOf(4L, 1L, 2L, 3L), sortedIds(RecipeSort.READINESS))
    }

    @Test
    fun `readiness puts recipes not matched yet last`() = runLoaded {
        recipes.summaries.emit(allSummaries + RecipeSummary(5, "Aloo gobi", RecipeType.MAIN))

        assertEquals(listOf(4L, 1L, 2L, 3L, 5L), sortedIds(RecipeSort.READINESS))
    }

    @Test
    fun `readiness puts unscored recipes after scored ones in the same bucket`() = runLoaded {
        val base = kitchenFixture()
        kitchen.state.value = base.copy(matches = base.matches + (rub.id to suggestion(rub, Bucket.READY).match))

        assertEquals(listOf(4L, 1L, 3L, 2L), sortedIds(RecipeSort.READINESS))
    }

    @Test
    fun `rating sorts best first, never rated last in name order`() = runLoaded {
        assertEquals(listOf(1L, 2L, 4L, 3L), sortedIds(RecipeSort.RATING))
    }

    @Test
    fun `total time sorts shortest first, no time last`() = runLoaded {
        assertEquals(listOf(3L, 2L, 1L, 4L), sortedIds(RecipeSort.TOTAL_TIME))
    }

    @Test
    fun `recently cooked sorts newest first, never cooked last`() = runLoaded {
        assertEquals(listOf(1L, 2L, 4L, 3L), sortedIds(RecipeSort.RECENTLY_COOKED))
    }

    @Test
    fun `least recently cooked puts never cooked first, then oldest`() = runLoaded {
        assertEquals(listOf(4L, 3L, 2L, 1L), sortedIds(RecipeSort.LEAST_RECENTLY_COOKED))
    }

    @Test
    fun `sort applies after filtering`() = runLoaded {
        filter(RecipeFilters(types = setOf(RecipeType.SIDE)))

        assertEquals(listOf(2L, 4L), sortedIds(RecipeSort.TOTAL_TIME))
        assertEquals(listOf(4L, 2L), sortedIds(RecipeSort.READINESS))
    }

    // ---- process death -------------------------------------------------------

    @Test
    fun `filters and sort are kept in the saved state`() = runLoaded {
        viewModel.onSortChange(RecipeSort.RATING)
        filter(
            RecipeFilters(
                types = setOf(RecipeType.MAIN),
                cuisineIds = setOf(italian),
                proteins = setOf(Protein.CHICKEN),
                tagIds = setOf(weeknight.id),
                maxMinutes = 45,
            ),
        )

        assertEquals("RATING", savedStateHandle.get<String>(RecipesViewModel.KEY_SORT))
        assertArrayEquals(arrayOf("MAIN"), savedStateHandle.get<Array<String>>(RecipesViewModel.KEY_TYPES))
        assertArrayEquals(longArrayOf(italian), savedStateHandle.get<LongArray>(RecipesViewModel.KEY_CUISINES))
        assertArrayEquals(arrayOf("CHICKEN"), savedStateHandle.get<Array<String>>(RecipesViewModel.KEY_PROTEINS))
        assertArrayEquals(longArrayOf(weeknight.id), savedStateHandle.get<LongArray>(RecipesViewModel.KEY_TAGS))
        assertEquals(45, savedStateHandle.get<Int>(RecipesViewModel.KEY_MAX_MINUTES))

        filter(RecipeFilters())
        assertNull(savedStateHandle.get<Int>(RecipesViewModel.KEY_MAX_MINUTES))
    }

    @Test
    fun `restored filters and sort apply straight away`() {
        savedStateHandle = SavedStateHandle(
            mapOf(
                RecipesViewModel.KEY_SORT to "TOTAL_TIME",
                RecipesViewModel.KEY_TYPES to arrayOf("SIDE", "SPICE_RUB"),
                RecipesViewModel.KEY_MAX_MINUTES to 60,
            ),
        )
        runLoaded {
            assertEquals(RecipeSort.TOTAL_TIME, state.sort)
            assertEquals(RecipeFilters(types = setOf(RecipeType.SIDE, RecipeType.SPICE_RUB), maxMinutes = 60), state.filters)
            assertEquals(listOf(3L, 2L), ids)
        }
    }

    @Test
    fun `an unknown saved sort falls back to name`() {
        savedStateHandle = SavedStateHandle(mapOf(RecipesViewModel.KEY_SORT to "SPICINESS"))
        runLoaded {
            assertEquals(RecipeSort.NAME, state.sort)
        }
    }
}
