package com.asmahood.sous.ui.asksous

import com.asmahood.sous.R
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.AiProvider
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.AiWait
import com.asmahood.sous.ai.AiWaitHint
import com.asmahood.sous.ai.ChatCard
import com.asmahood.sous.ai.ChatReply
import com.asmahood.sous.ai.ChatRequest
import com.asmahood.sous.ai.ChatTurn
import com.asmahood.sous.ai.FakeAiProvider
import com.asmahood.sous.ai.KitchenContextBuilder
import com.asmahood.sous.ai.gemini.FakeGeminiAccount
import com.asmahood.sous.ai.gemini.GeminiAccount
import com.asmahood.sous.ai.gemini.GeminiState
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import com.asmahood.sous.ui.tags.FakeTagRepository
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import com.asmahood.sous.ui.today.kitchenState
import com.asmahood.sous.ui.today.recipe
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Ask Sous (#353 AC1, AC3, AC6, AC7): sending, follow-ups, waits, Cancel, the notice, errors and reasons. */
@RunWith(SousJUnitRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class AskSousViewModelTest {

    @get:Rule val main = MainDispatcherRule()

    private val provider = FakeAiProvider(name = "Gemini", kind = AiProvider.Kind.CLOUD, tasks = setOf(AiTask.CHAT))
    private val settings = FakeSettingsRepository(Settings())
    private val kitchen = FakeKitchenStateRepository()
    private val tags = FakeTagRepository()
    private val fakeGemini = FakeGeminiAccount(GeminiState.SetUp(accepted = false))

    /** Accepting the notice makes the provider available, as Gemini does. */
    private val gemini = object : GeminiAccount by fakeGemini {
        override suspend fun setAccepted(accepted: Boolean) {
            fakeGemini.setAccepted(accepted)
            if (accepted) provider.availability.value = AiAvailability.Available
        }
    }

    /** Created once Main is set (its scope reads Main when built). */
    private val viewModel by lazy {
        AskSousViewModel(AiRouter(settings, setOf(provider)), KitchenContextBuilder(kitchen, tags), gemini)
    }

    @Before
    fun setUp() {
        tags.cuisines.tryEmit(listOf(Cuisine(1, "Korean")))
        kitchen.state.value = kitchenState(emptyList(), others = listOf(recipe(9, "Old stew", RecipeType.MAIN)))
        provider.chatReply = AiResult.Success(ChatReply("Try the **stew**.", listOf(ChatCard.MyRecipe("Old stew"))))
    }

    private fun TestScope.collect() {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.state.collect {} }
    }

    private val state get() = viewModel.state.value

    private fun TestScope.send(text: String) {
        viewModel.onInputChange(text)
        viewModel.onSend()
        advanceUntilIdle()
    }

    @Test
    fun `a sent message is answered, with the conversation and the kitchen in the request`() = runTest(main.dispatcher) {
        collect()
        send("  What can I make?  ")

        assertEquals(
            listOf(ChatMessage.User("What can I make?"), ChatMessage.Sous(ChatReply("Try the **stew**.", listOf(ChatCard.MyRecipe("Old stew"))))),
            state.messages,
        )
        assertEquals(AskStatus.Idle, state.status)
        assertEquals("", viewModel.input)
        val request = provider.requests.single() as ChatRequest
        assertEquals(listOf(ChatTurn.user("What can I make?")), request.turns)
        assertEquals(listOf("Old stew"), request.kitchen.recipes.map { it.name })
        assertEquals(listOf("Korean"), request.kitchen.cuisines)
    }

    @Test
    fun `a follow-up sends the earlier answer with its cards (AC3)`() = runTest(main.dispatcher) {
        collect()
        send("What can I make?")
        send("Make it spicier")

        val request = provider.requests.last() as ChatRequest
        assertEquals(
            listOf(
                ChatTurn.user("What can I make?"),
                ChatTurn.assistant("Try the **stew**.\n[Card: my recipe Old stew]"),
                ChatTurn.user("Make it spicier"),
            ),
            request.turns,
        )
    }

    @Test
    fun `a starter chip sends its text and leaves the input alone`() = runTest(main.dispatcher) {
        collect()
        viewModel.onInputChange("half typed")
        viewModel.onStarter("Use up what's expiring")
        advanceUntilIdle()

        assertEquals(listOf(ChatTurn.user("Use up what's expiring")), (provider.requests.single() as ChatRequest).turns)
        assertEquals("half typed", viewModel.input)
    }

    @Test
    fun `blank text and a second send while asking are ignored`() = runTest(main.dispatcher) {
        collect()
        send("   ")
        assertTrue(state.messages.isEmpty())

        provider.gate = CompletableDeferred()
        send("First")
        send("Second")
        assertEquals(listOf(ChatMessage.User("First")), state.messages)
        assertEquals("Second", viewModel.input)
        assertEquals(1, provider.requests.size)
    }

    @Test
    fun `asking shows the model and the wait text, slow after 30 seconds`() = runTest(main.dispatcher) {
        collect()
        provider.gate = CompletableDeferred()
        viewModel.onInputChange("Hi")
        viewModel.onSend()
        runCurrent()
        assertEquals(AskStatus.Asking("Gemini", AiWaitHint.CLOUD), state.status)
        assertTrue(state.asking)

        advanceTimeBy(AiWait.SLOW_AFTER + 1.milliseconds)
        runCurrent()
        assertEquals(AskStatus.Asking("Gemini", AiWaitHint.SLOW), state.status)

        provider.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(AskStatus.Idle, state.status)
    }

    @Test
    fun `Cancel stops the request and gives the message back`() = runTest(main.dispatcher) {
        collect()
        send("What can I make?")
        provider.gate = CompletableDeferred()
        send("Something quicker")

        viewModel.onCancel()
        advanceUntilIdle()

        assertEquals(1, provider.cancelled)
        assertEquals(2, state.messages.size)
        assertEquals(AskStatus.Idle, state.status)
        assertEquals("Something quicker", viewModel.input)
    }

    @Test
    fun `a failure offers Try again, which asks again with the same conversation`() = runTest(main.dispatcher) {
        collect()
        provider.chatReply = AiResult.Failed(AiFailure.BadOutput)
        send("Hi")
        assertEquals(AskStatus.Failed, state.status)
        assertEquals(listOf(ChatMessage.User("Hi")), state.messages)

        provider.chatReply = AiResult.Success(ChatReply("Hello"))
        viewModel.onTryAgain()
        advanceUntilIdle()

        assertEquals(listOf(ChatMessage.User("Hi"), ChatMessage.Sous(ChatReply("Hello"))), state.messages)
        assertEquals(2, provider.requests.size)
        assertEquals(AskStatus.Idle, state.status)
    }

    @Test
    fun `a message sent after a failure joins the unanswered one in a single turn`() = runTest(main.dispatcher) {
        collect()
        provider.chatReply = AiResult.Failed(AiFailure.Error)
        send("Chicken ideas")
        send("Something quick")

        assertEquals(listOf(ChatTurn.user("Chicken ideas\nSomething quick")), (provider.requests.last() as ChatRequest).turns)
    }

    @Test
    fun `a provider error is a failure, not a crash`() = runTest(main.dispatcher) {
        collect()
        provider.throwing = IllegalStateException("boom")
        send("Hi")
        assertEquals(AskStatus.Failed, state.status)
    }

    @Test
    fun `a reason the question couldn't run shows with Try again`() = runTest(main.dispatcher) {
        collect()
        provider.chatReply = AiResult.Unavailable(AiAvailability.Unavailable(AiAvailability.Reason.Quota))
        send("Hi")
        assertEquals(AskStatus.Unavailable(R.string.ai_unavailable_quota), state.status)
    }

    @Test
    fun `AI off blocks the chat with a Settings fix and nothing is sent (AC7)`() = runTest(main.dispatcher) {
        settings.settings.value = Settings(aiEnabled = false)
        collect()
        advanceUntilIdle()

        assertEquals(R.string.ai_unavailable_off, state.blocked)
        assertTrue(state.settingsFix)
        assertTrue(provider.requests.isEmpty())
    }

    @Test
    fun `no cloud AI set up blocks the chat with a Settings fix (AC7)`() = runTest(main.dispatcher) {
        provider.availability.value = AiAvailability.Unavailable(AiAvailability.Reason.NotSetUp)
        collect()
        advanceUntilIdle()

        assertEquals(R.string.ai_unavailable_not_set_up, state.blocked)
        assertTrue(state.settingsFix)
    }

    @Test
    fun `out of quota blocks the chat without a Settings fix, and clears when it comes back (AC7)`() = runTest(main.dispatcher) {
        provider.availability.value = AiAvailability.Unavailable(AiAvailability.Reason.Quota)
        collect()
        advanceUntilIdle()
        assertEquals(R.string.ai_unavailable_quota, state.blocked)
        assertFalse(state.settingsFix)

        provider.availability.value = AiAvailability.Available
        advanceUntilIdle()
        assertNull(state.blocked)
    }

    @Test
    fun `the notice shows before anything is sent, and Turn on accepts it and asks`() = runTest(main.dispatcher) {
        provider.availability.value = AiAvailability.NeedsConsent
        collect()
        send("Hi")
        assertNull(state.blocked)
        assertTrue(state.notice)
        assertTrue(provider.requests.isEmpty())

        viewModel.onNoticeAccept()
        advanceUntilIdle()

        assertFalse(state.notice)
        assertEquals(GeminiState.SetUp(accepted = true), fakeGemini.state.value)
        assertEquals(1, provider.requests.size)
        assertEquals(2, state.messages.size)
    }

    @Test
    fun `Not now in the notice sends nothing and gives the message back`() = runTest(main.dispatcher) {
        provider.availability.value = AiAvailability.NeedsConsent
        collect()
        send("Hi")

        viewModel.onNoticeDismiss()
        advanceUntilIdle()

        assertFalse(state.notice)
        assertTrue(state.messages.isEmpty())
        assertEquals("Hi", viewModel.input)
        assertTrue(provider.requests.isEmpty())
    }

    @Test
    fun `New chat forgets the conversation and stops a running question (AC6)`() = runTest(main.dispatcher) {
        collect()
        send("What can I make?")
        provider.gate = CompletableDeferred()
        send("Something quicker")

        viewModel.onNewChat()
        advanceUntilIdle()

        assertTrue(state.messages.isEmpty())
        assertEquals(AskStatus.Idle, state.status)
        assertEquals(1, provider.cancelled)
    }
}
