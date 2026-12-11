package com.asmahood.sous.ui.ingredient

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.engine.catalog.newIngredient
import com.asmahood.sous.ui.catalog.FakeNutritionRepository
import com.asmahood.sous.data.catalog.DuplicateIngredient
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NewIngredientScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private val produce = Category(
        id = 1,
        name = "Produce",
        sortOrder = 0,
        defaultTrackingMode = TrackingMode.EXACT,
        defaultBaseUnit = BaseUnit.EACH,
        defaultLocation = Location.FRIDGE,
    )

    private var closes = 0
    private var usedExisting = 0
    private val shelfLifeChanges = mutableListOf<Pair<Location, Int?>>()
    private var nutritionClicks = 0

    private fun show(state: NewIngredientUiState) {
        composeRule.setContent {
            SousTheme {
                NewIngredientScreen(
                    state = state,
                    onClose = { closes++ },
                    onNameChange = {},
                    onCategorySelected = {},
                    onTrackingModeChange = {},
                    onBaseUnitChange = {},
                    onEachUnitNameChange = {},
                    onShelfLifeChange = { location, days -> shelfLifeChanges += location to days },
                    onUseExisting = { usedExisting++ },
                    onSave = {},
                    onNutritionClick = { nutritionClicks++ },
                )
            }
        }
    }

    private val untouched = NewIngredientUiState(form = NewIngredientForm(name = "Dragon fruit"), categories = listOf(produce))
    private val edited = untouched.copy(
        form = untouched.form.copy(categoryId = produce.id, baseUnit = BaseUnit.EACH, eachUnitName = "fruit"),
        isDirty = true,
    )

    private fun closeButton() = composeRule.onNodeWithContentDescription(string(R.string.action_close))

    private fun systemBack() = composeRule.runOnUiThread {
        composeRule.activity.onBackPressedDispatcher.onBackPressed()
    }

    private fun discardDialog() = composeRule.onNode(isDialog())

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
        composeRule.onNodeWithText(string(R.string.ingredient_discard_title)).assertIsDisplayed()
        assertEquals(0, closes)

        composeRule.onNodeWithText(string(R.string.ingredient_discard)).performClick()

        discardDialog().assertDoesNotExist()
        assertEquals(1, closes)
    }

    @Test
    fun `system back on an edited form asks first, and Keep editing stays`() {
        show(edited)

        systemBack()
        composeRule.onNodeWithText(string(R.string.ingredient_discard_title)).assertIsDisplayed()

        composeRule.onNodeWithText(string(R.string.ingredient_keep_editing)).performClick()

        discardDialog().assertDoesNotExist()
        assertEquals(0, closes)
    }

    @Test
    fun `without a category the rest of the form is hidden and Save is off`() {
        show(untouched)

        composeRule.onNodeWithText(string(R.string.ingredient_tracking_exact)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.action_save)).assertIsNotEnabled()
    }

    @Test
    fun `a picked category shows tracking, unit and shelf life`() {
        show(edited)

        // The form scrolls; these only need to be there.
        composeRule.onNodeWithText(string(R.string.ingredient_tracking_exact)).assertExists()
        composeRule.onNodeWithText(string(R.string.ingredient_unit_each)).assertExists()
        composeRule.onNodeWithText(string(R.string.ingredient_each_unit_name)).assertExists()
        composeRule.onNodeWithText(string(R.string.location_freezer)).assertExists()
        composeRule.onNodeWithText(string(R.string.action_save)).assertIsEnabled()
    }

    @Test
    fun `a blank one-unit name shows the error and Save is off`() {
        show(edited.copy(form = edited.form.copy(eachUnitName = "")))

        composeRule.onNodeWithText(string(R.string.ingredient_each_unit_name_missing)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_save)).assertIsNotEnabled()
    }

    @Test
    fun `a named one unit shows no error`() {
        show(edited)

        composeRule.onNodeWithText(string(R.string.ingredient_each_unit_name_missing)).assertDoesNotExist()
    }

    @Test
    fun `a duplicate shows the warning with the existing ingredient to use`() {
        val greenOnion = produce.newIngredient("Green onion").copy(id = 11)
        show(edited.copy(duplicate = DuplicateIngredient(greenOnion, "Scallions", matchedAlias = "scallion")))

        composeRule.onNode(hasText(string(R.string.new_ingredient_duplicate_alias, "Green onion", "scallion")))
            .assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_save)).assertIsNotEnabled()

        composeRule.onNodeWithText(string(R.string.new_ingredient_use_existing, "Green onion")).performClick()

        assertEquals(1, usedExisting)
    }

    @Test
    fun `tapping a shelf-life cell sets its days in a dialog`() {
        show(edited)

        composeRule.onNodeWithText(string(R.string.location_fridge)).performScrollTo().performClick()
        composeRule.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("3")
        composeRule.onNodeWithText(string(R.string.action_done)).performClick()

        assertEquals(listOf(Location.FRIDGE to 3), shelfLifeChanges)
    }

    @Test
    fun `the nutrition field shows once a category is picked`() {
        show(untouched)
        composeRule.onNodeWithText(string(R.string.new_ingredient_nutrition_unlinked), substring = true).assertDoesNotExist()
    }

    @Test
    fun `the nutrition field says not linked and opens the picker`() {
        show(edited)

        composeRule.onNodeWithText(string(R.string.new_ingredient_nutrition_unlinked), substring = true).performScrollTo().performClick()

        assertEquals(1, nutritionClicks)
    }

    @Test
    fun `the nutrition field shows the linked food`() {
        show(edited.copy(form = edited.form.copy(cnfFood = FakeNutritionRepository.food(1, "Pitaya (dragon fruit), raw"))))

        composeRule.onNodeWithText("Pitaya (dragon fruit), raw", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.new_ingredient_nutrition_unlinked), substring = true).assertDoesNotExist()
    }

    @Test
    fun `an open picker shows the leave unlinked choice`() {
        show(edited.copy(picker = CnfPickerView()))

        composeRule.onNodeWithText(string(R.string.cnf_picker_leave_unlinked)).assertIsDisplayed()
    }
}
