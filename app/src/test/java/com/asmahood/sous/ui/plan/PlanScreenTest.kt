package com.asmahood.sous.ui.plan

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.hasScrollAction
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(SousTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp")
class PlanScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val clicked = mutableListOf<SlotRef>()
    private var toggled = 0

    private fun day(days: Long, lunch: SlotUi? = null, dinner: SlotUi? = null, prep: List<PrepUi> = emptyList()) = DayUi(
        date = TODAY.plusDays(days),
        prep = prep,
        lunch = lunch ?: SlotUi.Empty(ref(days, LUNCH)),
        dinner = dinner ?: SlotUi.Empty(ref(days, DINNER)),
    )

    private fun week(index: Int, vararg days: DayUi) =
        WeekUi(index, TODAY.plusDays(index * 7L), (0L until 7L).map { d -> days.firstOrNull { it.date == TODAY.plusDays(index * 7L + d) } ?: day(index * 7L + d) })

    private fun show(
        vararg weeks: WeekUi,
        earlier: List<DayUi> = emptyList(),
        earlierExpanded: Boolean = false,
        later: List<DayUi> = emptyList(),
    ) {
        composeRule.setContent {
            SousTheme {
                PlanScreen(
                    state = PlanUiState.Week(TODAY, weeks.toList(), earlier, earlierExpanded, later),
                    onSlotClick = { clicked += it },
                    onToggleEarlier = { toggled++ },
                )
            }
        }
    }

    @Test
    fun `shows a spinner while loading`() {
        composeRule.setContent { SousTheme { PlanScreen(PlanUiState.Loading, {}, {}) } }

        composeRule.onNodeWithText("This week").assertDoesNotExist()
    }

    @Test
    fun `shows each kind of slot with its portions`() {
        show(
            week(
                0,
                day(
                    0,
                    lunch = SlotUi.Leftovers(ref(0, LUNCH), 3, listOf("Lasagne"), SessionRef.CookedOn(TODAY.minusDays(1)), portions = 2, accent = 0),
                    dinner = SlotUi.Cook(ref(0, DINNER), 1, listOf("Chili", "Rice", "Slaw"), 6, eatsHere = 3, cooked = false, leftoverSlots = listOf(ref(1, LUNCH), ref(2, LUNCH)), unassigned = 2, accent = 1),
                ),
                day(
                    1,
                    lunch = SlotUi.Leftovers(ref(1, LUNCH), 1, listOf("Chili", "Rice", "Slaw"), SessionRef.Slot(ref(0, DINNER)), portions = null, accent = 1),
                    dinner = SlotUi.Skip(ref(1, DINNER)),
                ),
            ),
        )

        composeRule.onNodeWithText("This week").assertIsDisplayed()
        composeRule.onNodeWithText("Today").assertIsDisplayed()
        composeRule.onNodeWithText("Tomorrow").assertIsDisplayed()
        // On the cook and on its leftovers.
        assertEquals(2, composeRule.onAllNodesWithText("Chili with Rice and Slaw", useUnmergedTree = true).fetchSemanticsNodes().size)
        composeRule.onNodeWithText("Cooks 6 portions · 3 eaten here", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Leftovers: tomorrow’s lunch, Thu lunch", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("2 portions unassigned", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("From tonight", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Cooked Mon 7 Dec · 2 portions", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Skipped", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `a cooked meal says what it cooked`() {
        show(week(0, day(0, dinner = SlotUi.Cook(ref(0, DINNER), 1, listOf("Salmon"), 4, eatsHere = 2, cooked = true, leftoverSlots = emptyList(), unassigned = 2, accent = 0))))

        composeRule.onNodeWithText("Cooked 4 portions · 2 eaten here", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `shows prep on its day`() {
        show(
            week(
                0,
                day(
                    0,
                    prep = listOf(
                        PrepUi.Thaw(listOf("Chicken thighs", "Peas"), ref(1, DINNER)),
                        PrepUi.Marinate("Bulgogi", "Soy-pear marinade", ref(3, DINNER)),
                        PrepUi.Marinate("Tandoori", "Yogurt marinade", ref(0, DINNER), tooLate = true),
                    ),
                ),
            ),
        )

        composeRule.onNodeWithText("Thaw Chicken thighs and Peas for tomorrow’s dinner").assertIsDisplayed()
        composeRule.onNodeWithText("Start marinating Bulgogi in Soy-pear marinade for Fri dinner").assertIsDisplayed()
        composeRule.onNodeWithText("Too late to marinate Tandoori in Yogurt marinade for tonight").assertIsDisplayed()
    }

    @Test
    fun `tapping a slot opens it, empty ones too`() {
        show(week(0, day(0, dinner = SlotUi.Skip(ref(0, DINNER)))))

        composeRule.onNodeWithText("Skipped", useUnmergedTree = true).performClick()
        composeRule.onAllNodesWithText("Empty", useUnmergedTree = true)[0].performClick()

        assertEquals(listOf(ref(0, DINNER), ref(0, LUNCH)), clicked)
    }

    @Test
    fun `shows this week and next week, and no Later without meals beyond`() {
        show(week(0), week(1))

        composeRule.onNodeWithText("This week").assertIsDisplayed()
        composeRule.onNode(hasScrollAction()).performScrollToIndex(15)
        composeRule.onNodeWithText("Next week").assertExists()
        composeRule.onNodeWithText("Later").assertDoesNotExist()
        composeRule.onNodeWithText("Earlier this week").assertDoesNotExist()
    }

    @Test
    fun `this week's past days are collapsed behind a row that toggles them`() {
        val monday = DayUi(TODAY.minusDays(1), emptyList(), SlotUi.Empty(ref(-1, LUNCH)), SlotUi.Cook(ref(-1, DINNER), 7, listOf("Tacos"), 2, null, true, emptyList(), 0, null))
        show(week(0), earlier = listOf(monday))

        composeRule.onNodeWithText("Earlier this week").assertIsDisplayed()
        composeRule.onNodeWithText("1 meal", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Tacos", useUnmergedTree = true).assertDoesNotExist()

        composeRule.onNodeWithText("Earlier this week").performClick()

        assertEquals(1, toggled)
    }

    @Test
    fun `expanded past days show their meals but don't open`() {
        val monday = DayUi(TODAY.minusDays(1), emptyList(), SlotUi.Empty(ref(-1, LUNCH)), SlotUi.Cook(ref(-1, DINNER), 7, listOf("Tacos"), 2, null, true, emptyList(), 0, null))
        show(week(0), earlier = listOf(monday), earlierExpanded = true)

        composeRule.onNodeWithText("Mon 7 Dec").assertIsDisplayed()
        composeRule.onNodeWithText("Tacos", useUnmergedTree = true).assertIsDisplayed().performClick()

        assertTrue(clicked.isEmpty())
    }

    @Test
    fun `meals beyond next week are listed under Later and open their slot`() {
        val far = DayUi(TODAY.plusDays(30), emptyList(), SlotUi.Skip(ref(30, LUNCH)), SlotUi.Cook(ref(30, DINNER), 9, listOf("Lasagne"), 4, null, false, emptyList(), 0, null))
        show(week(0), week(1), later = listOf(far))

        composeRule.onNode(hasScrollAction()).performScrollToIndex(17)
        composeRule.onNodeWithText("Later").assertIsDisplayed()
        composeRule.onNodeWithText("Thu 7 Jan").assertIsDisplayed()
        // Only its meals: not the skipped lunch.
        composeRule.onNodeWithText("Skipped", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("Lasagne", useUnmergedTree = true).performClick()

        assertEquals(listOf(ref(30, DINNER)), clicked)
    }

    @Test
    fun `the plan week action opens Plan my week`() {
        var opened = 0
        composeRule.setContent { SousTheme { PlanScreen(PlanUiState.Loading, {}, {}, onPlanWeek = { opened++ }) } }

        composeRule.onNodeWithText("Plan week").performClick()

        assertEquals(1, opened)
    }
}
