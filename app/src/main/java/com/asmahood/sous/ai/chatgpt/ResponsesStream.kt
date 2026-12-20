package com.asmahood.sous.ai.chatgpt

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Server-sent events for a streamed Responses call. Feed it lines; it returns the event's `data`
 * when a blank line ends an event.
 */
class SseReader {
    private val data = StringBuilder()

    fun feed(line: String): String? {
        if (line.isEmpty()) {
            if (data.isEmpty()) return null
            return data.toString().also { data.clear() }
        }
        if (line.startsWith("data:")) {
            if (data.isNotEmpty()) data.append('\n')
            data.append(line.removePrefix("data:").removePrefix(" "))
        }
        return null
    }

    /** Whatever event was left unterminated when the stream ended. */
    fun finish(): String? = data.takeIf { it.isNotEmpty() }?.toString()?.also { data.clear() }
}

/**
 * Folds Responses stream events into text and an outcome. Success only at `response.completed`,
 * which also names the model that served the request.
 */
class ResponsesStream {
    val text = StringBuilder()
    var outcome: Outcome? = null
        private set

    /** The model that answered, from `response.completed` (or `response.created`). */
    var servedModel: String? = null
        private set

    sealed interface Outcome {
        data object Completed : Outcome
        data class Failed(val type: String, val code: String?, val message: String?) : Outcome
    }

    private val json = Json { ignoreUnknownKeys = true }

    fun onData(data: String) {
        if (data == "[DONE]") return
        val o = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return
        val type = (o["type"] as? JsonPrimitive)?.contentOrNull ?: return
        val response = o["response"] as? JsonObject
        (response?.get("model") as? JsonPrimitive)?.contentOrNull?.let { servedModel = it }
        when (type) {
            "response.output_text.delta" -> (o["delta"] as? JsonPrimitive)?.contentOrNull?.let { text.append(it) }
            "response.completed" -> outcome = Outcome.Completed
            "response.failed", "response.incomplete", "error" -> {
                val err = response?.get("error") as? JsonObject ?: o["error"] as? JsonObject ?: o
                val incomplete = response?.get("incomplete_details") as? JsonObject
                outcome = Outcome.Failed(
                    type = type,
                    code = (err["code"] as? JsonPrimitive)?.contentOrNull
                        ?: incomplete?.get("reason")?.jsonPrimitive?.contentOrNull,
                    message = (err["message"] as? JsonPrimitive)?.contentOrNull,
                )
            }
        }
    }

    /** Ends the stream: no `response.completed` means failure. */
    fun end(): Outcome = outcome ?: Outcome.Failed("eof", null, "stream ended without response.completed").also { outcome = it }
}
