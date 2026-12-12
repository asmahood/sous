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
import com.asmahood.sous.engine.nutrition.NutritionBadge.CAUTION_SAT_FAT
import com.asmahood.sous.engine.nutrition.NutritionBadge.CAUTION_SODIUM
import com.asmahood.sous.engine.nutrition.NutritionBadge.HIGH_CALCIUM
import com.asmahood.sous.engine.nutrition.NutritionBadge.HIGH_FIBRE
import com.asmahood.sous.engine.nutrition.NutritionBadge.HIGH_IRON
import com.asmahood.sous.engine.nutrition.NutritionBadge.HIGH_PROTEIN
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
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Recipes tab's Nutrition filter, on its own and with the other filters (#68 AC1, AC2). */
@RunWith(SousJUnitRunner::class)
class RecipesNutritionFilterViewModelTest {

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

    // Each serves 2.
    private val chicken = recipe(1, "Garlic chicken")
    private val beans = recipe(2, "Broccoli and beans", RecipeType.SIDE)
    private val rub = recipe(3, "Smoky rub", RecipeType.SPICE_RUB)
    private val brulee = recipe(4, "Crème brûlée", RecipeType.SIDE)
    private val tofu = recipe(5, "Tofu bake")

    private val chickenThigh = ingredient(50, "Chicken thigh")
    private val broccoli = ingredient(51, "Broccoli")
    private val garlic = ingredient(52, "Garlic")
    private val firmTofu = ingredient(53, "Firm tofu")

    /** In name order, like the repository. */
    private val allSummaries = listOf(beans, brulee, chicken, rub, tofu).map { RecipeSummary(it.id, it.name, it.type) }

    private fun line(id: Long, recipe: Recipe, ingredientId: Long, grams: Double) =
        RecipeIngredient(id, recipe.id, id.toInt(), "line $id", ingredientId, amount = grams, unit = "g")

