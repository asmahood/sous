package com.asmahood.sous.ui.bulkadd

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.asmahood.sous.ui.catalog.CategoryFilter
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
// A phone-sized screen, so every row fits and the steppers sit at the end of wide rows.
@Config(qualifiers = "en-w411dp-h891dp")
class BulkAddScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val toggled = mutableListOf<Long>()
    private val increased = mutableListOf<Long>()
    private val decreased = mutableListOf<Long>()
    private val queries = mutableListOf<String>()
    private var staples = 0
    private var reviews = 0
    private var closes = 0

    private val state = BulkAddUiState(
        isLoaded = true,
        categories = listOf(CategoryFilter(1, "Produce"), CategoryFilter(2, "Grains & Baking")),
        content = BulkAddContent.Browse(
            listOf(
                BulkAddSection(
                    1, "Produce", 1,
                    listOf(
                        BulkAddRow(1, "Garlic", listOf("garlic bulb"), BulkAddTick.Amount("2 bulb", canDecrease = true)),
                        BulkAddRow(6, "Lime", emptyList(), null),
                    ),
                ),
                BulkAddSection(
                    2, "Grains & Baking", 2,
                    listOf(
                        BulkAddRow(3, "All-purpose flour", emptyList(), BulkAddTick.Full),
                        BulkAddRow(4, "White rice", emptyList(), BulkAddTick.Amount("100 g", canDecrease = false)),
                    ),
                ),
            ),
        ),
        tickedCount = 3,
    )

    private fun show(state: BulkAddUiState = this.state) {
        composeRule.setContent {
            SousTheme {
                BulkAddScreen(
                    state = state,
                    query = "",
                    actions = BulkAddActions(
                        onClose = { closes++ },
                        onQueryChange = { queries += it },
                        onStarterStaples = { staples++ },
                        onToggle = { toggled += it },
                        onIncrease = { increased += it },
                        onDecrease = { decreased += it },
                        onReview = { reviews++ },
                    ),
                )
            }
        }
    }

    @Test
    fun `shows categories, ticks, levels and amounts`() {
        show()

        composeRule.onNode(hasText("Produce") and isHeading()).assertIsDisplayed()
        composeRule.onNodeWithText("1 ticked").assertIsDisplayed()
        composeRule.onNodeWithText("2 ticked").assertIsDisplayed()
        composeRule.onNodeWithText("Also: garlic bulb").assertIsDisplayed()
        composeRule.onNode(isToggleable() and hasText("Garlic")).assertIsOn()
        composeRule.onNode(isToggleable() and hasText("Lime")).assertIsOff()
        composeRule.onNodeWithText("Full").assertIsDisplayed()
        composeRule.onNodeWithText("2 bulb").assertIsDisplayed()
        composeRule.onNodeWithText("100 g").assertIsDisplayed()
        composeRule.onNodeWithText("Review 3 items").assertIsEnabled()
    }

    @Test
    fun `tapping a row toggles it`() {
        show()

        composeRule.onNodeWithText("Lime").performClick()
        composeRule.onNodeWithText("Garlic").performClick()

        assertEquals(listOf(6L, 1L), toggled)
    }

    @Test
    fun `the stepper changes the amount, and minus stops at one step`() {
        show()

        composeRule.onNodeWithContentDescription("More Garlic").performClick()
        composeRule.onNodeWithContentDescription("Less Garlic").performClick()
        composeRule.onNodeWithContentDescription("Less White rice").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("More White rice").performClick()

        assertEquals(listOf(1L, 4L), increased)
        assertEquals(listOf(1L), decreased)
        assertEquals(emptyList<Long>(), toggled)
    }

    @Test
    fun `starter staples, search and review call back`() {
        show()

        composeRule.onNodeWithText("Starter staples").performClick()
        composeRule.onNodeWithText("Search ingredients or aliases").performTextInput("ri")
        composeRule.onNodeWithText("Review 3 items").performClick()

        assertEquals(1, staples)
        assertEquals(listOf("ri"), queries)
        assertEquals(1, reviews)
    }

    @Test
    fun `review is disabled with nothing ticked`() {
        show(state.copy(tickedCount = 0))

        composeRule.onNodeWithText("Tick what you have").assertIsNotEnabled()
    }

    @Test
    fun `closing with ticks asks first`() {
        show()

        composeRule.onNodeWithContentDescription("Close").performClick()
        composeRule.onNodeWithText("The 3 ticked items will be lost.").assertIsDisplayed()
        composeRule.onNodeWithText("Keep editing").performClick()
        assertEquals(0, closes)

        composeRule.onNodeWithContentDescription("Close").performClick()
        composeRule.onNodeWithText("Discard").performClick()
        assertEquals(1, closes)
    }

    @Test
    fun `closing with nothing ticked closes`() {
        show(state.copy(tickedCount = 0))

        composeRule.onNodeWithContentDescription("Close").performClick()

        assertEquals(1, closes)
    }

    @Test
    fun `search results with no match say so`() {
        show(state.copy(content = BulkAddContent.Results("xyz", emptyList())))

        composeRule.onNodeWithText("No ingredients match “xyz”").assertIsDisplayed()
    }
}
