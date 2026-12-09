package com.asmahood.sous.ui.week

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.ui.plan.TODAY
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp")
class PlanWeekSetupScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val cooks = mutableListOf<Pair<LocalDate, Boolean>>()
    private val lengths = mutableListOf<Int>()
    private var plans = 0

    private fun day(offset: Long): LocalDate = TODAY.plusDays(offset)

    private fun days() = listOf(
        SetupDay(day(0), DinnerChoice.Open(cook = true)),
        SetupDay(day(1), DinnerChoice.Kept(KeptSlot.Cook(listOf("Garlic chicken", "Rice")))),
        SetupDay(day(2), DinnerChoice.Kept(KeptSlot.Skipped), lunch = KeptSlot.Leftovers(listOf("Garlic chicken"))),
        SetupDay(day(3), DinnerChoice.Open(cook = false)),
    )

    private fun show(state: PlanWeekSetupUiState) {
        composeRule.setContent {
            SousTheme {
                PlanWeekSetupScreen(
                    state = state,
                    actions = PlanWeekSetupActions(
                        onCookChange = { date, cook -> cooks += date to cook },
                        onLengthChange = { lengths += it },
                        onPlan = { plans++ },
                    ),
                )
            }
        }
    }

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun cookSwitch(label: String) = composeRule.onNode(isToggleable() and hasText(label, substring = true))

    @Test
    fun `empty dinners have a cook switch and kept ones say what is kept`() {
        show(PlanWeekSetupUiState.Ready(TODAY, TODAY, 4, days()))

        cookSwitch(string(R.string.plan_day_today)).assertIsOn()
        cookSwitch("Fri").assertIsOff()
        composeRule.onNodeWithText(string(R.string.plan_week_dinner_kept, "Garlic chicken with Rice")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.plan_week_dinner_kept, string(R.string.plan_skipped))).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.plan_week_lunch_kept, string(R.string.plan_week_kept_leftovers, "Garlic chicken"))).assertIsDisplayed()
        composeRule.onNode(isToggleable() and hasText(string(R.string.plan_day_tomorrow))).assertDoesNotExist()
    }

    @Test
    fun `toggling a day switches its dinner`() {
        show(PlanWeekSetupUiState.Ready(TODAY, TODAY, 4, days()))

        cookSwitch("Fri").performClick()
        cookSwitch(string(R.string.plan_day_today)).performClick()

        assertEquals(listOf(day(3) to true, day(0) to false), cooks)
    }

    @Test
    fun `the stepper changes the number of days`() {
        show(PlanWeekSetupUiState.Ready(TODAY, TODAY, 4, days()))

        composeRule.onNodeWithContentDescription(string(R.string.plan_week_length_more)).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.plan_week_length_fewer)).performClick()

        assertEquals(listOf(5, 3), lengths)
    }

    @Test
    fun `plan counts the dinners to cook and plans`() {
        show(PlanWeekSetupUiState.Ready(TODAY, TODAY, 4, days()))

        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.plan_week_dinners_count, 1, 1)).assertIsDisplayed()
        composeRule.onNode(hasText(string(R.string.plan_week_plan)) and hasClickAction()).assertIsEnabled().performClick()

        assertEquals(1, plans)
    }

    @Test
    fun `plan is disabled with no dinner to cook`() {
        val none = days().map { if (it.dinner is DinnerChoice.Open) it.copy(dinner = DinnerChoice.Open(false)) else it }
        show(PlanWeekSetupUiState.Ready(TODAY, TODAY, 4, none))

        composeRule.onNodeWithText(string(R.string.plan_week_no_dinners)).assertIsDisplayed()
        composeRule.onNode(hasText(string(R.string.plan_week_plan)) and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun `while building the controls are disabled`() {
        show(PlanWeekSetupUiState.Ready(TODAY, TODAY, 4, days(), building = true))

        composeRule.onNode(hasText(string(R.string.plan_week_planning)) and hasClickAction()).assertIsNotEnabled()
        cookSwitch("Fri").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(string(R.string.plan_week_length_more)).assertIsNotEnabled()
    }
}
