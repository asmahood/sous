package com.asmahood.sous.ui.ingredient

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class IngredientPickerTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun addAsNew(text: String) = context.getString(R.string.picker_add_as_new, text)

    private val picked = mutableListOf<Long>()
    private val addedNames = mutableListOf<String>()

    private fun show(query: String, results: List<IngredientPickerRow>) {
        composeRule.setContent {
            SousTheme {
                IngredientPickerResults(query, results, onPick = { picked += it }, onAddNew = { addedNames += it })
            }
        }
    }

    @Test
    fun `new ingredient is offered unless a match has the same name or alias`() {
        assertTrue(offersNewIngredient("dragon fruit", emptyList()))
        assertTrue(offersNewIngredient("basil", listOf("Thai basil")))
        assertFalse(offersNewIngredient("Tomatoes", listOf("Tomato")))
        assertFalse(offersNewIngredient("scallions", listOf("Green onion", "scallion")))
        assertFalse(offersNewIngredient("  ", emptyList()))
    }

    @Test
    fun `no matches offers the trimmed text as a new ingredient`() {
        show(" dragon fruit ", emptyList())

        composeRule.onNodeWithText(addAsNew("dragon fruit")).performClick()

        assertEquals(listOf("dragon fruit"), addedNames)
    }

    @Test
    fun `partial matches come first, then the add row`() {
        show("basil", listOf(IngredientPickerRow(5, "Thai basil", detail = "Produce")))

        composeRule.onNodeWithText(addAsNew("basil")).assertIsDisplayed()
        composeRule.onNodeWithText("Thai basil").performClick()

        assertEquals(listOf(5L), picked)
    }

    @Test
    fun `an exact match by alias hides the add row`() {
        show("scallions", listOf(IngredientPickerRow(11, "Green onion", aliases = listOf("scallion"))))

        composeRule.onNodeWithText("Green onion").assertIsDisplayed()
        composeRule.onNodeWithText(addAsNew("scallions")).assertDoesNotExist()
    }

    @Test
    fun `a blank query has no add row`() {
        show("", emptyList())

        composeRule.onNodeWithText(addAsNew("")).assertDoesNotExist()
    }
}
