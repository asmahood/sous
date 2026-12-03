package com.asmahood.sous.ui.recipes

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.data.recipe.RecipeField
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RecipeFormScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(id: Int) = context.getString(id)

    private var closes = 0
    private var saves = 0
    private val typeChanges = mutableListOf<RecipeType>()

    private fun show(state: RecipeFormUiState) {
        composeRule.setContent {
            SousTheme {
                RecipeFormScreen(
                    state = state,
                    actions = RecipeFormActions(
                        onClose = { closes++ },
                        onSave = { saves++ },
                        onTypeChange = { typeChanges += it },
                    ),
                )
            }
        }
    }

    private val untouched = RecipeFormUiState()
    private val edited = RecipeFormUiState(form = RecipeFormFields(name = "Miso salmon"), isDirty = true)

    private fun closeButton() = composeRule.onNodeWithContentDescription(string(R.string.action_close))

    private fun systemBack() = composeRule.runOnUiThread {
        composeRule.activity.onBackPressedDispatcher.onBackPressed()
    }

    private fun discardDialog() = composeRule.onNode(isDialog())

    @Test
    fun `a main shows the leftovers row`() {
        show(untouched)

        composeRule.onNodeWithText(string(R.string.recipe_form_leftovers_keep)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_form_freezes_well)).assertIsDisplayed()
    }

    @Test
    fun `a rub has no leftovers row`() {
        show(RecipeFormUiState(form = RecipeFormFields(type = RecipeType.SPICE_RUB)))

        composeRule.onNodeWithText(string(R.string.recipe_form_leftovers_keep)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_form_freezes_well)).assertDoesNotExist()
    }

    @Test
    fun `a marinade has no leftovers row`() {
        show(RecipeFormUiState(form = RecipeFormFields(type = RecipeType.MARINADE)))

        composeRule.onNodeWithText(string(R.string.recipe_form_freezes_well)).assertDoesNotExist()
    }

    @Test
    fun `the rub segment is short but reads as Spice rub`() {
        show(untouched)

        composeRule.onNodeWithContentDescription(string(R.string.recipe_type_spice_rub)).performClick()

        assertEquals(listOf(RecipeType.SPICE_RUB), typeChanges)
    }

    @Test
    fun `missing fields are highlighted`() {
        show(untouched.copy(missing = setOf(RecipeField.NAME, RecipeField.SERVINGS, RecipeField.INGREDIENTS)))

        composeRule.onAllNodesWithText(string(R.string.recipe_form_required)).assertCountEquals(2)
        composeRule.onNodeWithText(string(R.string.recipe_form_ingredients_missing)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_form_no_ingredients)).assertDoesNotExist()
    }

    @Test
    fun `nothing is highlighted before Save`() {
        show(untouched)

        composeRule.onNodeWithText(string(R.string.recipe_form_required)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_form_no_ingredients)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `Save calls through`() {
        show(untouched)
        composeRule.onNodeWithText(string(R.string.action_save)).performClick()
        assertEquals(1, saves)
    }

    @Test
    fun `Save is disabled while a save is running`() {
        show(untouched.copy(isSaving = true))

        composeRule.onNodeWithText(string(R.string.action_save)).assertIsNotEnabled()
    }

    @Test
    fun `closing an untouched form leaves without asking`() {
        show(untouched)

        closeButton().performClick()

        discardDialog().assertDoesNotExist()
        assertEquals(1, closes)
    }

    @Test
    fun `system back on an untouched form leaves without asking`() {
        // Added before the screen's own handler, so it only sees back if the screen lets it through.
        var activityBacks = 0
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.addCallback(
                object : OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() {
                        activityBacks++
                    }
                },
            )
        }
        show(untouched)

        systemBack()

        discardDialog().assertDoesNotExist()
        assertEquals(1, activityBacks)
    }

    @Test
    fun `closing an edited form asks first, and Discard leaves`() {
        show(edited)

        closeButton().performClick()
        composeRule.onNodeWithText(string(R.string.discard_changes_title)).assertIsDisplayed()
        assertEquals(0, closes)

        composeRule.onNodeWithText(string(R.string.action_discard)).performClick()

        discardDialog().assertDoesNotExist()
        assertEquals(1, closes)
    }

    @Test
    fun `system back on an edited form asks first, and Keep editing stays`() {
        show(edited)

        systemBack()
        composeRule.onNodeWithText(string(R.string.discard_changes_title)).assertIsDisplayed()

        composeRule.onNodeWithText(string(R.string.action_keep_editing)).performClick()

        discardDialog().assertDoesNotExist()
        assertEquals(0, closes)
    }

    @Test
    fun `back after a save closes without asking`() {
        var activityBacks = 0
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.addCallback(
                object : OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() {
                        activityBacks++
                    }
                },
            )
        }
        show(edited.copy(savedId = 3))

        systemBack()

        discardDialog().assertDoesNotExist()
        assertEquals(1, activityBacks)
    }
}
