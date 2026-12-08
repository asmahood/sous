package com.asmahood.sous.ui.recipes

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Recipes tab's ingredient search (#12): its chip, its sheet, and the screen opened pre-filled. */
@Config(qualifiers = "en-w411dp-h891dp")
@RunWith(RobolectricTestRunner::class)
class RecipesIngredientSearchScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val filterChanges = mutableListOf<RecipeFilters>()
    private val ingredientQueries = mutableListOf<String>()
    private var backTaps = 0

    private val broccoli = 50L
    private val garlic = 51L
    private val names = mapOf(broccoli to "Broccoli", garlic to "Garlic")

    private val rows = listOf(
        RecipeRow(2, "Broccoli and beans", RecipeType.SIDE, bucket = Bucket.ALMOST),
        RecipeRow(1, "Garlic chicken", RecipeType.MAIN, bucket = Bucket.READY),
    )

    private fun state(ingredientIds: Set<Long> = emptySet(), rows: List<RecipeRow> = this.rows) = RecipesUiState(
        isLoaded = true,
        hasRecipes = true,
        recipes = rows,
        filters = RecipeFilters(ingredientIds = ingredientIds),
        filterOptions = RecipeFilterOptions(ingredientNames = names.filterKeys { it in ingredientIds }),
    )

    private fun show(
        state: RecipesUiState,
        search: IngredientSearchState = IngredientSearchState(),
        onBack: (() -> Unit)? = null,
    ) {
        composeRule.setContent {
            SousTheme {
                RecipesScreen(
                    state = state,
                    onQueryChange = {},
                    onSortChange = {},
                    onFiltersChange = { filterChanges += it },
                    onOpenCatalog = {},
                    onNewRecipe = {},
                    onOpenRecipe = {},
                    ingredientSearch = search,
                    onIngredientQueryChange = { ingredientQueries += it },
                    onBack = onBack,
                )
            }
        }
    }

    private fun text(id: Int) = context.getString(id)
    private fun chip() = composeRule.onNodeWithTag(filterChipTag(FilterField.INGREDIENT))
    private fun openSheet() = chip().performScrollTo().performClick()

    @Test
    fun `the ingredient chip comes first and is named for the field when unset`() {
        show(state())

        chip().assertTextContains(text(R.string.recipes_filter_ingredient)).assertIsNotSelected()
        val ingredientLeft = chip().fetchSemanticsNode().boundsInRoot.left
        val typeLeft = composeRule.onNodeWithTag(filterChipTag(FilterField.TYPE)).fetchSemanticsNode().boundsInRoot.left
        assertTrue(ingredientLeft < typeLeft)
    }

    @Test
    fun `the chip shows the picks`() {
        show(state(linkedSetOf(garlic, broccoli)))

        chip().assertTextContains("Garlic +1").assertIsSelected()
    }

    @Test
    fun `the sheet says optional ingredients count and searches as you type`() {
        show(state())
        openSheet()

        composeRule.onNodeWithText(text(R.string.recipes_ingredient_help)).assertIsDisplayed()
        composeRule.onNodeWithTag(INGREDIENT_SEARCH_TAG).performTextInput("gar")

        assertEquals(listOf("gar"), ingredientQueries)
    }

    @Test
    fun `matches say how many recipes use them, and picking one adds it and clears the search`() {
        show(
            state(setOf(broccoli)),
            IngredientSearchState("ga", listOf(IngredientMatch(garlic, "Garlic", 3), IngredientMatch(52, "Galangal", 0))),
        )
        openSheet()

        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.recipes_ingredient_usage, 3, 3)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.recipes_ingredient_unused)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.picker_add_as_new, "ga")).assertDoesNotExist()
        composeRule.onNodeWithText("Garlic").performClick()

        assertEquals(listOf(RecipeFilters(ingredientIds = setOf(broccoli, garlic))), filterChanges)
        assertEquals("", ingredientQueries.last())
    }

    @Test
    fun `a picked match shows as selected and tapping it unpicks it`() {
        show(state(setOf(garlic)), IngredientSearchState("gar", listOf(IngredientMatch(garlic, "Garlic", 3))))
        openSheet()

        // The picked chip and the match both read "Garlic"; the match is the row with the count.
        composeRule.onNode(hasText(context.resources.getQuantityString(R.plurals.recipes_ingredient_usage, 3, 3)) and isSelected())
            .performClick()

        assertEquals(listOf(RecipeFilters()), filterChanges)
    }

    @Test
    fun `a pick's remove button unpicks it`() {
        show(state(linkedSetOf(broccoli, garlic)))
        openSheet()

        composeRule.onNodeWithContentDescription(context.getString(R.string.recipes_ingredient_remove, "Broccoli")).performClick()

        assertEquals(listOf(RecipeFilters(ingredientIds = setOf(garlic))), filterChanges)
    }

    @Test
    fun `a search with no match says so`() {
        show(state(), IngredientSearchState("xyz"))
        openSheet()

        composeRule.onNodeWithText(context.getString(R.string.recipes_ingredient_no_results, "xyz")).assertIsDisplayed()
    }

    @Test
    fun `no match names the ingredients`() {
        show(state(linkedSetOf(broccoli, garlic), rows = emptyList()))

        composeRule.onNodeWithText(context.getString(R.string.recipes_no_ingredient_match, "Broccoli and Garlic")).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.action_clear_filters)).performClick()

        assertEquals(listOf(RecipeFilters()), filterChanges)
    }

    @Test
    fun `no match with another filter set doesn't blame the ingredients`() {
        show(state(setOf(garlic), rows = emptyList()).let { it.copy(filters = it.filters.copy(types = setOf(RecipeType.SIDE))) })

        composeRule.onNodeWithText(text(R.string.recipes_no_filter_match)).assertIsDisplayed()
    }

    @Test
    fun `results keep their bucket badges`() {
        show(state(setOf(garlic)))

        composeRule.onNodeWithText(text(R.string.recipes_badge_ready)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.recipes_badge_almost)).assertIsDisplayed()
    }

    @Test
    fun `opened over another screen it has a back arrow`() {
        show(state(setOf(garlic)), onBack = { backTaps++ })

        composeRule.onNodeWithContentDescription(text(R.string.action_back)).performClick()

        assertEquals(1, backTaps)
    }

    @Test
    fun `as a tab it has no back arrow`() {
        show(state())

        composeRule.onNodeWithContentDescription(text(R.string.action_back)).assertDoesNotExist()
    }
}
