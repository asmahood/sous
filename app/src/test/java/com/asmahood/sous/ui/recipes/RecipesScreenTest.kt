package com.asmahood.sous.ui.recipes

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RecipesScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val opened = mutableListOf<Long>()
    private val queries = mutableListOf<String>()
    private var newRecipeTaps = 0
    private var catalogTaps = 0

    private fun show(state: RecipesUiState) {
        composeRule.setContent {
            SousTheme {
                RecipesScreen(
                    state = state,
                    onQueryChange = { queries += it },
                    onOpenCatalog = { catalogTaps++ },
                    onNewRecipe = { newRecipeTaps++ },
                    onOpenRecipe = { opened += it },
                )
            }
        }
    }

    private fun library(rows: List<RecipeRow>, query: String = "") =
        RecipesUiState(isLoaded = true, query = query, hasRecipes = true, recipes = rows)

    private val rows = listOf(
        RecipeRow(2, "Baked beans", RecipeType.SIDE, totalMinutes = 40, bucket = Bucket.ALMOST),
        RecipeRow(
            1,
            "Garlic chicken",
            RecipeType.MAIN,
            cuisines = listOf("Italian", "Mexican"),
            totalMinutes = 75,
            bucket = Bucket.READY,
            latestRating = Rating.UP,
        ),
        RecipeRow(3, "Smoky rub", RecipeType.SPICE_RUB, bucket = Bucket.NEEDS_SHOPPING),
        RecipeRow(4, "Teriyaki marinade", RecipeType.MARINADE),
    )

    private fun text(id: Int) = context.getString(id)

    @Test
    fun `no recipes shows the empty state without a search box`() {
        show(RecipesUiState(isLoaded = true))

        composeRule.onNodeWithText(text(R.string.recipes_empty_title)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.recipes_empty_body)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.recipes_search_hint)).assertDoesNotExist()
    }

    @Test
    fun `the empty state's button adds the first recipe`() {
        show(RecipesUiState(isLoaded = true))

        composeRule.onNodeWithText(text(R.string.recipes_add_first)).performClick()

        assertEquals(1, newRecipeTaps)
    }

    @Test
    fun `the empty state waits for the list to load`() {
        show(RecipesUiState(isLoaded = false))

        composeRule.onNodeWithText(text(R.string.recipes_empty_title)).assertDoesNotExist()
    }

    @Test
    fun `each card shows its name, type, cuisines and total time`() {
        show(library(rows))

        composeRule.onNodeWithText("Garlic chicken").assertIsDisplayed()
        composeRule.onNodeWithText("Main · Italian, Mexican · 1 h 15 min", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Side · 40 min", useUnmergedTree = true).assertIsDisplayed()
        // The lower cards may sit below the test screen's fold (and the lazy list skips the last).
        composeRule.onNodeWithText(text(R.string.recipe_type_spice_rub), useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(text(R.string.recipes_empty_title)).assertDoesNotExist()
    }

    @Test
    fun `each card shows its bucket badge`() {
        show(library(rows))

        listOf(R.string.recipes_badge_ready, R.string.recipes_badge_almost, R.string.recipes_badge_needs_shopping).forEach {
            composeRule.onNodeWithText(text(it), useUnmergedTree = true).assertExists()
        }
    }

    @Test
    fun `no badge until the recipe is matched`() {
        show(library(listOf(RecipeRow(4, "Teriyaki marinade", RecipeType.MARINADE))))

        listOf(R.string.recipes_badge_ready, R.string.recipes_badge_almost, R.string.recipes_badge_needs_shopping).forEach {
            composeRule.onNodeWithText(text(it), useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test
    fun `the latest rating shows only when there is one`() {
        show(library(rows))

        composeRule.onNodeWithText(text(R.string.rating_up), useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.rating_meh), useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.rating_down), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `tapping a card opens the recipe`() {
        show(library(rows))

        composeRule.onNodeWithText("Garlic chicken", useUnmergedTree = true).performClick()

        assertEquals(listOf(1L), opened)
    }

    @Test
    fun `typing in the search box searches`() {
        show(library(rows))

        composeRule.onNodeWithText(text(R.string.recipes_search_hint)).performTextInput("chick")

        assertEquals(listOf("chick"), queries)
    }

    @Test
    fun `the clear button clears the search`() {
        show(library(rows.take(1), query = "beans"))

        composeRule.onNodeWithContentDescription(text(R.string.action_clear_search)).performClick()

        assertEquals(listOf(""), queries)
    }

    @Test
    fun `no match says so and offers to clear the search`() {
        show(library(emptyList(), query = "lasagne "))

        composeRule.onNodeWithText(context.getString(R.string.recipes_no_match, "lasagne")).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.action_clear_search)).performClick()

        assertEquals(listOf(""), queries)
        composeRule.onNodeWithText(text(R.string.recipes_empty_title)).assertDoesNotExist()
    }

    @Test
    fun `the New recipe button starts a new recipe`() {
        show(library(rows))

        // The extended FAB keeps its label out of the merged tree, so click the label itself.
        composeRule.onNodeWithText(text(R.string.action_new_recipe), useUnmergedTree = true).performClick()

        assertEquals(1, newRecipeTaps)
    }

    @Test
    fun `the catalog icon opens the catalog`() {
        show(RecipesUiState(isLoaded = true))

        composeRule.onNodeWithContentDescription(text(R.string.action_open_catalog)).performClick()

        assertEquals(1, catalogTaps)
    }
}
