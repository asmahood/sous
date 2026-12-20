package com.asmahood.sous.ai.gemini

import com.asmahood.sous.ai.chatgpt.ChatGptPrompt

/** Which JSON shape a request asks Gemini for (AiDrafts.kt), enforced with a response schema. */
enum class GeminiShape { RECIPES, SUBSTITUTES }

/**
 * Sends one request to Gemini. [FirebaseGeminiClient] is the real one (Firebase AI Logic); tests use
 * a fake. Every failure is a [GeminiException] with a [GeminiException.Kind] the provider maps onto
 * availability and failures.
 */
interface GeminiClient {

    /** The model's reply text for [prompt], asked for in [shape]. Throws [GeminiException]. */
    suspend fun generate(config: GeminiConfig, prompt: ChatGptPrompt, shape: GeminiShape): String

    /**
     * This install's App Check debug secret, which Adam registers in the Firebase console so that
     * this phone (and only phones he registers) can use the project. Null when it can't be read.
     */
    suspend fun appCheckSecret(config: GeminiConfig): String?

    /** Forgets the Firebase app built from a config (after Remove setup). */
    fun reset()
}

/** A failed Gemini request, by [kind]. The message never carries the key or request text. */
class GeminiException(val kind: Kind, cause: Throwable? = null) : Exception(kind.name, cause) {

    enum class Kind {
        /** A per-minute limit; try again shortly. */
        QUOTA,

        /** A per-day limit; try again tomorrow. */
        QUOTA_DAILY,

        /** No connection. */
        OFFLINE,

        /** The service was busy, timed out or answered with a server error. */
        BUSY,

        /** The API key was refused: wrong key, or this app isn't allowed by its restrictions. */
        KEY_REFUSED,

        /** App Check refused this install: its debug secret isn't registered. */
        APP_CHECK_REFUSED,

        /** Firebase AI Logic or the Gemini Developer API isn't enabled on the project. */
        NOT_ENABLED,

        /** Gemini isn't offered where the phone is. */
        LOCATION,

        /** The request is over the model's window. */
        TOO_LONG,

        /** The prompt or the reply was blocked, or the reply stopped early or couldn't be read. */
        BAD_REPLY,

        /** Anything else. */
        OTHER,
    }
}
