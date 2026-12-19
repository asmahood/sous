package com.asmahood.sous.ui.stats

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.stats.StatsPeriod
import com.asmahood.sous.engine.stats.WastedIngredient
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.theme.SousTheme
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(SousTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp")
class StatsScreenTest {

    @get:Rule(order = 0)
    val main = MainDispatcherRule(StandardTestDispatcher())

    @get:Rule(order = 1)
    val composeRule = createComposeRule(effectContext = main.dispatcher)

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val periods = mutableListOf<StatsPeriod>()
    private var backTaps = 0

    private var state by mutableStateOf(StatsUiState())

    private fun show(initial: StatsUiState) {
        state = initial
        composeRule.setContent {
            SousTheme {
                StatsContent(state, onPeriodChange = { periods += it }, onBack = { backTaps++ })
            }
        }
    }

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun plural(id: Int, count: Int, vararg args: Any) = context.resources.getQuantityString(id, count, *args)

    private fun text(value: String) = composeRule.onNodeWithText(value)

    private fun withWaste(summary: com.asmahood.sous.engine.stats.WasteSummary) =
        StatsUiState(period = summary.period, waste = StatsSection.Content(summary), variety = StatsSection.Empty)

    @Test
    fun `shows items and leftover portions thrown out`() {
        show(withWaste(wasteSummary(current = periodWaste(items = 4, portions = 1.5))))

        val items = plural(R.plurals.stats_items, 4, 4)
        val portions = plural(R.plurals.stats_leftover_portions, 2, "1.5")
        text(string(R.string.stats_items_and_portions, items, portions)).assertIsDisplayed()
    }

    @Test
    fun `no leftover portions shows items alone`() {
        show(withWaste(wasteSummary(current = periodWaste(items = 1))))

        text(plural(R.plurals.stats_items, 1, 1)).assertIsDisplayed()
    }

    @Test
    fun `less waste says down in words`() {
        show(withWaste(wasteSummary(current = periodWaste(items = 4), previous = periodWaste(items = 7))))

        text(string(R.string.stats_trend_down_week, "3", "7")).assertIsDisplayed()
    }

    @Test
    fun `more waste says up in words`() {
        show(withWaste(wasteSummary(period = StatsPeriod.MONTH, current = periodWaste(items = 4, portions = 0.5), previous = periodWaste(items = 2))))

        text(string(R.string.stats_trend_up_month, "2.5", "2")).assertIsDisplayed()
    }

    @Test
    fun `the same waste says no change`() {
        show(withWaste(wasteSummary(current = periodWaste(items = 2), previous = periodWaste(items = 2))))

        text(string(R.string.stats_trend_same_week)).assertIsDisplayed()
    }

    @Test
    fun `shows the saved count beside the waste`() {
        show(withWaste(wasteSummary(current = periodWaste(items = 1, saved = 3), previous = periodWaste(saved = 5))))

        text(plural(R.plurals.stats_saved, 3, 3)).assertIsDisplayed()
        text(string(R.string.stats_saved_detail)).assertIsDisplayed()
        text(string(R.string.stats_saved_previous_week, 5)).assertIsDisplayed()
    }

    @Test
    fun `most wasted lists times and reasons in words`() {
        val spinach = WastedIngredient(1, "Spinach", 3, mapOf(DiscardReason.SPOILED to 1, DiscardReason.EXPIRED to 2))
        show(withWaste(wasteSummary(current = periodWaste(items = 3), mostWasted = listOf(spinach))))

        text(string(R.string.stats_most_wasted)).assertIsDisplayed()
        text("Spinach").assertIsDisplayed()
        val separator = string(R.string.stats_list_separator)
        val expected = plural(R.plurals.stats_thrown_out_times, 3, 3) + separator +
            string(R.string.stats_reason_count, string(R.string.item_detail_reason_expired), 2) + separator +
            string(R.string.stats_reason_count, string(R.string.item_detail_reason_spoiled), 1)
        text(expected).assertIsDisplayed()
    }

    @Test
    fun `most wasted is hidden when only leftovers were thrown out`() {
        show(withWaste(wasteSummary(current = periodWaste(portions = 2.0))))

        text(string(R.string.stats_most_wasted)).assertDoesNotExist()
    }

    @Test
    fun `empty states say what will appear, with no figures`() {
        show(StatsUiState(StatsPeriod.WEEK, StatsSection.Empty, StatsSection.Empty))

        text(string(R.string.stats_waste_empty_week)).assertIsDisplayed()
        text(string(R.string.stats_variety_empty)).assertIsDisplayed()
        text(plural(R.plurals.stats_items, 0, 0)).assertDoesNotExist()
        text(string(R.string.stats_variety_recipes)).assertDoesNotExist()
    }

    @Test
    fun `the month's empty state says month`() {
        show(StatsUiState(StatsPeriod.MONTH, StatsSection.Empty, StatsSection.Empty))

        text(string(R.string.stats_waste_empty_month)).assertIsDisplayed()
        text(string(R.string.stats_waste_heading_month)).assertIsDisplayed()
    }

    @Test
    fun `tapping Month asks for the month`() {
        show(StatsUiState(StatsPeriod.WEEK, StatsSection.Empty, StatsSection.Empty))

        text(string(R.string.stats_period_week)).assertIsSelected()
        text(string(R.string.stats_period_month)).assertIsNotSelected().performClick()

        composeRule.runOnIdle { assertEquals(listOf(StatsPeriod.MONTH), periods) }
    }

    @Test
    fun `the selected period follows the state`() {
        show(StatsUiState(StatsPeriod.WEEK, StatsSection.Empty, StatsSection.Empty))

        state = StatsUiState(StatsPeriod.MONTH, StatsSection.Empty, StatsSection.Empty)

        text(string(R.string.stats_period_month)).assertIsSelected()
        text(string(R.string.stats_period_week)).assertIsNotSelected()
    }

    @Test
    fun `variety compares this month with last in words`() {
        val variety = varietySummary(
            current = periodVariety(recipes = listOf("Curry", "Tacos", "Tofu bowl"), cuisines = listOf("Mexican"), proteins = listOf(Protein.CHICKEN, Protein.TOFU)),
            previous = periodVariety(recipes = listOf("Tacos"), cuisines = listOf("Indian", "Mexican"), proteins = listOf(Protein.BEEF, Protein.PORK)),
        )
        show(StatsUiState(StatsPeriod.WEEK, StatsSection.Empty, StatsSection.Content(variety)))

        val separator = string(R.string.stats_list_separator)
        text(string(R.string.stats_variety_last_month, 1) + separator + plural(R.plurals.stats_variety_more, 2, 2)).assertIsDisplayed()
        text(string(R.string.stats_variety_last_month, 2) + separator + plural(R.plurals.stats_variety_fewer, 1, 1)).assertIsDisplayed()
        text(string(R.string.stats_variety_last_month, 2) + separator + string(R.string.stats_variety_same)).assertIsDisplayed()
        text("Curry, Tacos, Tofu bowl").assertIsDisplayed()
        text(string(R.string.protein_chicken) + ", " + string(R.string.protein_tofu)).assertIsDisplayed()
    }

    @Test
    fun `back calls onBack`() {
        show(StatsUiState())

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()

        composeRule.runOnIdle { assertEquals(1, backTaps) }
    }
}
