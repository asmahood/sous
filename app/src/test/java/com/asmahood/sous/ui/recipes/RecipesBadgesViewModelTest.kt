package com.asmahood.sous.ui.recipes

import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.tags.FakeTagRepository
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import com.asmahood.sous.ui.today.ingredient
import com.asmahood.sous.ui.today.kitchenState
import com.asmahood.sous.ui.today.recipe
import com.asmahood.sous.ui.today.suggestion
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Nutrition badges on the Recipes tab's cards, ingredient search results included (#66 AC6, #68 AC4). */
@RunWith(SousJUnitRunner::class)
class RecipesBadgesViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val recipes = FakeRecipeRepository()
    private val kitchen = FakeKitchenStateRepository()
    private val tags = FakeTagRepository()
    private val subject by lazy { RecipesViewModel(recipes, kitchen, tags, FakeCatalogRepository(), SavedStateHandle()) }

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val viewModel get() = subject.also { settle() }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private val state get() = viewModel.uiState.value

    // Each serves 2.
    private val chicken = recipe(1, "Garlic chicken")
    private val beans = recipe(2, "Broccoli and beans", RecipeType.SIDE)
    private val rub = recipe(3, "Smoky rub", RecipeType.SPICE_RUB)
    private val brulee = recipe(4, "Crème brûlée", RecipeType.SIDE)

    private val chickenThigh = ingredient(50, "Chicken thigh")
    private val broccoli = ingredient(51, "Broccoli")
    private val garlic = ingredient(52, "Garlic")

    private val allSummaries = listOf(beans, brulee, chicken, rub).map { RecipeSummary(it.id, it.name, it.type) }

    private fun line(id: Long, recipe: Recipe, ingredientId: Long, grams: Double) =
        RecipeIngredient(id, recipe.id, id.toInt(), "line $id", ingredientId, amount = grams, unit = "g")

    /**
     * Chicken (a Main): 250 g chicken thigh a serving, so 62.5 g protein, 3 mg iron (17% DV) and
     * 750 mg sodium (33% DV, over a Main's 30%): High in iron and protein, ⚠ sodium.
     * Beans (a Side): 100 g broccoli a serving, so 5 g fibre (18% DV) and 400 mg sodium (17% DV):
     * High in fibre, ⚠ sodium. The rub's garlic has no nutrition data; the brûlée has no lines.
     */
    private fun kitchenFixture(): KitchenState {
        val base = kitchenState(
            suggestions = listOf(suggestion(chicken, Bucket.READY), suggestion(beans, Bucket.ALMOST), suggestion(brulee, Bucket.READY)),
            others = listOf(rub),
        )
        return base.copy(
            snapshot = base.snapshot.copy(
                ingredients = listOf(chickenThigh, broccoli, garlic),
                recipeIngredients = listOf(
                    line(1, chicken, chickenThigh.id, 500.0),
                    line(2, beans, broccoli.id, 200.0),
                    line(3, rub, garlic.id, 10.0),
                ),
                ingredientNutrition = listOf(
                    IngredientNutrition(chickenThigh.id, proteinG = 25.0, ironMg = 1.2, sodiumMg = 300.0, source = NutritionSource.SEED),
                    IngredientNutrition(broccoli.id, fibreG = 5.0, sodiumMg = 400.0, source = NutritionSource.SEED),
                ),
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
            tags.cuisines.emit(emptyList())
            tags.tags.emit(emptyList())
            tags.recipeTagIds.emit(emptyMap())
            block()
        } finally {
            collector.cancel()
        }
    }

    private fun badges(id: Long) = state.recipes.single { it.id == id }.badges

    // ---- Snacks and desserts by protein (#368 AC5) ----

    private val proteinBalls = recipe(5, "Protein balls", RecipeType.SNACK)
    private val whey = ingredient(53, "Whey protein")

    /** The fixture plus protein balls: 30 g of whey (80 g protein per 100 g) a serving, so 24 g protein. */
    private fun withProteinBalls(): KitchenState {
        val base = kitchenFixture()
        return base.copy(
            snapshot = base.snapshot.copy(
                recipes = base.snapshot.recipes + proteinBalls,
                ingredients = base.snapshot.ingredients + whey,
                recipeIngredients = base.snapshot.recipeIngredients + line(4, proteinBalls, whey.id, 60.0),
                ingredientNutrition = base.snapshot.ingredientNutrition +
                    IngredientNutrition(whey.id, proteinG = 80.0, source = NutritionSource.SEED),
            ),
            matches = base.matches + (proteinBalls.id to suggestion(proteinBalls, Bucket.READY).match),
        )
    }

    private fun runWithProteinBalls(block: suspend TestScope.() -> Unit) = runLoaded {
        recipes.summaries.emit((allSummaries + RecipeSummary(proteinBalls.id, proteinBalls.name, proteinBalls.type)).sortedBy { it.name })
        kitchen.state.value = withProteinBalls()
        block()
    }

    @Test
    fun `sorting by protein puts the most per serving first, recipes without it last in name order, and shows the grams`() =
        runWithProteinBalls {
            viewModel.onSortChange(RecipeSort.PROTEIN)

            assertEquals(listOf(chicken.id, proteinBalls.id), state.recipes.take(2).map { it.id })
            assertEquals(listOf(63, 24), state.recipes.take(2).map { it.proteinGrams })
            assertEquals(setOf(beans.id, brulee.id, rub.id), state.recipes.drop(2).map { it.id }.toSet())
        }

    @Test
    fun `sorting by protein, or filtering High in protein, shows the protein badge first`() = runLoaded {
        assertEquals(listOf(NutritionBadge.HIGH_IRON, NutritionBadge.HIGH_PROTEIN), badges(chicken.id))

        viewModel.onSortChange(RecipeSort.PROTEIN)
        assertEquals(listOf(NutritionBadge.HIGH_PROTEIN, NutritionBadge.HIGH_IRON), badges(chicken.id))

        viewModel.onSortChange(RecipeSort.NAME)
        viewModel.onFiltersChange(RecipeFilters(nutrition = NutritionFilter(highIn = setOf(NutritionBadge.HIGH_PROTEIN))))
        assertEquals(listOf(NutritionBadge.HIGH_PROTEIN, NutritionBadge.HIGH_IRON), badges(chicken.id))
    }

    @Test
    fun `protein grams show only under the protein sort`() = runWithProteinBalls {
        assertEquals(listOf<Int?>(null), state.recipes.map { it.proteinGrams }.distinct())
    }

    @Test
    fun `a high-protein snack is found by the Snack type and High in protein filters`() = runWithProteinBalls {
        viewModel.onFiltersChange(
            RecipeFilters(types = setOf(RecipeType.SNACK), nutrition = NutritionFilter(highIn = setOf(NutritionBadge.HIGH_PROTEIN))),
        )

        assertEquals(listOf(proteinBalls.id), state.recipes.map { it.id })
        assertEquals(listOf(NutritionBadge.HIGH_PROTEIN), badges(proteinBalls.id))
    }

    @Test
    fun `each card shows at most two badges, High in first`() = runLoaded {
        // Chicken has three; the caution is the one left off.
        assertEquals(listOf(NutritionBadge.HIGH_IRON, NutritionBadge.HIGH_PROTEIN), badges(chicken.id))
        assertEquals(listOf(NutritionBadge.HIGH_FIBRE, NutritionBadge.CAUTION_SODIUM), badges(beans.id))
    }

    @Test
    fun `no badges without nutrition data`() = runLoaded {
        assertEquals(emptyList<NutritionBadge>(), badges(rub.id))
        assertEquals(emptyList<NutritionBadge>(), badges(brulee.id))
    }

    @Test
    fun `no badges before the kitchen state`() = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        try {
            recipes.summaries.emit(allSummaries)

            assertEquals(listOf(emptyList<NutritionBadge>()), state.recipes.map { it.badges }.distinct())
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `ingredient search results show their badges`() = runLoaded {
        viewModel.onFiltersChange(RecipeFilters(ingredientIds = linkedSetOf(broccoli.id)))

        assertEquals(listOf(beans.id), state.recipes.map { it.id })
        assertEquals(listOf(NutritionBadge.HIGH_FIBRE, NutritionBadge.CAUTION_SODIUM), badges(beans.id))
    }

    @Test
    fun `the badges follow the recipe's nutrition`() = runLoaded {
        val fixture = kitchenFixture()
        kitchen.state.value = fixture.copy(
            snapshot = fixture.snapshot.copy(
                ingredientNutrition = listOf(
                    IngredientNutrition(broccoli.id, fibreG = 5.0, sodiumMg = 10.0, source = NutritionSource.SEED),
                ),
            ),
        )

        assertEquals(emptyList<NutritionBadge>(), badges(chicken.id))
        assertEquals(listOf(NutritionBadge.HIGH_FIBRE), badges(beans.id))
    }
}

