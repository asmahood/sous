package com.asmahood.sous.ui.asksous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.R
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.AiWait
import com.asmahood.sous.ai.AiWaitHint
import com.asmahood.sous.ai.ChatReply
import com.asmahood.sous.ai.ChatRequest
import com.asmahood.sous.ai.ChatTurn
import com.asmahood.sous.ai.KitchenContextBuilder
import com.asmahood.sous.ai.gemini.GeminiAccount
import com.asmahood.sous.ai.trackWait
import com.asmahood.sous.ai.unavailableMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One message in the Ask Sous chat. */
sealed interface ChatMessage {
    /** What the user asked. */
    data class User(val text: String) : ChatMessage

    /** Sous's answer: text and cards. */
    data class Sous(val reply: ChatReply) : ChatMessage
}

/** Where the latest question stands. */
sealed interface AskStatus {
    /** Nothing running; the last message, if any, is answered. */
    data object Idle : AskStatus

    /** The question is running; [model] answers (null until known), [hint] is the wait text (#349). */
    data class Asking(val model: String?, val hint: AiWaitHint = AiWaitHint.CLOUD) : AskStatus

    /** The question got nothing usable; Try again. */
    data object Failed : AskStatus

    /** The question couldn't run, for [reason] (a string resource, null when there's no better word); Try again. */
    data class Unavailable(val reason: Int?) : AskStatus
}

/**
 * The Ask Sous screen: the [messages] so far, the [status] of the latest question, and whether
 * Gemini's data [notice] is showing. [blocked] is set when the chat
 * can't run at all (#353 AC7): the reason to show instead of the input (a string resource);
 * [settingsFix] says Settings can fix it.
 */
data class AskSousUiState(
    val messages: List<ChatMessage> = emptyList(),
    val status: AskStatus = AskStatus.Idle,
    val notice: Boolean = false,
    val blocked: Int? = null,
    val settingsFix: Boolean = false,
) {
    val asking: Boolean get() = status is AskStatus.Asking
}

/**
 * Runs Ask Sous (#353 AC1, AC3, AC6, AC7), the cooking chat.
 *
 * The conversation lives only in this ViewModel, which belongs to the screen's back-stack entry: it
 * survives rotation and is forgotten when the screen closes. Nothing is written to Room, DataStore,
 * a backup or an export. New chat clears it.
 *
 * Send adds the user's message and asks [AiRouter.chat] with the whole conversation (Sous's answers
 * as [ChatReply.asTurn], so follow-ups can refer to its cards) and the kitchen now
 * ([KitchenContextBuilder]). While it runs the screen shows the model and the shared wait text;
 * Cancel stops it, takes the unanswered message back out and puts its text back in the input. When
 * Gemini's one-time notice isn't accepted ([AiAvailability.NeedsConsent]) the notice shows first:
 * Turn on accepts it and asks; Not now sends nothing and gives the text back. A failure or a reason
 * the request couldn't run offers Try again with the same conversation. When the chat can't run at
 * all, [AskSousUiState.blocked] says why and nothing can be sent.
 */
