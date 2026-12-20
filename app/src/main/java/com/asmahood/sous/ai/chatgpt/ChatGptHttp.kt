package com.asmahood.sous.ai.chatgpt

import com.asmahood.sous.di.IoDispatcher
import java.io.IOException
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible

/** One request to OpenAI. [body] is sent as [contentType] when given. Never printed with its headers. */
class HttpRequest(
    val method: String,
    val url: String,
    val bearer: String? = null,
    val body: String? = null,
    val contentType: String? = null,
    val accept: String = "application/json",
) {
    override fun toString() = "$method $url"
}

/** An answer: [status], lower-cased header names and the body (empty for a stream that was read). */
class HttpResponse(val status: Int, val headers: Map<String, String>, val body: String) {
    override fun toString() = "HTTP $status"
}

/**
 * The HTTP Sous's ChatGPT code speaks: plain requests, and a streamed one read line by line.
 * Network failures throw [IOException]; any status is returned as it is. Tests pass a fake.
 */
interface ChatGptHttp {
    suspend fun send(request: HttpRequest): HttpResponse

    /**
     * Sends [request]. On a 2xx, each body line goes to [onLine] and the body returned is empty;
     * otherwise the error body is returned.
     */
    suspend fun stream(request: HttpRequest, onLine: (String) -> Unit): HttpResponse
}

/**
 * [ChatGptHttp] over [HttpsURLConnection], HTTPS only, on the IO dispatcher, with timeouts, no
 * cookies and no cache. Nothing here is logged.
 */
@Singleton
class HttpsChatGptHttp @Inject constructor(
    @IoDispatcher private val io: CoroutineDispatcher,
) : ChatGptHttp {

    override suspend fun send(request: HttpRequest): HttpResponse = runInterruptible(io) {
        val conn = open(request)
        try {
            val status = conn.responseCode
            val body = (if (status >= 400) conn.errorStream else conn.inputStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            HttpResponse(status, headers(conn), body)
        } finally {
            conn.disconnect()
        }
    }

    override suspend fun stream(request: HttpRequest, onLine: (String) -> Unit): HttpResponse {
        val context = currentCoroutineContext()
        return runInterruptible(io) {
            val conn = open(request)
            try {
                val status = conn.responseCode
                if (status !in 200..299) {
                    val body = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    return@runInterruptible HttpResponse(status, headers(conn), body)
                }
                conn.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        context.ensureActive()
                        onLine(line)
                    }
                }
                HttpResponse(status, headers(conn), "")
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun open(request: HttpRequest): HttpsURLConnection {
        val url = URL(request.url)
        if (url.protocol != "https") throw IOException("https only")
        return (url.openConnection() as HttpsURLConnection).apply {
            requestMethod = request.method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            useCaches = false
            instanceFollowRedirects = false
            setRequestProperty("Accept", request.accept)
            request.bearer?.let { setRequestProperty("Authorization", "Bearer $it") }
            request.body?.let { body ->
                setRequestProperty("Content-Type", request.contentType ?: "application/json")
                doOutput = true
                outputStream.use { it.write(body.toByteArray()) }
            }
        }
    }

    private fun headers(conn: HttpsURLConnection): Map<String, String> = conn.headerFields
        .filterKeys { it != null }
        .map { (k, v) -> k!!.lowercase() to v.joinToString(",") }
        .toMap()

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        /** Long enough for a photo import's answer to start streaming. */
        const val READ_TIMEOUT_MS = 120_000
    }
}
