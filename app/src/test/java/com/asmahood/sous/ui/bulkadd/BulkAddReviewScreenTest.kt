package com.asmahood.sous.ui.bulkadd

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(SousTestRunner::class)
@Config(qualifiers = "en-w411dp-h891dp")
class BulkAddReviewScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val calls = mutableListOf<String>()

    private val garlic = BulkAddReviewRow(
        1, "Garlic", isExact = true, location = Location.PANTRY, amount = "2", unit = "bulb", units = listOf("bulb"), baseUnitName = "bulb",
    )
    private val lime = BulkAddReviewRow(6, "Lime", isExact = true, location = Location.FRIDGE, amount = "6", units = listOf(null))
    private val salt = BulkAddReviewRow(5, "Salt", isExact = false, location = Location.PANTRY, level = Level.LOW)

    private val state = BulkAddReviewUiState(isLoaded = true, rows = listOf(garlic, lime, salt))

    private fun show(state: BulkAddReviewUiState = this.state) {
        composeRule.setContent {
            SousTheme {
                BulkAddReviewScreen(
                    state = state,
                    actions = BulkAddReviewActions(
                        onBack = { calls += "back" },
                        onSaveAll = { calls += "save" },
                        onExpand = { calls += "expand $it" },
                        onRemove = { calls += "remove $it" },
                        onLocationChange = { id, location -> calls += "location $id $location" },
                        onAmountChange = { id, text -> calls += "amount $id $text" },
                        onUnitChange = { id, unit -> calls += "unit $id $unit" },
                        onLevelChange = { id, level -> calls += "level $id $level" },
                        onUseByChange = { id, date -> calls += "useBy $id $date" },
                        onResetUseBy = { calls += "reset $it" },
                    ),
                    today = LocalDate.of(2026, 12, 7),
                )
            }
        }
    }

    @Test
    fun `lists each item with its location and amount or level`() {
        show()

        composeRule.onNode(hasText("Review") and isHeading()).assertIsDisplayed()
        composeRule.onNodeWithText("Pantry · 2 bulbs").assertIsDisplayed()
        composeRule.onNodeWithText("Fridge · 6").assertIsDisplayed()
        composeRule.onNodeWithText("Pantry · Low").assertIsDisplayed()
        composeRule.onNodeWithText("Save all 3 items").assertIsEnabled()
    }

    @Test
    fun `tapping a row expands it, and remove, back and save call back`() {
        show()

        composeRule.onNodeWithText("Garlic").performClick()
        composeRule.onNodeWithContentDescription("Remove Lime").performClick()
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onNodeWithText("Save all 3 items").performClick()

        assertEquals(listOf("expand 1", "remove 6", "back", "save"), calls)
    }

    @Test
    fun `an expanded exact row edits its amount and location`() {
        show(state.copy(rows = listOf(garlic.copy(expanded = true), lime, salt)))

        composeRule.onNode(hasText("Amount") and hasSetTextAction()).performTextReplacement("5")
        composeRule.onNodeWithText("Freezer").performClick()

        assertEquals(listOf("amount 1 5", "location 1 FREEZER"), calls)
    }

    @Test
    fun `an expanded level row edits its level`() {
        show(state.copy(rows = listOf(garlic, lime, salt.copy(expanded = true))))

        composeRule.onNodeWithText("Out").performClick()

        assertEquals(listOf("level 5 OUT"), calls)
    }

    @Test
    fun `a row with a problem says so and Save all is disabled`() {
        val frozen = lime.copy(location = Location.FREEZER, needsUseBy = true)
        val noAmount = garlic.copy(amount = "")
        show(BulkAddReviewUiState(isLoaded = true, rows = listOf(noAmount, frozen)))

        composeRule.onNodeWithText("Amount needed").assertIsDisplayed()
        composeRule.onNodeWithText("Not usually kept in the freezer: needs a use-by date").assertIsDisplayed()
        composeRule.onNodeWithText("Save all 2 items").assertIsNotEnabled()
    }

    @Test
    fun `an expanded row that needs a use-by offers a date`() {
        show(BulkAddReviewUiState(isLoaded = true, rows = listOf(lime.copy(location = Location.FREEZER, needsUseBy = true, expanded = true))))

        composeRule.onNodeWithText("Lime isn’t usually kept in the freezer. Choose another location or set a use-by date.").assertIsDisplayed()
        composeRule.onNodeWithText("Pick a date").assertIsDisplayed()
    }

    @Test
    fun `an expanded row shows its estimated use-by, and a picked one can be reset`() {
        val estimate = LocalDate.of(2026, 12, 14)
        show(BulkAddReviewUiState(isLoaded = true, rows = listOf(lime.copy(estimatedUseBy = estimate, expanded = true))))
        composeRule.onNodeWithText(estimate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))).assertIsDisplayed()
        composeRule.onNodeWithText("Estimated from how long it keeps").assertIsDisplayed()
        composeRule.onNodeWithText("Fridge · 6").assertIsDisplayed()
    }

    @Test
    fun `a picked use-by on a row says Set by you and resets`() {
        val picked = LocalDate.of(2026, 12, 9)
        show(
            BulkAddReviewUiState(
                isLoaded = true,
                rows = listOf(lime.copy(estimatedUseBy = LocalDate.of(2026, 12, 14), useBy = picked, expanded = true)),
            ),
        )
        composeRule.onNodeWithText(picked.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))).assertIsDisplayed()
        composeRule.onNodeWithText("Set by you").assertIsDisplayed()
        composeRule.onNodeWithText("Reset").performClick()

        assertEquals(listOf("reset 6"), calls)
    }

    @Test
    fun `a unit that couldn't be converted says so`() {
        show(
            BulkAddReviewUiState(
                isLoaded = true,
                rows = listOf(garlic.copy(conversionFailed = true, unconvertibleUnit = "cup")),
            ),
        )

        composeRule.onNodeWithText("Can’t convert cup to bulb: pick another unit").assertIsDisplayed()
    }

    @Test
    fun `with nothing left it offers to go back to browse`() {
        show(BulkAddReviewUiState(isLoaded = true))

        composeRule.onNodeWithText("Nothing left to add").assertIsDisplayed()
        composeRule.onNodeWithText("Nothing to save").assertIsNotEnabled()
        composeRule.onNodeWithText("Back to browse").performClick()

        assertEquals(listOf("back"), calls)
    }
}
