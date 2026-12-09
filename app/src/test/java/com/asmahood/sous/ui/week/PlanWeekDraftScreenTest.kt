package com.asmahood.sous.ui.week

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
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
@Config(qualifiers = "w411dp-h2400dp")
class PlanWeekDraftScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val calls = mutableListOf<List<Any>>()

    private fun ready(edited: Boolean = false, busy: Boolean = false) =
        buildDraftReady(sampleDraft(), planWithToast().entries(), TODAY).copy(edited = edited, busy = busy)

    private fun show(state: PlanWeekDraftUiState, message: DraftMessage? = null) {
        composeRule.setContent {
            SousTheme {
                PlanWeekDraftScreen(
                    state = state,
                    actions = PlanWeekDraftActions(
                        onDiscard = { calls += listOf("discard") },
                        onSwap = { date, recipeId -> calls += listOf("swap", date, recipeId) },
                        onSetLocked = { date, locked -> calls += listOf("setLocked", date, locked) },
                        onRemove = { date -> calls += listOf("remove", date) },
                        onRegenerate = { calls += listOf("regenerate") },
                        onAccept = { calls += listOf("accept") },
                        onRemoveSide = { date, recipeId -> calls += listOf("removeSide", date, recipeId) },
                        onOpenSides = { date -> calls += listOf("openSides", date) },
                        onToggleSide = { recipeId -> calls += listOf("toggleSide", recipeId) },
                        onDismissSides = { calls += listOf("dismissSides") },
                        onAddSides = { calls += listOf("addSides") },
                        onOpenLeftovers = { date -> calls += listOf("openLeftovers", date) },
                        onToggleLeftover = { ref -> calls += listOf("toggleLeftover", ref) },
                        onDismissLeftovers = { calls += listOf("dismissLeftovers") },
                        onSaveLeftovers = { calls += listOf("saveLeftovers") },
                    ),
                    message = message,
                )
            }
        }
    }

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)
    private fun plural(id: Int, count: Int, vararg args: Any) = context.resources.getQuantityString(id, count, *args)

    private fun scrollTo(text: String) {
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(text, substring = true))
    }

    private fun button(label: String, index: Int = 0) = composeRule.onAllNodesWithText(label)[index]

    @Test
    fun `the summary counts grocery and use-soon items and expands to list them`() {
        show(ready())

        val summary = string(
            R.string.plan_draft_summary,
            plural(R.plurals.plan_draft_needs_grocery, 1, 1),
            plural(R.plurals.plan_draft_uses_use_soon, 2, 1, 2),
        )
        composeRule.onNodeWithText(summary).assertIsDisplayed()
        composeRule.onNodeWithText("Cream").assertDoesNotExist()

        composeRule.onNodeWithText(summary).performClick()

        composeRule.onNodeWithText(string(R.string.plan_draft_to_buy)).assertIsDisplayed()
        composeRule.onNodeWithText("Coriander").assertIsDisplayed()
        composeRule.onNodeWithText("Spinach").assertIsDisplayed()
        composeRule.onNodeWithText("Cream").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(string(R.string.plan_draft_used_description)).assertIsDisplayed()
    }

    @Test
    fun `nothing to buy and no use-soon items read simply`() {
        val draft = sampleDraft()
        val state = buildDraftReady(
            draft.copy(summary = draft.summary.copy(groceryItems = emptyList(), useSoonUsed = emptyList(), useSoonStillUsable = emptyList())),
            emptyList(),
            TODAY,
        )
        show(state)

        composeRule.onNodeWithText(string(R.string.plan_draft_nothing_to_buy)).assertIsDisplayed()
    }

    @Test
    fun `days show sessions, leftovers, kept meals, gaps and dinners with nothing to propose`() {
        show(ready())

        composeRule.onNodeWithText(string(R.string.plan_draft_on_plan, "Toast")).assertIsDisplayed()
        composeRule.onNodeWithText("Beef chili").assertIsDisplayed()
        composeRule.onNodeWithText(plural(R.plurals.plan_draft_cooks, 5, 5)).assertIsDisplayed()
        composeRule.onNodeWithText(plural(R.plurals.plan_draft_spare, 1, 1)).assertIsDisplayed()
        composeRule.onNodeWithText(plural(R.plurals.plan_draft_leftovers_line, 2, "Beef chili", 2, "tonight")).assertIsDisplayed()
        scrollTo("Beef stew")
        composeRule.onNodeWithText("Beef stew").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.plan_draft_clash_protein, "tonight")).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(string(R.string.plan_draft_locked)).assertIsDisplayed()
        scrollTo(string(R.string.plan_draft_no_candidate))
        composeRule.onNodeWithText(string(R.string.plan_draft_no_candidate)).assertIsDisplayed()
        composeRule.onAllNodesWithText(string(R.string.plan_draft_gap))[0].assertIsDisplayed()
    }

    @Test
    fun `swap lists the alternatives with their clashes and swaps the one picked`() {
        show(ready())

        button(string(R.string.plan_draft_swap)).performClick()

        composeRule.onNodeWithText("Chickpea curry").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.plan_draft_clash_cuisine, "Thu dinner")).assertIsDisplayed()
        composeRule.onNodeWithText("Chickpea curry").performClick()

        assertEquals(listOf(listOf("swap", TODAY, 2L)), calls)
    }

    @Test
    fun `a session with no alternatives can't be swapped`() {
        show(ready())

        button(string(R.string.plan_draft_swap), index = 1).assertIsNotEnabled()
        button(string(R.string.plan_draft_swap), index = 0).assertIsEnabled()
    }

    @Test
    fun `lock and unlock toggle the session`() {
        show(ready())

        composeRule.onNodeWithText(string(R.string.plan_draft_lock)).performClick()
        composeRule.onNodeWithText(string(R.string.plan_draft_unlock)).performClick()

        assertEquals(listOf(listOf("setLocked", TODAY, true), listOf("setLocked", day(2), false)), calls)
    }

    @Test
    fun `remove asks first`() {
        show(ready())

        button(string(R.string.plan_draft_remove)).performClick()
        composeRule.onNodeWithText(string(R.string.plan_draft_remove_title, "Beef chili")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()
        assertEquals(emptyList<Any>(), calls)

        button(string(R.string.plan_draft_remove)).performClick()
        // The dialog's confirm button is the last one.
        val removes = composeRule.onAllNodesWithText(string(R.string.plan_draft_remove)).fetchSemanticsNodes().size
        button(string(R.string.plan_draft_remove), index = removes - 1).performClick()

        assertEquals(listOf(listOf("remove", TODAY)), calls)
    }

    @Test
    fun `regenerate and accept`() {
        show(ready())

        composeRule.onNodeWithText(string(R.string.plan_draft_regenerate)).performClick()
        composeRule.onNodeWithText(string(R.string.plan_draft_accept)).performClick()

        assertEquals(listOf(listOf("regenerate"), listOf("accept")), calls)
    }

    @Test
    fun `while busy the actions are disabled`() {
        show(ready(busy = true))

        composeRule.onNodeWithText(string(R.string.plan_draft_regenerate)).assertIsNotEnabled()
        composeRule.onNodeWithText(string(R.string.plan_draft_accept)).assertIsNotEnabled()
        composeRule.onNodeWithText(string(R.string.plan_draft_lock)).assertIsNotEnabled()
    }

    @Test
    fun `back from an untouched draft discards it without asking`() {
        show(ready())

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()

        assertEquals(listOf(listOf<Any>("discard")), calls)
    }

    @Test
    fun `back from an edited draft asks before discarding`() {
        show(ready(edited = true))

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.onNodeWithText(string(R.string.plan_draft_discard_title)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_keep_editing)).performClick()
        assertEquals(emptyList<Any>(), calls)

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()
        composeRule.onNodeWithText(string(R.string.action_discard)).performClick()

        assertEquals(listOf(listOf<Any>("discard")), calls)
    }

    @Test
    fun `a gone draft offers the way back`() {
        show(PlanWeekDraftUiState.Gone)

        composeRule.onNodeWithText(string(R.string.plan_draft_gone)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.plan_draft_back_to_setup)).performClick()

        assertEquals(listOf(listOf<Any>("discard")), calls)
    }

    @Test
    fun `messages show in a snackbar`() {
        show(ready(), message = DraftMessage.SessionChanged)

        composeRule.onNodeWithText(string(R.string.plan_draft_session_changed)).assertIsDisplayed()
    }

    // ---- Sides and leftovers ----

    private fun readyWithRice(): PlanWeekDraftUiState.Ready {
        val draft = sampleDraft()
        val withRice = draft.sessions.first().copy(sides = listOf(side(20, "Rice")))
        return buildDraftReady(sampleDraft(sessions = listOf(withRice) + draft.sessions.drop(1)), emptyList(), TODAY)
    }

    @Test
    fun `a session shows its sides to take off and offers to add one`() {
        show(readyWithRice())

        composeRule.onNodeWithText("Rice").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(string(R.string.plan_draft_remove_side, "Rice"), useUnmergedTree = true).performClick()
        button(string(R.string.plan_draft_add_side)).performClick()

        assertEquals(listOf(listOf("removeSide", TODAY, 20L), listOf<Any>("openSides", TODAY)), calls)
    }

    @Test
    fun `the side sheet lists suggestions with their bucket and cuisine, and adds the ticked ones`() {
        val picker = SidePickerUi(
            date = TODAY,
            mainName = "Beef chili",
            loading = false,
            options = listOf(
                SideOptionUi(20, "Cornbread", com.asmahood.sous.engine.match.Bucket.READY, 0, sharesCuisine = true),
                SideOptionUi(21, "Slaw", com.asmahood.sous.engine.match.Bucket.ALMOST, 1, sharesCuisine = false),
            ),
            picked = setOf(21L),
        )
        show(ready().copy(sidePicker = picker))

        composeRule.onNodeWithText(string(R.string.plan_draft_sides_title, "Beef chili")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.plan_draft_same_cuisine), useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(plural(R.plurals.plan_draft_missing, 1, 1), useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Cornbread").performClick()
        composeRule.onNodeWithText(plural(R.plurals.plan_draft_add_sides, 1, 1)).performClick()

        assertEquals(listOf(listOf<Any>("toggleSide", 20L), listOf<Any>("addSides")), calls)
    }

    @Test
    fun `the side sheet says when there's nothing to suggest`() {
        show(ready().copy(sidePicker = SidePickerUi(TODAY, "Beef chili", loading = false, options = emptyList(), picked = emptySet())))

        composeRule.onNodeWithText(string(R.string.plan_draft_no_sides)).assertIsDisplayed()
        // The sheet's button is the last "Add side"; the card's chip is behind it.
        val adds = composeRule.onAllNodesWithText(string(R.string.plan_draft_add_side)).fetchSemanticsNodes().size
        button(string(R.string.plan_draft_add_side), index = adds - 1).assertIsNotEnabled()
    }

    @Test
    fun `a session with leftovers offers to change them`() {
        show(ready())

        composeRule.onNodeWithText(string(R.string.plan_draft_change_leftovers)).performClick()

        assertEquals(listOf(listOf<Any>("openLeftovers", TODAY)), calls)
    }

    @Test
    fun `the leftover view shows each slot's portions or why it can't, the unassigned count, and saves`() {
        val draft = sampleDraft()
        val tomorrowDinner = com.asmahood.sous.data.plan.SlotRef(day(1), com.asmahood.sous.engine.model.MealType.DINNER)
        val pick = buildDraftLeftoverPick(draft, draft.session(TODAY)!!, TODAY, setOf(com.asmahood.sous.data.plan.SlotRef(day(1), com.asmahood.sous.engine.model.MealType.LUNCH)))
        show(ready().copy(leftoverPick = pick))

        composeRule.onNodeWithText(string(R.string.plan_draft_leftovers_title, "Beef chili")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.add_meal_reason_before_cook)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.add_meal_reason_taken_by, "Beef stew")).assertIsDisplayed()
        composeRule.onNodeWithText(plural(R.plurals.add_meal_unassigned_of, 2, 2, 3)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.add_meal_reason_taken_by, "Beef stew")).performClick()
        composeRule.onNodeWithText(plural(R.plurals.plan_portions, 2, 2)).performClick()
        composeRule.onNodeWithText(string(R.string.plan_draft_leftovers_save)).performClick()

        assertEquals(listOf(listOf<Any>("toggleLeftover", tomorrowDinner), listOf<Any>("saveLeftovers")), calls)
    }

    @Test
    fun `a refused leftover save says why`() {
        val refusal = com.asmahood.sous.data.week.DraftLeftoversResult.NotEnoughPortions(
            com.asmahood.sous.data.plan.SlotRef(day(2), com.asmahood.sous.engine.model.MealType.LUNCH),
            available = 1,
        )
        show(ready(), message = DraftMessage.LeftoversRefused(refusal))

        composeRule.onNodeWithText(plural(R.plurals.add_meal_msg_not_enough, 1, 1, "Thu 10 Dec · Lunch")).assertIsDisplayed()
    }

    private fun day(offset: Long): LocalDate = TODAY.plusDays(offset)
}
