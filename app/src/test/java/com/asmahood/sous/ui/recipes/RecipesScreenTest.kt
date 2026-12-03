package com.asmahood.sous.ui.recipes

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.data.recipe.RecipeSummary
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
    private var newRecipeTaps = 0
    private var catalogTaps = 0

    private fun show(state: RecipesUiState) {
        composeRule.setContent {
            SousTheme {
                RecipesScreen(
                    state = state,
                    onOpenCatalog = { catalogTaps++ },
                    onNewRecipe = { newRecipeTaps++ },
                    onOpenRecipe = { opened += it },
                )
            }
        }
    }

    private val rows = listOf(
        RecipeSummary(2, "Baked beans", RecipeType.SIDE),
        RecipeSummary(1, "Garlic chicken", RecipeType.MAIN),
        RecipeSummary(3, "Smoky rub", RecipeType.SPICE_RUB),
        RecipeSummary(4, "Teriyaki marinade", RecipeType.MARINADE),
    )

    @Test
    fun `no recipes shows the empty state`() {
        show(RecipesUiState(isLoaded = true))

        composeRule.onNodeWithText(context.getString(R.string.recipes_empty_title)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.recipes_empty_body)).assertIsDisplayed()
    }

    @Test
    fun `the empty state waits for the list to load`() {
        show(RecipesUiState(isLoaded = false))

        composeRule.onNodeWithText(context.getString(R.string.recipes_empty_title)).assertDoesNotExist()
    }

    @Test
    fun `each recipe shows its name and type`() {
        show(RecipesUiState(isLoaded = true, recipes = rows))

        listOf(
            "Baked beans" to R.string.recipe_type_side,
            "Garlic chicken" to R.string.recipe_type_main,
            "Smoky rub" to R.string.recipe_type_spice_rub,
            "Teriyaki marinade" to R.string.recipe_type_marinade,
        ).forEach { (name, type) ->
            composeRule.onNodeWithText(name).assertIsDisplayed()
            composeRule.onNodeWithText(context.getString(type), useUnmergedTree = true).assertIsDisplayed()
        }
        composeRule.onNodeWithText(context.getString(R.string.recipes_empty_title)).assertDoesNotExist()
    }

    @Test
    fun `tapping a recipe opens it`() {
        show(RecipesUiState(isLoaded = true, recipes = rows))

        composeRule.onNodeWithText("Garlic chicken").performClick()

        assertEquals(listOf(1L), opened)
    }

    @Test
    fun `the New recipe button starts a new recipe`() {
        show(RecipesUiState(isLoaded = true))

        // The extended FAB keeps its label out of the merged tree, so click the label itself.
        composeRule.onNodeWithText(context.getString(R.string.action_new_recipe), useUnmergedTree = true).performClick()

        assertEquals(1, newRecipeTaps)
    }

    @Test
    fun `the catalog icon opens the catalog`() {
        show(RecipesUiState(isLoaded = true))

        composeRule.onNodeWithContentDescription(context.getString(R.string.action_open_catalog)).performClick()

        assertEquals(1, catalogTaps)
    }
}
