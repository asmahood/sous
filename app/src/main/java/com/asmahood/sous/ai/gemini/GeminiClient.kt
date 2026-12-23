package com.asmahood.sous.ai.gemini

import com.asmahood.sous.ai.chatgpt.ChatGptPrompt

/** Which JSON shape a request asks Gemini for (AiDrafts.kt), enforced with a response schema. */
enum class GeminiShape { RECIPES, MEALS, SUBSTITUTES, CHAT, SEASONING_OPTIONS, COOK_PLAN }

/**
 * The free-tier Gemini models Sous chains (#352): each has its own daily allowance, so when one
 * reaches its limit the next is tried. All three take image input and JSON schema output
 * (firebase.google.com/docs/ai-logic/models: stable, billing not required, no shutdown date).
 */
enum class GeminiModel(val id: String, val label: String) {
    /** Free tier: 5 requests a minute, 20 a day; the best reader of printed pages. */
    FLASH_3_8("gemini-3.8-flash", "Gemini 3.8 Flash"),

    /** Free tier: 15 requests a minute, 500 a day. */
    FLASH_LITE_3_5("gemini-3.5-flash-lite", "Gemini 3.5 Flash Lite"),

    /** Free tier: 15 requests a minute, 500 a day. */
    FLASH_LITE_3_1("gemini-3.1-flash-lite", "Gemini 3.1 Flash Lite"),
}

/**
 * Sends one request to Gemini. [FirebaseGeminiClient] is the real one (Firebase AI Logic); tests use
 * a fake. Every failure is a [GeminiException] with a [GeminiException.Kind] the provider maps onto
 * availability and failures.
 */
interface GeminiClient {

    /** [model]'s reply text for [prompt], asked for in [shape]. Throws [GeminiException]. */
    suspend fun generate(config: GeminiConfig, model: GeminiModel, prompt: ChatGptPrompt, shape: GeminiShape): String

    /**
     * This install's App Check debug secret, to register in the project's Firebase console so that
     * this phone (and only phones registered there) can use the project. Null when it can't be read.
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
