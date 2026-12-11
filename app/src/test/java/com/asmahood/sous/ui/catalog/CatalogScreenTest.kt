package com.asmahood.sous.ui.catalog

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CatalogScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val produce = CategoryFilter(1, "Produce")

    private val addedNames = mutableListOf<String>()

    private var noNutritionToggles = 0

    private fun show(content: CatalogContent, selectedCategoryId: Long? = null, noNutritionOnly: Boolean = false) {
        val state = CatalogUiState(
            isLoaded = true,
            categories = listOf(produce),
            selectedCategoryId = selectedCategoryId,
            noNutritionOnly = noNutritionOnly,
            content = content,
        )
        composeRule.setContent {
            SousTheme {
                CatalogScreen(
                    state = state,
                    query = "",
                    onQueryChange = {},
                    onCategorySelected = {},
                    onNoNutritionFilterToggled = { noNutritionToggles++ },
                    onBack = {},
                    onOpenIngredient = {},
                    onNewIngredient = {},
                    onAddNewIngredient = { addedNames += it },
                )
            }
        }
    }

    @Test
    fun `an empty catalog with All selected says the catalog is empty`() {
        show(CatalogContent.Browse(emptyList()))

        composeRule.onNodeWithText(context.getString(R.string.catalog_empty)).assertIsDisplayed()
    }

    @Test
    fun `an empty category says the category has no ingredients`() {
        show(CatalogContent.Browse(emptyList()), selectedCategoryId = produce.id)

        composeRule.onNodeWithText(context.getString(R.string.catalog_empty_category)).assertIsDisplayed()
    }

    @Test
    fun `no search results names the query`() {
        show(CatalogContent.Results("xyz", emptyList()))

        composeRule.onNodeWithText(context.getString(R.string.catalog_no_results, "xyz")).assertIsDisplayed()
    }

    @Test
    fun `no search results under a filter names the category too`() {
        show(CatalogContent.Results("xyz", emptyList()), selectedCategoryId = produce.id)

        composeRule.onNodeWithText(context.getString(R.string.catalog_no_results_in_category, "xyz", "Produce"))
            .assertIsDisplayed()
    }

    @Test
    fun `no search results offers adding the text as a new ingredient`() {
        show(CatalogContent.Results("dragon fruit", emptyList()))

        composeRule.onNodeWithText(context.getString(R.string.picker_add_as_new, "dragon fruit")).performClick()

        assertEquals(listOf("dragon fruit"), addedNames)
    }

    @Test
    fun `partial matches list the add-as-new row after them`() {
        val row = CatalogRow(1, "Thai basil", emptyList(), TrackingMode.EXACT, BaseUnit.GRAM, null, SourceBadge.ADDED_BY_YOU)
        show(CatalogContent.Results("basil", listOf(row), offerNewIngredient = true))

        composeRule.onNodeWithText("Thai basil").assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.picker_add_as_new, "basil")).assertIsDisplayed()
    }

    @Test
    fun `an exact match has no add-as-new row`() {
        val row = CatalogRow(1, "Basil", emptyList(), TrackingMode.EXACT, BaseUnit.GRAM, null, SourceBadge.ADDED_BY_YOU)
        show(CatalogContent.Results("basil", listOf(row), offerNewIngredient = false))

        composeRule.onNodeWithText(context.getString(R.string.picker_add_as_new, "basil")).assertDoesNotExist()
    }

    @Test
    fun `tapping the No nutrition data chip toggles the filter`() {
        show(CatalogContent.Browse(emptyList()))

        composeRule.onNodeWithText(context.getString(R.string.catalog_filter_no_nutrition)).performClick()

        assertEquals(1, noNutritionToggles)
    }

    @Test
    fun `the No nutrition data filter with nothing left says every ingredient has nutrition`() {
        show(CatalogContent.Browse(emptyList()), noNutritionOnly = true)

        composeRule.onNodeWithText(context.getString(R.string.catalog_empty_no_nutrition)).assertIsDisplayed()
    }

    @Test
    fun `the No nutrition data filter on a category with nothing left says so for the category`() {
        show(CatalogContent.Browse(emptyList()), selectedCategoryId = produce.id, noNutritionOnly = true)

        composeRule.onNodeWithText(context.getString(R.string.catalog_empty_category_no_nutrition)).assertIsDisplayed()
    }

    @Test
    fun `no search results under the No nutrition data filter mention it`() {
        show(CatalogContent.Results("xyz", emptyList()), noNutritionOnly = true)

        composeRule.onNodeWithText(context.getString(R.string.catalog_no_results_no_nutrition, "xyz")).assertIsDisplayed()
    }

    @Test
    fun `no search results under both filters name the category and the nutrition filter`() {
        show(CatalogContent.Results("xyz", emptyList()), selectedCategoryId = produce.id, noNutritionOnly = true)

        composeRule.onNodeWithText(
            context.getString(R.string.catalog_no_results_in_category_no_nutrition, "xyz", "Produce"),
        ).assertIsDisplayed()
    }
}
