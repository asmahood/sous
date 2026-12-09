package com.asmahood.sous.ui.grocery

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class GroceryAddItemScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val events = mutableListOf<String>()

    private val actions = GroceryAddItemActions(
        onClose = { events += "close" },
        onSave = { events += "save" },
        onPick = { events += "pick($it)" },
        onPickText = { events += "text" },
        onAddNewIngredient = { events += "new($it)" },
        onCancelSearch = { events += "cancelSearch" },
    )

    private fun show(state: GroceryAddItemUiState) {
        composeRule.setContent { SousTheme { GroceryAddItemContent(state = state, actions = actions) } }
    }

    /** The clickable rows' texts, top to bottom. */
    private fun options(): List<String> =
        composeRule.onAllNodes(hasClickAction() and (hasText("Add", substring = true) or hasText("Chick", substring = true)), useUnmergedTree = false)
            .fetchSemanticsNodes()
            .sortedBy { it.boundsInRoot.top }
            .map { node -> node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString(" ") { it.text } }

    @Test
    fun `nothing matching offers the text item first, then a new ingredient`() {
        show(GroceryAddItemUiState(query = "paper towels"))
        assertEquals(
            listOf("Add “paper towels” as a text item Not tracked in your kitchen", "Add “paper towels” as a new ingredient"),
            options(),
        )
        composeRule.onNodeWithText("Add “paper towels” as a text item").performClick()
        composeRule.onNodeWithText("Add “paper towels” as a new ingredient").performClick()
        assertEquals(listOf("text", "new(paper towels)"), events)
    }

    @Test
    fun `matches come before the text item`() {
        show(
            GroceryAddItemUiState(
                query = "chick",
                results = listOf(IngredientPickerRow(1, "Chicken thighs", detail = "Meat"), IngredientPickerRow(3, "Chickpeas")),
            ),
        )
        val shown = options()
        assertEquals("Chicken thighs Meat", shown[0])
        assertEquals("Chickpeas", shown[1])
        assertEquals("Add “chick” as a text item Not tracked in your kitchen", shown.last())
        composeRule.onNodeWithText("Chickpeas").performClick()
        assertEquals(listOf("pick(3)"), events)
    }

    @Test
    fun `a text item's details add it`() {
        show(GroceryAddItemUiState(searching = false, picked = GroceryAddPick.Text, text = "Paper towels"))
        composeRule.onNodeWithText("Text item").assertIsDisplayed()
        composeRule.onNodeWithText("Name").assertIsDisplayed()
        composeRule.onNodeWithText("Add").assertIsEnabled().performClick()
        assertEquals(listOf("save"), events)
    }

    @Test
    fun `a bad amount blocks adding`() {
        show(GroceryAddItemUiState(searching = false, picked = GroceryAddPick.Text, text = "Foil", amount = "0"))
        composeRule.onNodeWithText("Add").assertIsNotEnabled()
    }

    @Test
    fun `the user's own item says saving updates it`() {
        val chicken = groceryIngredient(1, "Chicken thighs")
        show(GroceryAddItemUiState(searching = false, picked = GroceryAddPick.Ingredient(chicken, "Meat", listOf("g", "kg"), ownItemId = 7)))
        composeRule.onNodeWithText("Already on your list. Saving updates it.").assertIsDisplayed()
        composeRule.onNodeWithText("Save").assertIsEnabled()
    }

    @Test
    fun `closing with something picked asks first`() {
        show(GroceryAddItemUiState(searching = false, picked = GroceryAddPick.Text, text = "Foil"))
        composeRule.onNodeWithContentDescription("Close").performClick()
        assertEquals(emptyList<String>(), events)
        composeRule.onNodeWithText("Discard").performClick()
        assertEquals(listOf("close"), events)
    }

    @Test
    fun `closing an empty search leaves straight away`() {
        show(GroceryAddItemUiState())
        composeRule.onNodeWithText("Search the catalog, or add anything as a text item.").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Close").performClick()
        assertEquals(listOf("close"), events)
    }
}
