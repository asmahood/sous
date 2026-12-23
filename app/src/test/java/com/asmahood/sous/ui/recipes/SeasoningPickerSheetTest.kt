package com.asmahood.sous.ui.recipes

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The seasoning picker's sections, search, Ask AI hook and None this time (#389). */
@RunWith(SousTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp")
class SeasoningPickerSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val chosen = mutableListOf<Long?>()
    private var askedAi = false

    private fun option(id: Long, name: String) = SeasoningOptionView(id, name, null, Bucket.READY, 0)

    private fun picker(
        library: List<LibrarySeasoningView> = listOf(LibrarySeasoningView(option(2, "Jerk rub"), suits = false)),
        usedBefore: List<UsedSeasoningView> = listOf(UsedSeasoningView(option(1, "Cajun rub"), lastUsed = null, comesWith = true)),
        selected: Long? = null,
        noneChosen: Boolean = false,
    ) = SeasoningPickerView(
        kind = Seasoning.RUBBED,
        protein = Protein.CHICKEN,
        usedBefore = usedBefore,
        library = library,
        selected = selected,
        noneChosen = noneChosen,
        askAi = AskAiSeasoning(baseId = 9, kind = Seasoning.RUBBED, portions = 4, mealId = null, avoid = usedBefore.map { it.option.recipeId }),
    )

    private fun show(picker: SeasoningPickerView, aiOffered: Boolean = false) {
        composeRule.setContent {
            SousTheme {
                SeasoningPickerContent(
                    picker = picker,
                    onChoose = { chosen += it },
                    onAskAi = if (aiOffered) ({ askedAi = true }) else null,
                )
            }
        }
    }

    @Test
    fun `Used before comes first, then Try something new, then None this time`() {
        show(picker(selected = 1))

        composeRule.onNodeWithText("Used before").assertIsDisplayed()
        composeRule.onNodeWithText("Comes with this recipe").assertIsDisplayed()
        composeRule.onNodeWithText("Not used yet · Not tried with this").assertIsDisplayed()
        composeRule.onNodeWithText("Try something new").assertIsDisplayed()
        composeRule.onNodeWithText("From your library").assertIsDisplayed()
        composeRule.onNode(isSelectable() and hasText("Cajun rub")).assertIsSelected()
        composeRule.onNode(isSelectable() and hasText("None this time")).assertIsNotSelected()

        composeRule.onNodeWithText("Jerk rub").performClick()
        composeRule.onNodeWithText("None this time").performClick()
        assertEquals(listOf(2L, null), chosen)
    }

    @Test
    fun `None this time is marked when it was picked on purpose`() {
        show(picker(noneChosen = true))
        composeRule.onNode(isSelectable() and hasText("None this time")).assertIsSelected()
    }

    @Test
    fun `with nothing used before, there's no Used before`() {
        show(picker(usedBefore = emptyList()))
        composeRule.onNodeWithText("Used before").assertDoesNotExist()
        composeRule.onNodeWithText("Jerk rub").assertIsDisplayed()
    }

    @Test
    fun `a short library has no search, a long one searches by name`() {
        val long = (1L..9L).map { LibrarySeasoningView(option(10 + it, if (it == 5L) "Smoky paprika rub" else "Rub $it"), suits = true) }
        show(picker(library = long))

        composeRule.onAllNodesWithText("Suits chicken", substring = true).assertCountEquals(9)
        composeRule.onNodeWithTag(SEASONING_SEARCH_TAG).performTextInput("PAPRIKA")
        composeRule.onNodeWithText("Smoky paprika rub").assertIsDisplayed()
        composeRule.onNodeWithText("Rub 1").assertDoesNotExist()

        composeRule.onNodeWithTag(SEASONING_SEARCH_TAG).performTextInput("zz")
        composeRule.onNodeWithText("Nothing in your library matches “PAPRIKAzz”").assertIsDisplayed()
    }

    @Test
    fun `a short library has no search field`() {
        show(picker())
        composeRule.onNodeWithTag(SEASONING_SEARCH_TAG).assertDoesNotExist()
    }

    @Test
    fun `Ask AI shows only when it's offered, and asks`() {
        show(picker(), aiOffered = true)

        composeRule.onNodeWithText("Ask AI").performClick()
        assertEquals(true, askedAi)
    }

    @Test
    fun `without AI there's no Ask AI`() {
        show(picker())
        composeRule.onNodeWithText("Ask AI").assertDoesNotExist()
    }

    @Test
    fun `an empty library and no history say there are none yet`() {
        show(picker(library = emptyList(), usedBefore = emptyList()))
        composeRule.onNodeWithText("No spice rubs yet. Add one as a recipe of type Spice rub.").assertIsDisplayed()
        composeRule.onNodeWithText("None this time").assertIsDisplayed()
    }

    @Test
    fun `filtering ignores case and surrounding spaces`() {
        val library = listOf(LibrarySeasoningView(option(1, "Cajun rub"), true), LibrarySeasoningView(option(2, "Jerk rub"), false))
        assertEquals(listOf(2L), filterLibrary(library, "  jERK ").map { it.option.recipeId })
        assertEquals(library, filterLibrary(library, " "))
    }
}
