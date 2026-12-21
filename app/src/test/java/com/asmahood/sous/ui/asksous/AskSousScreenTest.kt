package com.asmahood.sous.ui.asksous

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousTestRunner
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Ask Sous screen (#353): starters, messages with placeholder cards, waiting, errors and reasons. */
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

    @Test
    fun `messages show with placeholder card titles, and New chat clears`() {
        show(
            AskSousUiState(
                messages = listOf(
                    ChatMessage.User("What can I make?"),
                    ChatMessage.Sous(
                        ChatReply(
                            "Here are a few ideas.",
                            listOf(
                                ChatCard.MyRecipe("Garlic chicken"),
                                ChatCard.NewRecipe(AiRecipeDraft(name = "Chili beans", ingredientLines = listOf("beans"))),
                                ChatCard.Seasoning(AiRecipeDraft(name = "Smoky rub", type = RecipeType.SPICE_RUB, ingredientLines = listOf("paprika"))),
                                ChatCard.Compose("Korean"),
                            ),
                        ),
                    ),
                ),
            ),
        )

        listOf("What can I make?", "Here are a few ideas.", "Garlic chicken", "Chili beans", "Smoky rub", string(R.string.ask_sous_card_compose, "Korean"))
            .forEach { composeRule.onNodeWithText(it).assertIsDisplayed() }
        composeRule.onNodeWithText(string(R.string.ask_sous_starter_tonight)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.ask_sous_new_chat)).performClick()
        assertEquals(1, newChats)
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
