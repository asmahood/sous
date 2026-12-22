package com.asmahood.sous.ui.asksous

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiWaitHint
import com.asmahood.sous.ai.ChatCard
import com.asmahood.sous.ai.ChatReply
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.recipes.DraftLine
import com.asmahood.sous.ui.recipes.DraftLineStatus
import com.asmahood.sous.testing.SousTestRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Ask Sous screen (#353, #356): starters, messages and their cards, waiting, errors and reasons. */
@RunWith(SousTestRunner::class)
// Tall enough that a short conversation fits without scrolling.
@Config(qualifiers = "w411dp-h1600dp")
class AskSousScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val sent = mutableListOf<String>()
    private val starters = mutableListOf<String>()
    private var cancels = 0
    private var tryAgains = 0
    private var newChats = 0
    private var settingsTaps = 0
    private var closes = 0
    private val opened = mutableListOf<Long>()
    private val saved = mutableListOf<AskCard>()
    private val composed = mutableListOf<Long>()

    private var input by mutableStateOf("")

    private fun show(state: AskSousUiState, typed: String = "") {
        input = typed
        composeRule.setContent {
            AskSousScreen(
                state = state,
                input = input,
                onClose = { closes++ },
                onNewChat = { newChats++ },
                onInputChange = { input = it },
                onSend = { sent += input },
                onStarter = { starters += it },
                onCancel = { cancels++ },
                onTryAgain = { tryAgains++ },
                onOpenSettings = { settingsTaps++ },
                cardActions = CardActions(onOpenRecipe = { opened += it }, onSave = { saved += it }, onComposeMeal = { composed += it }),
            )
        }
    }

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    @Test
    fun `an empty chat shows the starters, and a starter is sent`() {
        show(AskSousUiState())

        composeRule.onNodeWithText(string(R.string.ask_sous_intro)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.ask_sous_starter_expiring)).performClick()
        assertEquals(listOf(string(R.string.ask_sous_starter_expiring)), starters)
        composeRule.onNodeWithText(string(R.string.ask_sous_new_chat)).assertDoesNotExist()
    }

    @Test
    fun `Send waits for text, then sends it`() {
        show(AskSousUiState())
        val send = composeRule.onNodeWithContentDescription(string(R.string.ask_sous_send))
        send.assertIsNotEnabled()

        composeRule.onNodeWithText(string(R.string.ask_sous_input_label)).performTextInput("Something spicy")
        send.assertIsEnabled().performClick()
        assertEquals(listOf("Something spicy"), sent)
    }

    private val mine = AskCard.MyRecipe(
        ChatCard.MyRecipe("Garlic chicken"),
        recipeId = 7,
        name = "Garlic chicken",
        type = RecipeType.MAIN,
        bucket = Bucket.ALMOST,
        missing = listOf("Lemon"),
    )
    private val newRecipe = AiRecipeDraft(
        name = "Chili beans",
        description = "Smoky and quick.",
        type = RecipeType.MAIN,
        minutes = 30,
        portions = 2,
        ingredientLines = listOf("400 g beans"),
        steps = listOf("Simmer the beans."),
    ).let { draft ->
        AskCard.NewRecipe(
            ChatCard.NewRecipe(draft),
            draft,
            portions = 2,
            cuisine = null,
            bucket = Bucket.READY,
            missing = emptyList(),
            lines = listOf(DraftLine("400 g beans", DraftLineStatus.InStock)),
        )
    }
    private val rub = AiRecipeDraft(
        name = "Smoky rub",
        type = RecipeType.SPICE_RUB,
        ingredientLines = listOf("1 tbsp paprika", "1 tsp sumac"),
        steps = listOf("Mix."),
        suits = setOf(Protein.CHICKEN),
    ).let { draft ->
        AskCard.Seasoning(
            ChatCard.Seasoning(draft),
            draft,
            portions = 2,
            cuisine = null,
            missing = listOf("Sumac"),
            lines = listOf(DraftLine("1 tbsp paprika", DraftLineStatus.InStock), DraftLine("1 tsp sumac", DraftLineStatus.NotInCatalog)),
        )
    }
    private val compose = AskCard.Compose(ChatCard.Compose("Korean"), cuisineId = 3, cuisine = "Korean")

    private fun answer(vararg cards: AskCard) = AskSousUiState(
        messages = listOf(
            ChatMessage.User("What can I make?"),
            ChatMessage.Sous(ChatReply("Here are a few ideas.", cards.map { it.card }), cards.toList()),
        ),
    )

    /** Every clickable node TalkBack can land on must carry a name: its text or a content description. */
    private fun assertEveryClickableIsLabelled() {
        val clickables = composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertTrue(clickables.isNotEmpty())
        val unnamed = clickables.filter { node ->
            val config = node.config
            val text = config.getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString("") { it.text }
            val description = config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString("")
            text.isBlank() && description.isBlank()
        }
        assertTrue("Unlabelled clickable nodes: ${unnamed.map { it.config }}", unnamed.isEmpty())
    }

    @Test
    fun `an empty chat's controls are all labelled for TalkBack (#358)`() {
        show(AskSousUiState())

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).assertHasClickAction()
        composeRule.onNodeWithContentDescription(string(R.string.ask_sous_send)).assertHasClickAction()
        composeRule.onNodeWithText(string(R.string.ask_sous_starter_expiring)).assertHasClickAction()
        assertEveryClickableIsLabelled()
    }

    @Test
    fun `a chat with cards has every control labelled for TalkBack (#358)`() {
        show(answer(mine, newRecipe, rub, compose))

        composeRule.onNodeWithText(string(R.string.ask_sous_new_chat)).assertHasClickAction()
        composeRule.onNodeWithText(string(R.string.ask_sous_card_show_recipe)).assertHasClickAction()
        composeRule.onAllNodesWithText(string(R.string.recipe_ai_rub_save)).assertCountEquals(2)
        composeRule.onNode(hasText("Garlic chicken", substring = true) and hasClickAction()).assertExists()
        composeRule.onNode(hasText(string(R.string.ask_sous_card_compose, "Korean")) and hasClickAction()).assertExists()
        assertEveryClickableIsLabelled()
    }

    @Test
    fun `messages show with their cards, and New chat clears`() {
        show(answer(mine, newRecipe, rub, compose))

        listOf("What can I make?", "Here are a few ideas.", "Garlic chicken", "Chili beans", "Smoky rub", string(R.string.ask_sous_card_compose, "Korean"))
            .forEach { composeRule.onNodeWithText(it).assertIsDisplayed() }
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_disclaimer)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.ask_sous_starter_tonight)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.ask_sous_new_chat)).performClick()
        assertEquals(1, newChats)
    }

    @Test
    fun `a my recipe card shows the matcher's readiness and opens the recipe`() {
        show(answer(mine))

        composeRule.onNodeWithText(string(R.string.recipes_badge_almost)).assertIsDisplayed()
        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.recipe_ai_rub_missing, 1, 1, "lemon")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_disclaimer)).assertDoesNotExist()
        composeRule.onNodeWithText("Garlic chicken").performClick()
        assertEquals(listOf(7L), opened)
    }

    @Test
    fun `a new recipe card shows time, portions and readiness, the recipe on demand, and saves`() {
        show(answer(newRecipe))

        composeRule.onNodeWithText("Smoky and quick.").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipes_badge_ready)).assertIsDisplayed()
        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.suggest_new_time_portions, 2, "30 min", 2)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_ready)).assertIsDisplayed()
        composeRule.onNodeWithText("Simmer the beans.").assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.ask_sous_card_show_recipe)).performClick()
        composeRule.onNodeWithText("400 g beans").assertIsDisplayed()
        composeRule.onNodeWithText("Simmer the beans.").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_save)).performClick()
        assertEquals(listOf<AskCard>(newRecipe), saved)
    }

    @Test
    fun `a new recipe card names its type, a snack or dessert too (#371)`() {
        val snack = newRecipe.draft.copy(name = "Protein shake", type = RecipeType.SNACK).let { draft ->
            newRecipe.copy(card = ChatCard.NewRecipe(draft), draft = draft)
        }
        show(answer(newRecipe, snack))

        composeRule.onNodeWithText("New main").assertIsDisplayed()
        composeRule.onNodeWithText("New snack").assertIsDisplayed()
    }

    @Test
    fun `a seasoning card shows what it suits and each line's stock, and saves`() {
        show(answer(rub))

        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_suits, string(R.string.recipe_type_spice_rub), "chicken")).assertIsDisplayed()
        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.recipe_ai_rub_missing, 1, 1, "sumac")).assertIsDisplayed()
        composeRule.onNodeWithText("1 tsp sumac").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_not_in_catalog)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_save)).performClick()
        assertEquals(listOf<AskCard>(rub), saved)
    }

    @Test
    fun `a side's glaze or seasoning card names its kind (#367)`() {
        fun card(name: String, type: RecipeType, kind: SeasoningKind) =
            AiRecipeDraft(name = name, type = type, ingredientLines = listOf("1 tbsp honey"), suits = setOf(Protein.VEGETABLES)).let { draft ->
                AskCard.Seasoning(ChatCard.Seasoning(draft, kind), draft, portions = 2, cuisine = null, missing = emptyList(), lines = emptyList())
            }
        show(answer(card("Honey glaze", RecipeType.GLAZE, SeasoningKind.GLAZE), card("Herb seasoning", RecipeType.SPICE_RUB, SeasoningKind.SEASONING)))

        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_suits, string(R.string.recipe_type_glaze), "vegetables")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_suits, string(R.string.recipe_seasoning_slot_seasoning), "vegetables")).assertIsDisplayed()
    }

    @Test
    fun `a compose card opens Compose meal with its cuisine`() {
        show(answer(compose))

        composeRule.onNodeWithText(string(R.string.ask_sous_card_compose, "Korean")).performClick()
        assertEquals(listOf(3L), composed)
    }

    @Test
    fun `asking shows the model, the wait text and Cancel, with Send off`() {
        show(AskSousUiState(messages = listOf(ChatMessage.User("Hi")), status = AskStatus.Asking("Gemini", AiWaitHint.SLOW)), typed = "next")

        composeRule.onNodeWithText(string(R.string.ask_sous_asking, "Gemini")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.ai_wait_slow)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(string(R.string.ask_sous_send)).assertIsNotEnabled()
        composeRule.onNodeWithText(string(R.string.ask_sous_cancel)).performClick()
        assertEquals(1, cancels)
    }

    @Test
    fun `a failure offers Try again`() {
        show(AskSousUiState(messages = listOf(ChatMessage.User("Hi")), status = AskStatus.Failed))

        composeRule.onNodeWithText(string(R.string.ask_sous_failed)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.ask_sous_try_again)).performClick()
        assertEquals(1, tryAgains)
    }

    @Test
    fun `a reason the question couldn't run offers Try again`() {
        show(AskSousUiState(messages = listOf(ChatMessage.User("Hi")), status = AskStatus.Unavailable(R.string.ai_unavailable_quota)))

        composeRule.onNodeWithText(string(R.string.ai_unavailable_quota)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.ask_sous_try_again)).performClick()
        assertEquals(1, tryAgains)
    }

    @Test
    fun `when the chat can't run, the reason replaces the input and starters, with Open Settings (AC7)`() {
        show(AskSousUiState(blocked = R.string.ai_unavailable_off, settingsFix = true))

        composeRule.onNodeWithText(string(R.string.ai_unavailable_off)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(string(R.string.ask_sous_send)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.ask_sous_starter_tonight)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.ask_sous_open_settings)).performClick()
        assertEquals(1, settingsTaps)
    }

    @Test
    fun `a reason Settings can't fix has no Open Settings`() {
        show(AskSousUiState(blocked = R.string.ai_unavailable_quota, settingsFix = false))

        composeRule.onNodeWithText(string(R.string.ai_unavailable_quota)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.ask_sous_open_settings)).assertDoesNotExist()
    }

    @Test
    fun `Back closes the chat`() {
        show(AskSousUiState())
        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()
        assertEquals(1, closes)
    }

    @Test
    fun `reply text shows bold and bullets`() {
        val text = chatText("Try **this**:\n- one\n* two\n1. three\nhalf **open")

        assertEquals("Try this:\n• one\n• two\n1. three\nhalf **open", text.text)
        val bold = text.spanStyles.single()
        assertEquals(FontWeight.Bold, bold.item.fontWeight)
        assertEquals("this", text.text.substring(bold.start, bold.end))
    }
}
