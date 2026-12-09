package com.asmahood.sous.ui.grocery

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class GroceryCategoryOrderScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun show(rows: List<String>, isDefault: Boolean = true) {
        composeRule.setContent {
            SousTheme {
                GroceryCategoryOrderContent(
                    state = CategoryOrderUiState(
                        isLoaded = true,
                        rows = rows.mapIndexed { i, name -> CategoryOrderRow(i + 1L, name) },
                        isDefault = isDefault,
                    ),
                    onBack = { calls += "back" },
                    onDragMove = { id, step -> calls += "drag($id,$step)" },
                    onDragEnd = { calls += "drop" },
                    onMoveUp = { calls += "up($it)" },
                    onMoveDown = { calls += "down($it)" },
                    onReset = { calls += "reset" },
                )
            }
        }
    }

    private fun SemanticsNodeInteraction.actionLabels(): List<String?> =
        fetchSemanticsNode().config.getOrElse(SemanticsActions.CustomActions) { emptyList() }.map { it.label }

    private fun SemanticsNodeInteraction.performCustomAction(label: String) {
        val action = fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == label }
        composeRule.runOnUiThread { action.action() }
    }

    @Test
    fun `lists the categories in order with move actions for TalkBack`() {
        show(listOf("Produce", "Meat", "Other"))
        composeRule.onNodeWithText("Reorder categories").assertIsDisplayed()
        val tops = listOf("Produce", "Meat", "Other").map {
            composeRule.onNodeWithText(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        }
        assertEquals(tops.sorted(), tops)
        assertEquals(listOf("Move down"), composeRule.onNodeWithText("Produce").actionLabels())
        assertEquals(listOf("Move up", "Move down"), composeRule.onNodeWithText("Meat").actionLabels())
        assertEquals(listOf("Move up"), composeRule.onNodeWithText("Other").actionLabels())
    }

    @Test
    fun `move actions call the view model`() {
        show(listOf("Produce", "Meat", "Other"))
        composeRule.onNodeWithText("Meat").performCustomAction("Move up")
        composeRule.onNodeWithText("Meat").performCustomAction("Move down")
        assertEquals(listOf("up(2)", "down(2)"), calls)
    }

    @Test
    fun `reset is off at the default order`() {
        show(listOf("Produce", "Meat"))
        composeRule.onNodeWithContentDescription("More options").performClick()
        composeRule.onNodeWithText("Reset to default").assertIsNotEnabled()
    }

    @Test
    fun `reset and back`() {
        show(listOf("Meat", "Produce"), isDefault = false)
        composeRule.onNodeWithContentDescription("More options").performClick()
        composeRule.onNodeWithText("Reset to default").assertIsEnabled().performClick()
        composeRule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("reset", "back"), calls)
    }

    @Test
    fun `dragging a handle past the next row moves it down, then drops`() {
        show(listOf("Produce", "Meat", "Other"))
        val row = composeRule.onNodeWithText("Produce")
        val height = row.fetchSemanticsNode().size.height.toFloat()
        row.performTouchInput {
            val handle = centerRight.copy(x = right - 24.dp.toPx())
            down(handle)
            moveBy(Offset(0f, height * 0.25f))
            moveBy(Offset(0f, height * 0.6f))
            up()
        }
        composeRule.waitForIdle()
        assertEquals(listOf("drag(1,1)", "drop"), calls)
    }

    @Test
    fun `dragging the name does nothing`() {
        show(listOf("Produce", "Meat", "Other"))
        val row = composeRule.onNodeWithText("Produce")
        val height = row.fetchSemanticsNode().size.height.toFloat()
        row.performTouchInput {
            down(centerLeft.copy(x = left + 24.dp.toPx()))
            moveBy(Offset(0f, height))
            up()
        }
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), calls)
    }
}
