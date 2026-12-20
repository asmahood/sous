package com.asmahood.sous.ui.recipes

import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity
import com.asmahood.sous.data.db.mapper.toEntity
import com.asmahood.sous.data.grocery.FakeGroceryAdds
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.kitchen.KitchenFixture.Line
import com.asmahood.sous.data.note.OfflineCookNoteRepository
import com.asmahood.sous.data.plan.OfflinePlanRepository
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.recipe.recipeRepository
import com.asmahood.sous.data.tag.OfflineTagRepository
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.engine.nutrition.UncountedReason
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.nutrition.NutrientRow
import com.asmahood.sous.ui.nutrition.NutritionView
import com.asmahood.sous.ui.nutrition.UncountedView
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
 * The recipe view's Nutrition section (#66 AC1-AC5, AC7), over a real database and the real
 * kitchen state. The view model, Room and the kitchen repository share one test scheduler, so waits
 * suspend on virtual time (docs/TESTING.md rule 5); runTest's timeout is the backstop.
 *
 * Garlic chicken serves 2: 500 g chicken, 2 cloves garlic (no nutrition data) and salt to taste.
 */
@RunWith(SousTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class RecipeDetailNutritionTest {

    @get:Rule
    val main = MainDispatcherRule(StandardTestDispatcher())

    private val f = KitchenFixture(testDispatcher = main.dispatcher)
    private val tags = OfflineTagRepository(f.db)
    private val recipes: RecipeRepository = recipeRepository(f.db, f.clock)
    private val plans by lazy { OfflinePlanRepository(f.db, f.clock, f.settings, f.repository) }

    @Before
    fun setUp() = runTest(main.dispatcher) {
        f.seed()
        f.awaitState()
    }

    @After
    fun tearDown() = f.close()

    private fun viewModel(recipeId: Long = f.garlicChicken) = RecipeDetailViewModel(
        SavedStateHandle(mapOf("recipeId" to recipeId)), recipes, f.repository, tags, FakeGroceryAdds(), plans,
        OfflineCookNoteRepository(f.db, f.clock), com.asmahood.sous.ui.ingredient.FakeSubstitutionRepository(), aiSubstitutes(),
    )

    /**
     * Runs [block] while the state is collected, as the screen would. The collector lives in
     * [TestScope.backgroundScope], so wait by suspending (`awaitNutrition`, `first {}`).
     */
    private suspend fun TestScope.withState(vm: RecipeDetailViewModel, block: suspend () -> Unit) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        block()
    }

    private suspend fun RecipeDetailViewModel.awaitNutrition(predicate: (NutritionView) -> Boolean = { true }): NutritionView =
        uiState.first { state -> (state as? RecipeDetailUiState.Loaded)?.recipe?.nutrition?.let(predicate) == true }
            .let { (it as RecipeDetailUiState.Loaded).recipe.nutrition!! }

    /** Links the chicken to [proteinG] protein and [sodiumMg] sodium per 100 g. */
    private suspend fun linkChicken(proteinG: Double = 25.0, sodiumMg: Double = 100.0) {
        f.db.ingredientNutritionDao().upsert(
            IngredientNutrition(f.inventory.chicken, proteinG = proteinG, sodiumMg = sodiumMg, source = NutritionSource.SEED).toEntity(),
        )
    }

    private fun NutritionView.row(nutrient: Nutrient): NutrientRow = rows.single { it.nutrient == nutrient }

    @Test
    fun `with nothing counted, no rows or badges, just the lines not counted and why`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            val nutrition = vm.awaitNutrition()
            assertFalse(nutrition.hasData)
            assertTrue(nutrition.rows.isEmpty())
            assertTrue(nutrition.badges.isEmpty())
            assertEquals(
                listOf(
                    UncountedView("Chicken thigh", UncountedReason.NO_NUTRITION),
                    UncountedView("Garlic", UncountedReason.NO_NUTRITION),
                    UncountedView("Salt", UncountedReason.TO_TASTE),
                ),
                nutrition.uncounted,
            )
            assertTrue(nutrition.saltToTaste)
        }
    }

    @Test
    fun `shows the 12 nutrients per serving with percent DV, not reported ones as absent, and the badges`() = runTest(main.dispatcher) {
        linkChicken(proteinG = 25.0, sodiumMg = 300.0)
        val vm = viewModel()
        withState(vm) {
            val nutrition = vm.awaitNutrition { it.hasData }
            assertEquals(Nutrient.entries.toSet(), nutrition.rows.map { it.nutrient }.toSet())
            assertEquals(12, nutrition.rows.size)
            // 500 g over 2 servings: 250 g of chicken each.
            assertEquals(NutrientRow(Nutrient.PROTEIN, 62.5, null), nutrition.row(Nutrient.PROTEIN))
            // 750 mg is 33% of 2,300 mg; a Main's caution starts at 30%.
            assertEquals(NutrientRow(Nutrient.SODIUM, 750.0, 33), nutrition.row(Nutrient.SODIUM))
            assertEquals(NutrientRow(Nutrient.FAT, null, null), nutrition.row(Nutrient.FAT))
            assertEquals(listOf(NutritionBadge.HIGH_PROTEIN, NutritionBadge.CAUTION_SODIUM), nutrition.badges)
            // Garlic has no data and salt is to taste: Incomplete.
            assertEquals(
                listOf(UncountedView("Garlic", UncountedReason.NO_NUTRITION), UncountedView("Salt", UncountedReason.TO_TASTE)),
                nutrition.uncounted,
            )
            assertTrue(nutrition.saltToTaste)
            assertNull(nutrition.seasoningName)
        }
    }

    @Test
    fun `changing the portions keeps nutrition per serving`() = runTest(main.dispatcher) {
        linkChicken()
        val vm = viewModel()
        withState(vm) {
            val before = vm.awaitNutrition { it.hasData }
            vm.onPortionsChange(6)
            vm.uiState.first { (it as? RecipeDetailUiState.Loaded)?.recipe?.portions == 6 }
            assertEquals(before, vm.awaitNutrition())
            assertEquals(62.5, before.row(Nutrient.PROTEIN).amount!!, 1e-9)
        }
    }

    @Test
    fun `editing an ingredient's nutrition link updates the values`() = runTest(main.dispatcher) {
        linkChicken(proteinG = 25.0)
        val vm = viewModel()
        withState(vm) {
            vm.awaitNutrition { it.hasData && it.row(Nutrient.PROTEIN).amount == 62.5 }
            linkChicken(proteinG = 20.0)
            val updated = vm.awaitNutrition { it.hasData && it.row(Nutrient.PROTEIN).amount == 50.0 }
            assertEquals(50.0, updated.row(Nutrient.PROTEIN).amount!!, 1e-9)

            f.db.ingredientNutritionDao().delete(
                IngredientNutrition(f.inventory.chicken, source = NutritionSource.SEED).toEntity(),
            )
            assertFalse(vm.awaitNutrition { !it.hasData }.hasData)
        }
    }

    @Test
    fun `optional lines are listed apart and don't make it incomplete`() = runTest(main.dispatcher) {
        val id = run {
            linkChicken()
            val id = f.recipe("Plain chicken", RecipeType.MAIN)
            f.lines(id, Line(f.inventory.chicken, 200.0, "g"))
            f.db.recipeDao().insertIngredients(
                listOf(
                    RecipeIngredientEntity(
                        recipeId = id, position = 1, originalText = "garlic", ingredientId = f.inventory.garlic,
                        amount = 1.0, unit = "clove", prepNote = null, optional = true,
                    ),
                ),
            )
            f.awaitState { it.snapshot.recipe(id) != null }
            id
        }
        val vm = viewModel(id)
        withState(vm) {
            val nutrition = vm.awaitNutrition { it.hasData && it.optional.isNotEmpty() }
            assertEquals(listOf("Garlic"), nutrition.optional)
            assertTrue(nutrition.uncounted.isEmpty())
            assertFalse(nutrition.saltToTaste)
        }
    }

    @Test
    fun `a chosen rub adds its values and lines, and is named`() = runTest(main.dispatcher) {
        val rub = run {
            linkChicken(proteinG = 25.0)
            val base = f.db.planDao().getRecipes(listOf(f.garlicChicken)).single()
            f.db.recipeDao().update(base.copy(seasoning = Seasoning.RUBBED))
            // A rub of 100 g of chicken over its 2 servings: 12.5 g protein each, and oil to taste.
            val rub = f.recipe("Test rub", RecipeType.SPICE_RUB)
            f.lines(rub, Line(f.inventory.chicken, 100.0, "g"), Line(f.inventory.oil, null))
            f.awaitState { it.snapshot.recipe(rub) != null && it.snapshot.recipe(f.garlicChicken)?.seasoning == Seasoning.RUBBED }
            rub
        }
        val vm = viewModel()
        withState(vm) {
            vm.onChooseSeasoning(rub)
            val nutrition = vm.awaitNutrition { it.seasoningName == "Test rub" }
            assertEquals(75.0, nutrition.row(Nutrient.PROTEIN).amount!!, 1e-9)
            assertEquals(
                listOf("Garlic", "Salt", "Olive oil"),
                nutrition.uncounted.map { it.name },
            )

            vm.onChooseSeasoning(null)
            val alone = vm.awaitNutrition { it.seasoningName == null }
            assertEquals(62.5, alone.row(Nutrient.PROTEIN).amount!!, 1e-9)
        }
    }
}
