package com.asmahood.sous.ui.suggest

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.ai.AiWaitHint
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.recipes.DraftLine
import com.asmahood.sous.ui.recipes.DraftLineStatus
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Suggest something new sheet's states (#49 AC2-AC7). */
@RunWith(SousTestRunner::class)
class SuggestRecipeSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private val calls = mutableListOf<String>()

    /** The sheet on screen; a test can change it after [show]. */
    private var shown by mutableStateOf<SuggestRecipeSheet?>(null)

    private fun show(sheet: SuggestRecipeSheet, notice: Boolean = false) {
        shown = sheet
        composeRule.setContent {
            SousTheme {
                SuggestRecipeSheetView(
                    shown ?: sheet,
                    notice,
                    SuggestRecipeActions(
                        onTypeChange = { calls += "type($it)" },
                        onCuisineChange = { calls += "cuisine($it)" },
                        onMaxMinutesChange = { calls += "minutes($it)" },
                        onPortionsChange = { calls += "portions($it)" },
                        onAddMustUse = { calls += "add($it)" },
                        onRemoveMustUse = { calls += "remove($it)" },
                        onSuggest = { calls += "suggest" },
                        onCancel = { calls += "cancel" },
                        onDismiss = { calls += "dismiss" },
                        onOpenIdea = { calls += "open($it)" },
                        onBackToIdeas = { calls += "back" },
                        onSave = { calls += "save($it)" },
                        onNoticeAccept = { calls += "accept" },
                        onNoticeDismiss = { calls += "notNow" },
                    ),
                )
            }
        }
    }

    private val setup = SuggestRecipeSheet.Setup(
        type = RecipeType.MAIN,
        cuisines = listOf("Korean", "Mexican"),
        cuisine = null,
        maxMinutes = null,
        portions = 4,
        mustUse = listOf("Salsa"),
        inStock = listOf("Salsa", "Rice"),
    )

    private val idea = RecipeIdeaView(
        name = "Smoky beans",
        description = "Beans with paprika.",
        minutes = 30,
        portions = 2,
        bucket = Bucket.ALMOST,
        missing = listOf("sumac"),
        lines = listOf(DraftLine("1 tbsp paprika", DraftLineStatus.InStock), DraftLine("1 tsp sumac", DraftLineStatus.NotInCatalog)),
        steps = listOf("Simmer."),
    )

    @Test
    fun `the constraints set type, cuisine, time, portions and what to use before asking`() {
        show(setup)

        composeRule.onNodeWithText(string(R.string.suggest_new_title)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_type_side)).performClick()
        composeRule.onNodeWithText("Korean").performClick()
        composeRule.onNodeWithText("30 min").performClick()
        composeRule.onNodeWithTag(SUGGEST_PORTIONS_TAG).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithContentDescription(string(R.string.plan_portions_increase)).performScrollTo().performClick()
        composeRule.onNodeWithContentDescription(string(R.string.suggest_new_remove, "Salsa")).performScrollTo().performClick()
        composeRule.onNodeWithText(string(R.string.suggest_new_add)).performScrollTo().performClick()
        // Salsa is already picked; only the rest is offered.
        composeRule.onNodeWithText("Rice").performClick()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_suggest)).performScrollTo().performClick()

        assertEquals(
            listOf("type(SIDE)", "cuisine(Korean)", "minutes(30)", "portions(5)", "remove(Salsa)", "add(Rice)", "suggest"),
            calls,
        )
    }

    @Test
    fun `the type can be a main, side, snack or dessert (#371)`() {
        show(setup)

        composeRule.onNodeWithText(string(R.string.recipe_type_main)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_type_snack)).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(string(R.string.recipe_type_dessert)).assertIsDisplayed().performClick()

        assertEquals(listOf("type(SNACK)", "type(DESSERT)"), calls)
    }

    @Test
    fun `asking shows the model with Cancel`() {
        show(SuggestRecipeSheet.Asking("Gemini"))

        composeRule.onNodeWithText(string(R.string.suggest_new_asking, "Gemini")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()
        assertEquals(listOf("cancel"), calls)
    }

    @Test
    fun `the wait text follows the request, never promising half a minute from the cloud, with Cancel throughout`() {
        show(SuggestRecipeSheet.Asking("Gemini", AiWaitHint.CLOUD))
        composeRule.onNodeWithText(string(R.string.ai_wait_cloud)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.ai_wait_on_device)).assertDoesNotExist()

        shown = SuggestRecipeSheet.Asking("Gemini", AiWaitHint.SLOW)
        composeRule.onNodeWithText(string(R.string.ai_wait_slow)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.ai_wait_cloud)).assertDoesNotExist()

        shown = SuggestRecipeSheet.Asking("Gemini", AiWaitHint.RETRYING)
        composeRule.onNodeWithText(string(R.string.ai_wait_retrying)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()
        assertEquals(listOf("cancel"), calls)

        shown = SuggestRecipeSheet.Asking("Gemini Nano", AiWaitHint.ON_DEVICE)
        composeRule.onNodeWithText(string(R.string.ai_wait_on_device)).assertIsDisplayed()
    }

    @Test
    fun `the ideas show the app's bucket and what's missing, open one, and offer Try again, Change and Discard`() {
        show(SuggestRecipeSheet.Ideas(listOf(idea)))

        composeRule.onNodeWithText("Smoky beans").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipes_badge_almost)).assertIsDisplayed()
        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.recipe_ai_rub_missing, 1, 1, "sumac")).assertIsDisplayed()
        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.suggest_new_time_portions, 2, "30 min", 2)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_substitute_try_again)).performScrollTo().performClick()
        composeRule.onNodeWithText(string(R.string.suggest_new_change)).performScrollTo().performClick()
        composeRule.onNodeWithText(string(R.string.suggest_new_discard)).performScrollTo().performClick()
        composeRule.onNodeWithText("Smoky beans").performClick()

        assertEquals(listOf("suggest", "cancel", "dismiss", "open(0)"), calls)
    }

    @Test
    fun `an idea shows its ingredients with their stock status and steps, and saves`() {
        show(SuggestRecipeSheet.Idea(0, idea))

        composeRule.onNodeWithText("1 tbsp paprika").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_not_in_catalog)).assertIsDisplayed()
        composeRule.onNodeWithText("Simmer.").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_save)).performScrollTo().performClick()
        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performScrollTo().performClick()

        assertEquals(listOf("save(0)", "back"), calls)
    }

    @Test
    fun `nothing new and a failure offer Try again`() {
        show(SuggestRecipeSheet.Failed)

        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_failed)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_substitute_try_again)).performClick()
        assertEquals(listOf("suggest"), calls)
    }

    @Test
    fun `AI that can't run says why`() {
        show(SuggestRecipeSheet.Unavailable(R.string.ai_unavailable_offline))

        composeRule.onNodeWithText(string(R.string.ai_unavailable_offline)).assertIsDisplayed()
    }

    @Test
    fun `the cloud notice shows over the sheet, to turn on or not`() {
        show(setup, notice = true)

        composeRule.onNodeWithText(string(R.string.gemini_notice_title)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.gemini_notice_turn_on)).performClick()
        assertEquals(listOf("accept"), calls)
    }
}
