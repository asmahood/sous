package com.asmahood.sous.ui.ingredient

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SubstitutionFormScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private var closes = 0
    private val removed = mutableListOf<Long>()

    private val original = SubstitutionAmountField(0, 1, "Buttermilk", "1", "cup", listOf("ml", "cup"))
    private val milk = SubstitutionAmountField(1, 2, "Milk", "1", "cup", listOf("ml", "cup"))
    private val lemon = SubstitutionAmountField(2, 3, "Lemon juice", "1", "tbsp", listOf("ml", "tbsp"))

    private fun show(state: SubstitutionFormUiState) {
        composeRule.setContent {
            SousTheme {
                SubstitutionFormScreen(
                    state = state,
                    actions = SubstitutionFormActions(onClose = { closes++ }, onRemovePart = { removed += it }),
                )
            }
        }
    }

    @Test
    fun `editing a built-in substitution warns it becomes yours`() {
        show(SubstitutionFormUiState.Loaded(SubstitutionFormFields(original, listOf(milk)), isEdit = true, showSeedWarning = true))

        composeRule.onNodeWithText(string(R.string.title_edit_substitution)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.substitution_form_seed_warning)).assertIsDisplayed()
    }

    @Test
    fun `errors show under the fields`() {
        val fields = SubstitutionFormFields(original.copy(amount = ""))
        show(SubstitutionFormUiState.Loaded(fields, showErrors = true))

        composeRule.onNodeWithText(string(R.string.substitution_form_amount_error)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.substitution_form_no_parts)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `works both ways is off and disabled with two parts`() {
        show(SubstitutionFormUiState.Loaded(SubstitutionFormFields(original, listOf(milk, lemon), twoWay = true)))

        composeRule.onNode(isToggleable()).performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithText(string(R.string.substitution_form_two_way_unavailable)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `a part can be removed`() {
        show(SubstitutionFormUiState.Loaded(SubstitutionFormFields(original, listOf(milk, lemon))))

        composeRule.onNodeWithContentDescription(string(R.string.substitution_form_remove_part, "Lemon juice")).performClick()

        assertEquals(listOf(2L), removed)
    }

    @Test
    fun `closing with changes asks to discard them`() {
        show(SubstitutionFormUiState.Loaded(SubstitutionFormFields(original, listOf(milk)), isDirty = true))

        composeRule.onNodeWithContentDescription(string(R.string.action_close)).performClick()
        composeRule.onNodeWithText(string(R.string.substitution_form_discard_text)).assertIsDisplayed()
        assertEquals(0, closes)

        composeRule.onNodeWithText(string(R.string.action_discard)).performClick()
        assertEquals(1, closes)
    }

    @Test
    fun `closing without changes just closes`() {
        show(SubstitutionFormUiState.Loaded(SubstitutionFormFields(original)))

        composeRule.onNodeWithContentDescription(string(R.string.action_close)).performClick()

        assertEquals(1, closes)
    }
}
