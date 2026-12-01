package com.asmahood.sous.ui.navigation

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SousNavHostTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(@StringRes id: Int) = context.getString(id)

    private fun tab(tab: TopLevelTab): SemanticsMatcher = hasText(string(tab.label)) and isSelectable()

    private fun title(@StringRes id: Int): SemanticsMatcher = hasText(string(id)) and isHeading()

    private lateinit var navController: NavHostController

    @Before
    fun setUp() {
        composeRule.setContent {
            navController = rememberNavController()
            SousTheme { SousNavHost(navController = navController) }
        }
    }

    @Test
    fun `starts on Today`() {
        composeRule.onNode(title(R.string.tab_today)).assertIsDisplayed()
        composeRule.onNode(tab(TopLevelTab.TODAY)).assertIsSelected()
    }

    @Test
    fun `switching tabs shows each placeholder`() {
        TopLevelTab.entries.forEach { tab ->
            composeRule.onNode(tab(tab)).performClick()

            composeRule.onNode(title(tab.label)).assertIsDisplayed()
            composeRule.onNode(tab(tab)).assertIsSelected()
        }
    }

    @Test
    fun `catalog opens from recipes without the bottom bar and back returns to recipes`() {
        composeRule.onNode(tab(TopLevelTab.RECIPES)).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.action_open_catalog)).performClick()

        composeRule.onNode(title(R.string.title_catalog)).assertIsDisplayed()
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()

        composeRule.onNode(title(R.string.tab_recipes)).assertIsDisplayed()
        composeRule.onNode(tab(TopLevelTab.RECIPES)).assertIsSelected()
    }

    @Test
    fun `each tab keeps its own back stack`() {
        composeRule.onNode(tab(TopLevelTab.RECIPES)).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.action_open_catalog)).performClick()

        // The bar is hidden on Catalog, so switch tabs the way the bar would.
        composeRule.runOnUiThread { navController.navigateToTab(TopLevelTab.KITCHEN) }
        composeRule.onNode(title(R.string.tab_kitchen)).assertIsDisplayed()

        composeRule.onNode(tab(TopLevelTab.RECIPES)).performClick()
        composeRule.onNode(title(R.string.title_catalog)).assertIsDisplayed()
    }

    @Test
    fun `double tapping back on catalog returns to recipes, not today`() {
        composeRule.onNode(tab(TopLevelTab.RECIPES)).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.action_open_catalog)).performClick()

        // Two taps before Catalog leaves the screen, i.e. during its exit transition.
        val onBack = composeRule.onNodeWithContentDescription(string(R.string.action_back))
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        composeRule.runOnUiThread {
            onBack()
            onBack()
        }

        composeRule.onNode(title(R.string.tab_recipes)).assertIsDisplayed()
    }
}
