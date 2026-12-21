package com.asmahood.sous.ui.plan

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(SousTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp")
class AddToPlanScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val picked = mutableListOf<Any>()
    private val fixture = PlanFixture()

    private fun show(state: AddToPlanUiState) {
        composeRule.setContent {
            SousTheme { AddToPlanScreen(state, onBack = { picked += "back" }, onPick = { picked += it }) }
        }
    }

    private fun loaded(days: Int = 3) =
        AddToPlanUiState.Loaded("Chili", RecipeType.MAIN, TODAY, buildSlotChoices((0L until days).map(TODAY::plusDays), fixture.entries()))

    @Test
    fun `the title names the recipe, and each day is headed`() {
        show(loaded())

        composeRule.onNode(hasText(context.getString(R.string.add_to_plan_title, "Chili")) and isHeading()).assertIsDisplayed()
        composeRule.onNode(hasText(context.getString(R.string.plan_day_today)) and isHeading()).assertIsDisplayed()
        composeRule.onNode(hasText(context.getString(R.string.plan_day_tomorrow)) and isHeading()).assertIsDisplayed()
    }

    @Test
    fun `tapping an open slot picks it`() {
        show(loaded())

        // Today's lunch, then tomorrow's dinner.
        composeRule.onAllNodesWithText(context.getString(R.string.meal_type_lunch))[0].performClick()
        composeRule.onAllNodesWithText(context.getString(R.string.meal_type_dinner))[1].performClick()

        assertEquals(listOf<Any>(ref(0, LUNCH), ref(1, DINNER)), picked)
    }

    @Test
    fun `taken slots are disabled and say what's there`() {
        fixture.meal(1, "Garlic chicken", "Rice")
        fixture.cook(1, 0, DINNER)
        fixture.leftovers(1, 1, LUNCH)
        fixture.skip(1, DINNER)
        show(loaded())

        val cook = composeRule.onNode(hasText("Garlic chicken with Rice"), useUnmergedTree = false)
        cook.assertIsDisplayed().assertIsNotEnabled()
        composeRule.onNodeWithText(context.getString(R.string.slot_picker_leftovers, "Garlic chicken with Rice")).assertIsNotEnabled()
        composeRule.onNodeWithText(context.getString(R.string.plan_skipped)).assertIsNotEnabled()
        composeRule.onNode(hasText("Garlic chicken with Rice") and hasClickAction()).assertDoesNotExist()

        cook.performClick()
        assertEquals(emptyList<Any>(), picked)
    }

    @Test
    fun `back leaves`() {
        show(loaded())

        composeRule.onNodeWithContentDescription(context.getString(R.string.action_back)).performClick()

        assertEquals(listOf<Any>("back"), picked)
    }
}
