package com.asmahood.sous.ai.nano

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * A [NanoClient] for tests: [status] and [tokens] are set directly, each [generate] call takes the
 * next scripted answer (a String, null, or an exception to throw), and the download reports
 * whatever the test sends to [downloadEvents] until the test closes it.
 */
class FakeNanoClient(var status: Int = FeatureStatus.AVAILABLE) : NanoClient {

    /** When set, [status] throws this. */
    var statusError: Exception? = null

    var limit = 4000

    /** What [countTokens] reports for every prompt. */
    var tokens = 100

    /** The answers [generate] gives, in order; the last one repeats. */
    val answers = ArrayDeque<Any?>()

    val prompts = mutableListOf<NanoPrompt>()

    var downloadEvents = Channel<DownloadStatus>(Channel.UNLIMITED)
        private set

    var downloads = 0
        private set

    override suspend fun status(): Int {
        statusError?.let { throw it }
        return status
    }

    override fun download(): Flow<DownloadStatus> {
        downloads++
        return downloadEvents.receiveAsFlow()
    }

    /** A fresh download channel, for a second download after the first ended. */
    fun resetDownload() {
        downloadEvents = Channel(Channel.UNLIMITED)
    }

    override suspend fun tokenLimit(): Int = limit

    override suspend fun countTokens(prompt: String): Int = tokens

    override suspend fun generate(prompt: String, temperature: Float, maxOutputTokens: Int): String? {
        prompts += NanoPrompt(prompt, temperature, maxOutputTokens)
        val answer = if (answers.size > 1) answers.removeFirst() else answers.firstOrNull()
        if (answer is Exception) throw answer
        return answer as String?
    }
}
