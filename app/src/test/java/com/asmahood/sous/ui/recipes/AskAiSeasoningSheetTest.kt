package com.asmahood.sous.ui.recipes

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Ask AI sheet over the seasoning picker (#390): ideas from the library or new, Use this, the hours prompt and what went wrong. */
@RunWith(SousTestRunner::class)
class AskAiSeasoningSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private val calls = mutableListOf<String>()

    private fun show(sheet: AskAiSheet) {
        composeRule.setContent {
            SousTheme {
                AskAiSeasoningSheet(
                    sheet,
                    AskAiSeasoningActions(
                        onUse = { calls += "use($it)" },
                        onTryAgain = { calls += "tryAgain" },
                        onDismiss = { calls += "dismiss" },
                        onConfirmHours = { calls += "hours($it)" },
                        onSkipHours = { calls += "skip" },
                        onDismissHours = { calls += "dismissHours" },
                    ),
                )
            }
        }
    }

    private val ideas = AskAiSheet.Ideas(
        kind = Seasoning.MARINATED,
        dish = "Chicken thighs",
        ideas = listOf(
            SeasoningIdeaView("Lemon herb marinade", "Bright with grilled thighs.", fromLibrary = true),
            SeasoningIdeaView(
                "Smoky paprika marinade",
                "Uses your paprika.",
                fromLibrary = false,
                lines = listOf(DraftLine("1 tbsp paprika", DraftLineStatus.InStock)),
                steps = listOf("Mix."),
                marinateHours = 4.0,
            ),
        ),
    )

    @Test
    fun `ideas say where they come from and why, and Use this picks one`() {
        show(ideas)

        composeRule.onNodeWithText(string(R.string.recipe_ask_ai_title, "Marinade")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ask_ai_from_library)).assertIsDisplayed()
        composeRule.onNodeWithText("Bright with grilled thighs.").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ask_ai_new_idea)).assertIsDisplayed()
        composeRule.onNodeWithText("1 tbsp paprika").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ask_ai_hours_suggested, "4 hours")).performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText(string(R.string.recipe_ask_ai_use))[1].performScrollTo().performClick()

        assertEquals(listOf("use(1)"), calls)
    }

    @Test
    fun `the hours prompt takes edited hours, or Skip`() {
        show(ideas.copy(hours = HoursPrompt(1, "Chicken thighs", 4.0)))

        composeRule.onNodeWithText(string(R.string.recipe_ask_ai_hours_title, "Chicken thighs", "4 hours")).assertIsDisplayed()
        composeRule.onNodeWithText("4").performTextReplacement("6")
        composeRule.onNodeWithText(string(R.string.recipe_ask_ai_hours_title, "Chicken thighs", "6 hours")).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(android.R.string.ok)).performClick()
        composeRule.onNodeWithText(string(R.string.recipe_ask_ai_hours_skip)).performClick()

        assertEquals(listOf("hours(6.0)", "skip"), calls)
    }

    @Test
    fun `when every idea was dropped the sheet says so with Try again`() {
        show(AskAiSheet.NoIdeas(Seasoning.SAUCED, allDropped = true))

        composeRule.onNodeWithText(string(R.string.recipe_ask_ai_title, "Sauce")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ask_ai_all_dropped)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_substitute_try_again)).performClick()

        assertEquals(listOf("tryAgain"), calls)
    }
}
