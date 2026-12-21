package com.asmahood.sous.ai.gemini

import android.util.Log
import com.asmahood.sous.ai.chatgpt.ChatGptPrompt
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlinx.coroutines.delay

/**
 * Debug builds only (#349): [FirebaseGeminiClient] with a one-shot delay before the next request,
 * so a device check can show an AI sheet's slow and retrying wait text without a really slow call.
 * Set it with AiDebugReceiver's `gemini_delay` extra (seconds). A delay longer than
 * [GeminiProvider.ATTEMPT_TIMEOUT] makes the first attempt time out and the retry go through.
 */
@Singleton
class DelayingGeminiClient @Inject constructor(private val client: FirebaseGeminiClient) : GeminiClient by client {

    @Volatile
    var nextDelay: Duration = Duration.ZERO

    override suspend fun generate(config: GeminiConfig, model: GeminiModel, prompt: ChatGptPrompt, shape: GeminiShape): String {
        val wait = nextDelay
        if (wait.isPositive()) {
            nextDelay = Duration.ZERO
            Log.d(FirebaseGeminiClient.TAG, "$shape: debug delay of $wait")
            delay(wait)
        }
        return client.generate(config, model, prompt, shape)
    }
}