    /**
     * Chicken (a Main), 250 g chicken thigh a serving: High in iron and protein, ⚠ sodium.
     * Beans (a Side), 100 g broccoli a serving: High in fibre, ⚠ sodium.
     * Tofu (a Main), 200 g tofu a serving (6 g fibre, 4 mg iron, 700 mg calcium, 24 g protein):
     * High in fibre, iron, calcium and protein, so its card shows only fibre and iron.
     * The rub's garlic has no nutrition data and the brûlée has no lines, so neither has badges.
     */
    private fun kitchenFixture(): KitchenState {
        val base = kitchenState(
            suggestions = listOf(
                suggestion(chicken, Bucket.READY),
                suggestion(beans, Bucket.ALMOST),
                suggestion(brulee, Bucket.READY),
                suggestion(tofu, Bucket.READY),
            ),
            others = listOf(rub),
        )
        return base.copy(
            snapshot = base.snapshot.copy(
                ingredients = listOf(chickenThigh, broccoli, garlic, firmTofu),
                recipeIngredients = listOf(
                    line(1, chicken, chickenThigh.id, 500.0),
                    line(2, beans, broccoli.id, 200.0),
                    line(3, rub, garlic.id, 10.0),
                    line(4, tofu, firmTofu.id, 400.0),
                ),
                ingredientNutrition = listOf(
                    IngredientNutrition(chickenThigh.id, proteinG = 25.0, ironMg = 1.2, sodiumMg = 300.0, source = NutritionSource.SEED),
                    IngredientNutrition(broccoli.id, fibreG = 5.0, sodiumMg = 400.0, source = NutritionSource.SEED),
                    IngredientNutrition(
                        firmTofu.id,
                        fibreG = 3.0,
                        ironMg = 2.0,
                        calciumMg = 350.0,
                        proteinG = 12.0,
                        source = NutritionSource.SEED,
                    ),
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

    private fun filter(filters: RecipeFilters) = viewModel.onFiltersChange(filters)

    private fun nutrition(highIn: Set<NutritionBadge> = emptySet(), exclude: Set<NutritionBadge> = emptySet()) =
        RecipeFilters(nutrition = NutritionFilter(highIn, exclude))

    @Test
    fun `the Nutrition field is always on offer and starts unset`() = runLoaded {
        assertTrue(state.filterOptions.offers(FilterField.NUTRITION))
        assertFalse(state.filters.isSet(FilterField.NUTRITION))
        assertEquals(listOf(beans.id, brulee.id, chicken.id, rub.id, tofu.id), ids)
    }

    @Test
    fun `High in picks combine with OR`() = runLoaded {
        filter(nutrition(highIn = setOf(HIGH_FIBRE)))
        assertEquals(listOf(beans.id, tofu.id), ids)

        filter(nutrition(highIn = setOf(HIGH_IRON, HIGH_FIBRE)))
        assertEquals(listOf(beans.id, chicken.id, tofu.id), ids)
    }

    @Test
    fun `a recipe with more badges than its card shows matches on any of them`() = runLoaded {
        // The cards show two badges each; filtering uses them all.
        assertEquals(listOf(HIGH_FIBRE, HIGH_IRON), state.recipes.single { it.id == tofu.id }.badges)
        assertEquals(listOf(HIGH_IRON, HIGH_PROTEIN), state.recipes.single { it.id == chicken.id }.badges)

        // Tofu's third badge.
        filter(nutrition(highIn = setOf(HIGH_CALCIUM)))
        assertEquals(listOf(tofu.id), ids)

        // Chicken's third badge, a caution its card leaves off.
        filter(nutrition(exclude = setOf(CAUTION_SODIUM)))
        assertFalse(chicken.id in ids)
    }

    @Test
    fun `an excluded caution leaves out every recipe that has it`() = runLoaded {
        filter(nutrition(exclude = setOf(CAUTION_SODIUM)))
        assertEquals(listOf(brulee.id, rub.id, tofu.id), ids)

        // Nobody is high in saturated fat.
        filter(nutrition(exclude = setOf(CAUTION_SAT_FAT)))
        assertEquals(5, ids.size)
    }

    @Test
    fun `recipes without nutrition data never match High in and are kept by an exclude`() = runLoaded {
        filter(nutrition(highIn = setOf(HIGH_FIBRE, HIGH_IRON, HIGH_CALCIUM, HIGH_PROTEIN)))
        assertFalse(rub.id in ids || brulee.id in ids)

        filter(nutrition(exclude = setOf(CAUTION_SODIUM, NutritionBadge.CAUTION_SUGARS, CAUTION_SAT_FAT)))
        assertTrue(rub.id in ids && brulee.id in ids)
    }

    @Test
    fun `High in and exclude apply together`() = runLoaded {
        filter(nutrition(highIn = setOf(HIGH_FIBRE, HIGH_PROTEIN), exclude = setOf(CAUTION_SODIUM)))

        assertEquals(listOf(tofu.id), ids)
    }

    @Test
    fun `nutrition combines with the other fields with AND`() = runLoaded {
        filter(nutrition(highIn = setOf(HIGH_FIBRE)).copy(types = setOf(RecipeType.MAIN)))
        assertEquals(listOf(tofu.id), ids)

        filter(nutrition(highIn = setOf(HIGH_PROTEIN)).copy(types = setOf(RecipeType.MAIN)))
        assertEquals(listOf(chicken.id, tofu.id), ids)

        filter(nutrition(highIn = setOf(HIGH_PROTEIN), exclude = setOf(CAUTION_SODIUM)).copy(types = setOf(RecipeType.MAIN)))
        assertEquals(listOf(tofu.id), ids)

        filter(nutrition(highIn = setOf(HIGH_FIBRE)).copy(ingredientIds = linkedSetOf(broccoli.id)))
        assertEquals(listOf(beans.id), ids)

        filter(nutrition(highIn = setOf(HIGH_CALCIUM)).copy(ingredientIds = linkedSetOf(broccoli.id)))
        assertEquals(emptyList<Long>(), ids)
    }

    @Test
    fun `nutrition and the name search apply together`() = runLoaded {
        filter(nutrition(highIn = setOf(HIGH_FIBRE)))
        viewModel.onQueryChange("broccoli")

        assertEquals(listOf(beans.id), ids)
    }

    @Test
    fun `with nutrition set the list waits for the kitchen state`() = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        try {
            filter(nutrition(exclude = setOf(CAUTION_SODIUM)))
            recipes.summaries.emit(allSummaries)
            tags.cuisines.emit(emptyList())

            assertFalse(state.isLoaded)

            kitchen.state.value = kitchenFixture()
            assertTrue(state.isLoaded)
            assertEquals(listOf(brulee.id, rub.id, tofu.id), ids)
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `clearing the field or every filter clears nutrition`() = runLoaded {
        val set = nutrition(highIn = setOf(HIGH_FIBRE), exclude = setOf(CAUTION_SODIUM)).copy(types = setOf(RecipeType.MAIN))
        filter(set)
        assertTrue(state.filters.isActive)

        filter(state.filters.cleared(FilterField.NUTRITION))
        assertEquals(RecipeFilters(types = setOf(RecipeType.MAIN)), state.filters)
        assertEquals(listOf(chicken.id, tofu.id), ids)

        filter(set)
        filter(RecipeFilters())
        assertFalse(state.filters.isActive)
        assertEquals(5, ids.size)
    }

    @Test
    fun `nutrition picks are kept in the saved state`() = runLoaded {
        filter(nutrition(highIn = setOf(HIGH_FIBRE, HIGH_CALCIUM), exclude = setOf(CAUTION_SODIUM)))

        assertArrayEquals(
            arrayOf("HIGH_FIBRE", "HIGH_CALCIUM"),
            savedStateHandle.get<Array<String>>(RecipesViewModel.KEY_NUTRITION_HIGH_IN),
        )
        assertArrayEquals(arrayOf("CAUTION_SODIUM"), savedStateHandle.get<Array<String>>(RecipesViewModel.KEY_NUTRITION_EXCLUDE))
    }

    @Test
    fun `restored nutrition picks apply straight away, dropping unknown and misplaced names`() {
        savedStateHandle = SavedStateHandle(
            mapOf(
                RecipesViewModel.KEY_NUTRITION_HIGH_IN to arrayOf("HIGH_PROTEIN", "HIGH_VITAMIN_C", "CAUTION_SUGARS"),
                RecipesViewModel.KEY_NUTRITION_EXCLUDE to arrayOf("CAUTION_SODIUM", "HIGH_IRON"),
            ),
        )
        runLoaded {
            assertEquals(NutritionFilter(highIn = setOf(HIGH_PROTEIN), exclude = setOf(CAUTION_SODIUM)), state.filters.nutrition)
            assertEquals(listOf(tofu.id), ids)
        }
    }
}