@HiltViewModel
class AskSousViewModel @Inject constructor(
    private val router: AiRouter,
    private val kitchen: KitchenContextBuilder,
    private val gemini: GeminiAccount,
) : ViewModel() {

    private val chat = MutableStateFlow(AskSousUiState())

    private val availability = router.availability(AiTask.CHAT)

    val state: StateFlow<AskSousUiState> = combine(chat, availability.map { it.blocking() }) { chat, blocking ->
        chat.copy(blocked = blocking?.first, settingsFix = blocking?.second == true)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), chat.value)

    private var job: Job? = null

    /**
     * The text being typed. Snapshot state, not part of [state], so the text field reads back each
     * edit at once: going through the flow, fast typing could drop or reorder characters.
     */
    var input by mutableStateOf("")
        private set

    fun onInputChange(text: String) {
        input = text
    }

    /** Sends what's typed. */
    fun onSend() {
        if (send(input)) input = ""
    }

    /** Sends a starter chip's [text], leaving what's typed alone. */
    fun onStarter(text: String) {
        send(text)
    }

    private fun send(text: String): Boolean {
        val asked = text.trim()
        if (asked.isEmpty() || job?.isActive == true) return false
        chat.update { it.copy(messages = it.messages + ChatMessage.User(asked), status = AskStatus.Idle) }
        job = viewModelScope.launch {
            if (availability.first() == AiAvailability.NeedsConsent) {
                chat.update { it.copy(notice = true) }
            } else {
                ask()
            }
        }
        return true
    }

    /** Try again after a failure or a reason the question couldn't run: asks with the same conversation. */
    fun onTryAgain() {
        if (job?.isActive == true || chat.value.messages.lastOrNull() !is ChatMessage.User) return
        job = viewModelScope.launch { ask() }
    }

    /** Cancel on a running question: stops it and gives the unanswered message back. */
    fun onCancel() {
        job?.cancel()
        job = null
        takeBackUnanswered()
    }

    /** Turn on in Gemini's notice: accepts it (as in Settings > AI) and asks. */
    fun onNoticeAccept() {
        chat.update { it.copy(notice = false) }
        job?.cancel()
        job = viewModelScope.launch {
            gemini.setAccepted(true)
            ask()
        }
    }

    /** Not now in Gemini's notice: nothing is sent; the message goes back to the input. */
    fun onNoticeDismiss() {
        job?.cancel()
        job = null
        chat.update { it.copy(notice = false) }
        takeBackUnanswered()
    }

    /** New chat: stops a running question and forgets the conversation. */
    fun onNewChat() {
        job?.cancel()
        job = null
        chat.update { it.copy(messages = emptyList(), status = AskStatus.Idle, notice = false) }
    }

    private suspend fun ask() {
        chat.update { it.copy(status = AskStatus.Asking(model = null)) }
        val start = AiWait(orNull { answeringModel() }, cloud = true)
        val result = orNull {
            trackWait(start, ::showWait) {
                router.chat(ChatRequest(turns(chat.value.messages), kitchen.build()))
            }
        }
        chat.update { now ->
            when (result) {
                is AiResult.Success -> now.copy(messages = now.messages + ChatMessage.Sous(result.value), status = AskStatus.Idle)
                is AiResult.Unavailable -> if (result.availability == AiAvailability.NeedsConsent) {
                    now.copy(status = AskStatus.Idle, notice = true)
                } else {
                    now.copy(status = AskStatus.Unavailable(result.availability.unavailableMessage()))
                }
                is AiResult.Failed, null -> now.copy(status = AskStatus.Failed)
            }
        }
    }

    private fun showWait(wait: AiWait) {
        chat.update { now ->
            val asking = now.status as? AskStatus.Asking ?: return@update now
            now.copy(status = asking.copy(model = wait.model ?: asking.model, hint = wait.hint))
        }
    }

    /** Removes the trailing unanswered messages; their text goes back to the input when it's empty. */
    private fun takeBackUnanswered() {
        val messages = chat.value.messages
        val unanswered = messages.takeLastWhile { it is ChatMessage.User }.map { (it as ChatMessage.User).text }
        chat.update { it.copy(messages = it.messages.dropLast(unanswered.size), status = AskStatus.Idle) }
        if (unanswered.isNotEmpty() && input.isBlank()) input = unanswered.joinToString("\n")
    }

    /** The name of the model that answers chats now ("Gemini"); null when none can. */
    private suspend fun answeringModel(): String? = router.providers().first().firstOrNull {
        AiTask.CHAT in it.provider.tasks && it.availability == AiAvailability.Available
    }?.provider?.name

    private suspend fun <T> orNull(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    internal companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        /**
         * The conversation as turns: Sous's answers with their cards ([ChatReply.asTurn]), and the
         * user's messages in a row (one sent after a failure) joined into one turn, so turns alternate.
         */
        fun turns(messages: List<ChatMessage>): List<ChatTurn> = buildList {
            messages.forEach { message ->
                when (message) {
                    is ChatMessage.Sous -> add(message.reply.asTurn())
                    is ChatMessage.User -> {
                        val last = lastOrNull()
                        if (last?.role == ChatTurn.Role.USER) {
                            set(lastIndex, ChatTurn.user(last.text + "\n" + message.text))
                        } else {
                            add(ChatTurn.user(message.text))
                        }
                    }
                }
            }
        }

        /** Why the chat can't run at all, and whether Settings can fix it; null when it can (or can once the notice is accepted). */
        fun AiAvailability.blocking(): Pair<Int, Boolean>? = when (this) {
            AiAvailability.Available, AiAvailability.NeedsConsent -> null
            else -> (unavailableMessage() ?: R.string.ask_sous_unavailable) to settingsFixes()
        }

        private fun AiAvailability.settingsFixes(): Boolean = when (this) {
            AiAvailability.NeedsDownload, is AiAvailability.Downloading -> true
            is AiAvailability.Unavailable -> reason in setOf(
                AiAvailability.Reason.Off,
                AiAvailability.Reason.NotSetUp,
                AiAvailability.Reason.NotSignedIn,
            )
            else -> false
        }
    }
}
