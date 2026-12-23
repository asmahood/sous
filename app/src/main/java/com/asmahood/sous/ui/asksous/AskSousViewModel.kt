package com.asmahood.sous.ui.asksous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.R
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiRecipeDraft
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
import com.asmahood.sous.data.importer.ImportedRecipeEntry
import com.asmahood.sous.data.importer.ImportedRecipeStore
import com.asmahood.sous.engine.importer.ImportedRecipe
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.ai.trackWait
import com.asmahood.sous.ai.unavailableMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One message in the Ask Sous chat. */
sealed interface ChatMessage {
    /** What the user asked. */
    data class User(val text: String) : ChatMessage

    /**
     * Sous's answer: the [reply] as kept in the conversation (only the cards that are shown) and its
     * [cards] checked against the kitchen ([AskSousCards]).
     */
    data class Sous(val reply: ChatReply, val cards: List<AskCard> = emptyList()) : ChatMessage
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
 *
 * A reply's cards are checked against the kitchen once, when it arrives ([AskSousCards], #356);
 * cards that name nothing saved are dropped, from the conversation too. Save on a new recipe or a
 * rub, marinade, seasoning, glaze or dressing puts it in [ImportedRecipeStore] as its type, with
 * what it suits and source AI and emits the token on
 * [openForm], for the recipe form (#319 path) to review and save: saved recipes are the chat's
 * history.
 */
@HiltViewModel
class AskSousViewModel @Inject constructor(
    private val router: AiRouter,
    private val kitchen: KitchenContextBuilder,
    private val gemini: GeminiAccount,
    private val cards: AskSousCards,
    private val store: ImportedRecipeStore,
) : ViewModel() {

    private val _openForm = Channel<String>(Channel.BUFFERED)

    /** Emits an [ImportedRecipeStore] token when a card is saved: open the recipe form with it. */
    val openForm: Flow<String> = _openForm.receiveAsFlow()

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

    /**
     * Save on a new recipe or a seasoning card (#353 AC4, #367): to the recipe form, with source AI;
     * a seasoning card as its kind's type (a side's seasoning is a Spice rub) with what it suits.
     */
    fun onSave(card: AskCard) {
        val entry = when (card) {
            is AskCard.NewRecipe -> ImportedRecipeEntry(
                recipe = recipe(card.draft, card.portions, times = true),
                photoPath = null,
                type = card.type,
                cuisine = card.cuisine,
                source = RecipeSource.AI,
            )
            is AskCard.Seasoning -> ImportedRecipeEntry(
                recipe = recipe(card.draft, card.portions, times = false),
                photoPath = null,
                type = card.type,
                suits = card.suits.toSet(),
                cuisine = card.cuisine,
                source = RecipeSource.AI,
            )
            is AskCard.MyRecipe, is AskCard.Compose -> return
        }
        _openForm.trySend(store.put(entry))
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
        val answer = (result as? AiResult.Success)?.value?.let { reply ->
            // Without the kitchen the cards can't be checked, so the text shows alone.
            val checked = orNull { cards.resolve(reply) }.orEmpty()
            ChatMessage.Sous(reply.copy(cards = checked.map { it.card }), checked)
        }
        chat.update { now ->
            when (result) {
                is AiResult.Success -> now.copy(messages = now.messages + (answer ?: ChatMessage.Sous(result.value)), status = AskStatus.Idle)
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

        /** [draft] as an import for the form, at [portions]; its prep, cook and total times when [times]. */
        private fun recipe(draft: AiRecipeDraft, portions: Int, times: Boolean) = ImportedRecipe(
            name = draft.name.trim(),
            servings = portions,
            prepMinutes = draft.prepMinutes?.takeIf { times && it > 0 },
            cookMinutes = draft.cookMinutes?.takeIf { times && it > 0 },
            totalMinutes = draft.minutes?.takeIf { times && it > 0 },
            ingredientLines = draft.ingredientLines,
            steps = draft.steps.map { it.trim() }.filter { it.isNotEmpty() },
            imageUrl = null,
            sourceUrl = "",
            component = draft.component,
        )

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
