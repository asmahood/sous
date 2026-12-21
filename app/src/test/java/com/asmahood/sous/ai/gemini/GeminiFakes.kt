package com.asmahood.sous.ai.gemini

import com.asmahood.sous.ai.chatgpt.ChatGptPrompt
import kotlin.time.Duration
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/** Values shaped like a real project's, none of them real. */
val TEST_CONFIG = GeminiConfig(
    projectId = "sous-test1",
    appId = "1:123456789012:android:0123456789abcdef",
    apiKey = "AIzaTestKeyTestKeyTestKeyTestKeyTest12",
)

/** A [GeminiClient] that answers from a queue: each entry returns the reply text or throws. */
class FakeGeminiClient : GeminiClient {

    class Call(val config: GeminiConfig, val model: GeminiModel, val prompt: ChatGptPrompt, val shape: GeminiShape)

    val calls = mutableListOf<Call>()
    private val replies = ArrayDeque<suspend () -> String>()
    var secret: String? = "debug-secret-1"
    var resets = 0

    fun reply(text: String) = apply { replies += { text } }

    fun fail(kind: GeminiException.Kind) = apply { replies += { throw GeminiException(kind) } }

    /** Answers [text] after [after], as a slow service would (virtual time in tests). */
    fun replyAfter(after: Duration, text: String) = apply {
        replies += {
            delay(after)
            text
        }
    }

    /** Never answers, as a stuck request would; only the caller's timeout or cancellation ends it. */
    fun hang() = apply { replies += { awaitCancellation() } }

    /** The models asked, in order. */
    val models: List<GeminiModel> get() = calls.map { it.model }

    override suspend fun generate(config: GeminiConfig, model: GeminiModel, prompt: ChatGptPrompt, shape: GeminiShape): String {
        calls += Call(config, model, prompt, shape)
        val next = replies.removeFirstOrNull() ?: error("no reply queued")
        return next()
    }

    override suspend fun appCheckSecret(config: GeminiConfig): String? = secret

    override fun reset() {
        resets++
    }
}

/** A [GeminiAccount] for Settings tests. */
class FakeGeminiAccount(initial: GeminiState = GeminiState.NotSetUp) : GeminiAccount {
    override val state = MutableStateFlow(initial)
    override val usage = MutableStateFlow(GeminiUsage())
    val setUps = mutableListOf<GeminiConfig>()
    var removes = 0
    var tests = 0

    override suspend fun setUp(config: GeminiConfig) {
        setUps += config
        val accepted = (state.value as? GeminiState.SetUp)?.accepted == true
        state.value = GeminiState.SetUp(accepted)
    }

    override suspend fun setAccepted(accepted: Boolean) {
        state.value = GeminiState.SetUp(accepted)
    }

    override suspend fun remove() {
        removes++
        state.value = GeminiState.NotSetUp
    }

    override suspend fun appCheckSecret(): String? = if (state.value is GeminiState.SetUp) "debug-secret-1" else null

    override suspend fun testCall(): String {
        tests++
        return "3 ideas"
    }
}
