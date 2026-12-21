package com.asmahood.sous.ui.recipes

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Suggest a rub sheet's states (#51 AC2, AC3). */
@RunWith(SousTestRunner::class)
class SuggestRubSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private val calls = mutableListOf<String>()

    private fun show(sheet: SuggestRubSheet) {
        composeRule.setContent {
            SousTheme {
                SuggestRubSheetView(
                    sheet,
                    SuggestRubActions(
                        onProteinChange = { calls += "protein($it)" },
                        onCuisineChange = { calls += "cuisine($it)" },
                        onSuggest = { calls += "suggest" },
                        onCancel = { calls += "cancel" },
                        onDismiss = { calls += "dismiss" },
                        onSave = { calls += "save($it)" },
                    ),
                )
            }
        }
    }

    private fun setup(pickProtein: Boolean = false) = SuggestRubSheet.Setup(
        kind = SeasoningKind.RUB,
        baseProtein = Protein.CHICKEN.takeUnless { pickProtein },
        baseCuisine = "Mexican".takeUnless { pickProtein },
        pickProtein = pickProtein,
        protein = null,
        cuisines = listOf("Korean", "Mexican"),
        cuisine = "Mexican".takeUnless { pickProtein },
    )

    @Test
    fun `the setup names the base and picks a cuisine before asking`() {
        show(setup())

        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_title_rub)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_for, "chicken · Mexican")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_protein)).assertDoesNotExist()
        composeRule.onNodeWithText("Korean").performClick()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_any)).performClick()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_suggest)).performScrollTo().performClick()

        assertEquals(listOf("cuisine(Korean)", "cuisine(null)", "suggest"), calls)
    }

    @Test
    fun `from the library the setup offers a protein too`() {
        show(setup(pickProtein = true).copy(kind = SeasoningKind.MARINADE))

        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_title_marinade)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_protein)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.protein_beef)).performClick()

        assertEquals(listOf("protein(BEEF)"), calls)
    }

    @Test
    fun `asking shows the model and Cancel`() {
        show(SuggestRubSheet.Asking(SeasoningKind.RUB, "Gemini Nano"))

        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_asking, "Gemini Nano")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()

        assertEquals(listOf("cancel"), calls)
    }

    @Test
    fun `an idea shows what it suits, what's missing, each line's status and its steps, and saves`() {
        show(
            SuggestRubSheet.Ideas(
                SeasoningKind.RUB,
                listOf(
                    RubIdeaView(
                        name = "Smoky rub",
                        suits = listOf(Protein.CHICKEN, Protein.PORK),
                        lines = listOf(
                            DraftLine("1 tbsp paprika", DraftLineStatus.InStock),
                            DraftLine("1 tsp cumin", DraftLineStatus.Low),
                            DraftLine("1 tsp sumac", DraftLineStatus.NotInCatalog),
                        ),
                        missing = listOf("sumac"),
                        steps = listOf("Mix and rub in."),
                    ),
                ),
            ),
        )

        composeRule.onNodeWithText("Smoky rub").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_suits, string(R.string.recipe_type_spice_rub), "chicken, pork")).assertIsDisplayed()
        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.recipe_ai_rub_missing, 1, 1, "sumac")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_low)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_not_in_catalog)).assertIsDisplayed()
        composeRule.onNodeWithText("Mix and rub in.").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_save)).performScrollTo().performClick()

        assertEquals(listOf("save(0)"), calls)
    }

    @Test
    fun `nothing new and a failure offer Try again`() {
        show(SuggestRubSheet.NoIdeas(SeasoningKind.RUB))
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_none)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_substitute_try_again)).performClick()
        assertEquals(listOf("suggest"), calls)
    }

    @Test
    fun `a failure says so`() {
        show(SuggestRubSheet.Failed(SeasoningKind.MARINADE))
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_failed)).assertIsDisplayed()
    }

    @Test
    fun `AI that can't run says why, or that it can't suggest`() {
        show(SuggestRubSheet.Unavailable(SeasoningKind.MARINADE, null))
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_unavailable_marinade)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_substitute_close)).performClick()
        assertEquals(listOf("dismiss"), calls)
    }

    @Test
    fun `a side's glaze reads Suggest a glaze (#367)`() {
        show(setup().copy(kind = SeasoningKind.GLAZE, baseProtein = Protein.VEGETABLES))
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_title_glaze)).assertIsDisplayed()
    }

    @Test
    fun `a side's seasoning ideas read Seasoning (#367)`() {
        show(
            SuggestRubSheet.Ideas(
                SeasoningKind.SEASONING,
                listOf(RubIdeaView("Herb seasoning", listOf(Protein.VEGETABLES), listOf(DraftLine("1 tsp thyme", DraftLineStatus.InStock)), emptyList(), emptyList())),
            ),
        )
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_title_seasoning)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_suits, string(R.string.recipe_seasoning_slot_seasoning), "vegetables")).assertIsDisplayed()
    }

    @Test
    fun `AI that can't suggest dressings says so (#367)`() {
        show(SuggestRubSheet.Unavailable(SeasoningKind.DRESSING, null))
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_unavailable_dressing)).assertIsDisplayed()
    }
}
