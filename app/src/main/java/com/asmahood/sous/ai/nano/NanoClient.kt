package com.asmahood.sous.ai.nano

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

/**
 * The few calls [GeminiNanoProvider] makes on the on-device model, so tests can use a fake.
 * Failures are thrown as ML Kit's `GenAiException`, which the provider maps.
 */
interface NanoClient {

    /** One of ML Kit's [FeatureStatus] values. */
    suspend fun status(): Int

    /** Starts (or attaches to) the model download and reports its progress. */
    fun download(): Flow<DownloadStatus>

    /** The most tokens a request may hold. */
    suspend fun tokenLimit(): Int

    suspend fun countTokens(prompt: String): Int

    /** The model's answer to [prompt], or null when it gave none. */
    suspend fun generate(prompt: String, temperature: Float, maxOutputTokens: Int): String?
}

/** [NanoClient] over ML Kit's GenAI Prompt API (Gemini Nano through AICore). */
@Singleton
class MlKitNanoClient @Inject constructor() : NanoClient {

    // Created on first use, so the app doesn't bind to AICore until AI is needed.
    private val model: GenerativeModel by lazy { Generation.getClient() }

    override suspend fun status(): Int = model.checkStatus()

    override fun download(): Flow<DownloadStatus> = model.download()

    override suspend fun tokenLimit(): Int = model.getTokenLimit()

    override suspend fun countTokens(prompt: String): Int =
        model.countTokens(generateContentRequest(TextPart(prompt)) {}).totalTokens

    override suspend fun generate(prompt: String, temperature: Float, maxOutputTokens: Int): String? {
        val request = generateContentRequest(TextPart(prompt)) {
            this.temperature = temperature
            this.maxOutputTokens = maxOutputTokens
        }
        return model.generateContent(request).candidates.firstOrNull()?.text
    }
}
