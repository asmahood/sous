package com.asmahood.sous.ui.recipes

import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.MainDispatcherRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class RecipesViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeRecipeRepository()
    private lateinit var viewModel: RecipesViewModel

    @Before
    fun setUp() {
        viewModel = RecipesViewModel(repository)
    }

    /** Runs [block] with the state flow subscribed. */
    private fun runWithState(block: suspend CoroutineScope.() -> Unit) = runTest {
        val collector = launch(mainDispatcherRule.dispatcher) { viewModel.uiState.collect {} }
        block()
        collector.cancel()
    }

    private val state get() = viewModel.uiState.value

    @Test
    fun `not loaded until the repository emits`() = runWithState {
        assertFalse(state.isLoaded)
        assertEquals(emptyList<RecipeSummary>(), state.recipes)
    }

    @Test
    fun `no recipes is loaded and empty`() = runWithState {
        repository.summaries.emit(emptyList())

        assertTrue(state.isLoaded)
        assertEquals(emptyList<RecipeSummary>(), state.recipes)
    }

    @Test
    fun `recipes become rows in the repository's order`() = runWithState {
        repository.summaries.emit(
            listOf(
                RecipeSummary(2, "Baked beans", RecipeType.SIDE),
                RecipeSummary(1, "Garlic chicken", RecipeType.MAIN),
            ),
        )

        assertTrue(state.isLoaded)
        assertEquals(
            listOf(
                RecipeSummary(2, "Baked beans", RecipeType.SIDE),
                RecipeSummary(1, "Garlic chicken", RecipeType.MAIN),
            ),
            state.recipes,
        )
    }

    @Test
    fun `the rows follow later changes`() = runWithState {
        repository.summaries.emit(listOf(RecipeSummary(1, "Garlic chicken", RecipeType.MAIN)))
        repository.summaries.emit(
            listOf(
                RecipeSummary(1, "Garlic chicken", RecipeType.MAIN),
                RecipeSummary(3, "Smoky rub", RecipeType.SPICE_RUB),
            ),
        )

        assertEquals(listOf(1L, 3L), state.recipes.map { it.id })
    }
}
