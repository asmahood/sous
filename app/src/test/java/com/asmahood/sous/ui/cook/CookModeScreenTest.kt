package com.asmahood.sous.ui.cook

import android.content.Context
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.engine.cook.CookStep
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.recipes.DetailLine
import com.asmahood.sous.ui.recipes.LineStatusView
import com.asmahood.sous.ui.recipes.SubstituteOptionView
import com.asmahood.sous.ui.theme.SousTheme
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Cook mode's checklist, step pages, Back/Next/Done and screen-on (#47 AC1, AC2, AC3, AC7). */
@RunWith(SousTestRunner::class)
class CookModeScreenTest {

    @get:Rule(order = 0)
    val main = MainDispatcherRule(StandardTestDispatcher())

    @get:Rule(order = 1)
    val composeRule = createComposeRule(effectContext = main.dispatcher)

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private val calls = mutableListOf<String>()

    private val chicken = DetailLine(1, "800 g chicken thighs", "Chicken", LineStatusView.InStock, false, false, emptyList())
    private val shallot = DetailLine(
        2,
        "2 shallots, chopped",
        "Shallot",
        LineStatusView.Substitute(SubstituteOptionView(substitutionId = 7, names = "onion", amounts = "1 onion", note = "Milder")),
        false,
        false,
        emptyList(),
    )

    private fun tab(steps: List<CookStep> = listOf(CookStep.Text(1, "Brown the chicken.", emptyList()), CookStep.Text(1, "Roast for 40 minutes.", emptyList())), page: Int = 0) =
        CookModeTab(
            recipeId = 1,
            name = "Garlic chicken",
            role = DishRole.MAIN,
            lines = listOf(chicken, shallot),
            steps = steps,
            seasonings = emptyMap(),
            latestNote = null,
            page = page,
        )

    private fun loaded(tab: CookModeTab = tab(), ticked: Set<Long> = emptySet()) =
        CookModeUiState.Loaded(title = "Garlic chicken", portions = 2, tabs = listOf(tab), tab = 0, ticked = ticked)

    private var state by mutableStateOf<CookModeUiState>(CookModeUiState.Loading)

    private val actions = CookModeActions(
        onClose = { calls += "close" },
        onTickedChange = { id, ticked ->
            calls += "tick $id $ticked"
            (state as? CookModeUiState.Loaded)?.let { state = it.copy(ticked = if (ticked) it.ticked + id else it.ticked - id) }
        },
        onPageChange = { calls += "page $it" },
        onDone = { calls += "done" },
    )

    private fun show(initial: CookModeUiState = loaded()) {
        state = initial
        composeRule.setContent { SousTheme { CookModeScreen(state = state, actions = actions) } }
    }

    @Test
    fun `the checklist shows each line with its substitute and title`() {
        show()

        composeRule.onNodeWithText("Garlic chicken").assertIsDisplayed()
        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.cook_mode_portions, 2, 2)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_ingredients)).assertIsDisplayed()
        composeRule.onNodeWithText("800 g chicken thighs").assertIsDisplayed()
        composeRule.onNodeWithText("2 shallots, chopped").assertIsDisplayed()
        composeRule.onNodeWithText("${string(R.string.recipe_status_substitute, "onion")} · 1 onion").assertIsDisplayed()
        composeRule.onNodeWithText("Milder").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_back)).assertDoesNotExist()
    }

    @Test
    fun `tapping a line ticks it off and tapping again ticks it back on`() {
        show()

        composeRule.onNodeWithText("800 g chicken thighs").performClick()
        composeRule.onNodeWithText("800 g chicken thighs").assertIsOn()
        composeRule.onNodeWithText("2 shallots, chopped").assertIsOff()
        composeRule.onNodeWithText("800 g chicken thighs").performClick()
        composeRule.onNodeWithText("800 g chicken thighs").assertIsOff()

        assertEquals(listOf("tick 1 true", "tick 1 false"), calls.filter { it.startsWith("tick") })
    }

    @Test
    fun `Start steps and Next go forward, Back goes back`() {
        show()

        composeRule.onNodeWithText(string(R.string.cook_mode_start_steps)).performClick()
        composeRule.onNodeWithText(string(R.string.cook_mode_step_of, 1, 2)).assertIsDisplayed()
        composeRule.onNodeWithText("Brown the chicken.").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_next)).performClick()
        composeRule.onNodeWithText(string(R.string.cook_mode_step_of, 2, 2)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_back)).performClick()
        composeRule.onNodeWithText("Brown the chicken.").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_back)).performClick()
        composeRule.onNodeWithText(string(R.string.cook_mode_ingredients)).assertIsDisplayed()

        assertEquals(listOf("page 0", "page 1", "page 2", "page 1", "page 0"), calls.filter { it.startsWith("page") })
    }

    @Test
    fun `swiping moves between the checklist and the steps`() {
        show()

        composeRule.onRoot().performTouchInput { swipeLeft() }
        composeRule.onNodeWithText("Brown the chicken.").assertIsDisplayed()
        composeRule.onRoot().performTouchInput { swipeLeft() }
        composeRule.onNodeWithText("Roast for 40 minutes.").assertIsDisplayed()
        composeRule.onRoot().performTouchInput { swipeRight() }
        composeRule.onNodeWithText("Brown the chicken.").assertIsDisplayed()

        assertEquals(listOf("page 0", "page 1", "page 2", "page 1"), calls.filter { it.startsWith("page") })
    }

    @Test
    fun `it opens on the saved page and Done on the last step opens the review`() {
        show(loaded(tab(page = 2)))

        composeRule.onNodeWithText("Roast for 40 minutes.").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_next)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.cook_mode_done)).performClick()

        assertTrue("done" in calls)
    }

    @Test
    fun `steps without text are worded`() {
        show(loaded(tab(steps = listOf(CookStep.UseMadeAhead(3), CookStep.NoSteps(1)), page = 1)))

        composeRule.onNodeWithText(string(R.string.cook_mode_use_made_ahead)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_next)).performClick()
        composeRule.onNodeWithText(string(R.string.cook_mode_no_steps)).assertIsDisplayed()
    }

    @Test
    fun `close leaves cook mode`() {
        show()

        composeRule.onNodeWithContentDescription(string(R.string.cook_mode_close)).performClick()

        assertEquals("close", calls.last())
    }

    @Test
    fun `the screen stays on while cook mode is shown and not after`() {
        var shown by mutableStateOf(true)
        lateinit var view: View
        state = loaded()
        composeRule.setContent {
            view = LocalView.current
            SousTheme { if (shown) CookModeScreen(state = state, actions = actions) }
        }

        composeRule.runOnIdle { assertTrue(view.keepScreenOn) }
        shown = false
        composeRule.runOnIdle { assertFalse(view.keepScreenOn) }
    }
}
