package com.asmahood.sous.ui.catalog

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.ui.theme.SousTheme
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

    private fun show(content: CatalogContent, selectedCategoryId: Long? = null) {
        val state = CatalogUiState(
            isLoaded = true,
            categories = listOf(produce),
            selectedCategoryId = selectedCategoryId,
            content = content,
        )
        composeRule.setContent {
            SousTheme { CatalogScreen(state, "", {}, {}, {}, {}, {}) }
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
}
