package com.asmahood.sous.ai.chatgpt

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Spike only (#340): runs Sign in with ChatGPT and one streamed Responses call. Tokens live in this
 * object for the life of the process and are never written anywhere; every log line goes through
 * [Redact].
 */
class SpikeSession private constructor(
    private val app: Context,
    io: CoroutineDispatcher,
) {
    data class State(
        val log: List<String> = emptyList(),
        val answer: String = "",
        val busy: Boolean = false,
        val listeningPort: Int? = null,
        val signedIn: Boolean = false,
        val model: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val scope = CoroutineScope(SupervisorJob() + io)
    private val random = SecureRandom()

    /** Per-host id; a shipped provider would persist it. In memory here, so each process registers anew. */
    private val hostId = Siwc.newHostId()
    private var tokens: Siwc.Tokens? = null
    private var clientId: String? = null
    private var server: LoopbackServer? = null
    private var job: Job? = null

    fun log(message: String) {
        val line = Redact(message)
        Log.i(TAG, line)
        _state.update { it.copy(log = (it.log + "${LocalTime.now().format(CLOCK)}  $line").takeLast(80)) }
    }

    /** Binds the listener and returns the authorize URL for the caller to open in a Custom Tab. */
    fun startSignIn(useService: Boolean): String {
        val port = listen(useService, SIGN_IN_TIMEOUT_MS) { query, attempt -> onSignInCallback(query, attempt!!) }
        val attempt = Siwc.Attempt.create(random, port, hostId).let { a -> clientId?.let { a.copy(clientId = it) } ?: a }
        pending = attempt
        log("Sign-in: listening on 127.0.0.1:$port (service=$useService, registration=${attempt.isRegistration})")
        return Siwc.authorizeUrl(attempt)
    }

    /** Binds the listener for a fake redirect sent from adb; returns a neutral page to open. */
    fun startSelfTest(useService: Boolean): String {
        val port = listen(useService, SELF_TEST_TIMEOUT_MS) { query, _ ->
            log("Self-test: callback received, query keys=${Siwc.parseQuery(query).keys}")
        }
        log("Self-test: listening on 127.0.0.1:$port (service=$useService); send GET ${Siwc.CALLBACK_PATH}?error=self_test")
        return "https://developers.openai.com/siwc"
    }

    @Volatile private var pending: Siwc.Attempt? = null

    private fun listen(
        useService: Boolean,
        timeoutMs: Int,
        onQuery: suspend (String, Siwc.Attempt?) -> Unit,
    ): Int {
        job?.cancel()
        server?.close()
        val s = LoopbackServer().also { server = it }
        _state.update { it.copy(listeningPort = s.port, busy = true) }
        if (useService) LoopbackService.start(app)
        job = scope.launch {
            val started = SystemClock.elapsedRealtime()
            try {
                val query = runInterruptible { s.awaitCallback(timeoutMs) { CALLBACK_PAGE } }
                val waited = (SystemClock.elapsedRealtime() - started) / 1000
                if (query == null) {
                    log("Listener: no callback after ${waited}s (timeout or closed)")
                } else {
                    log("Listener: callback after ${waited}s")
                    bringToFront()
                    onQuery(query, pending)
                }
            } catch (e: Exception) {
                log("Listener failed: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                s.close()
                if (useService) LoopbackService.stop(app)
                _state.update { it.copy(listeningPort = null, busy = false) }
            }
        }
        return s.port
    }

    fun cancel() {
        job?.cancel()
        server?.close()
        log("Cancelled")
    }

    private fun bringToFront() {
        try {
            app.startActivity(
                Intent(app, ChatGptSpikeActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
                ),
            )
            log("Asked to bring the spike screen to the front")
        } catch (e: Exception) {
            log("Bring to front failed: ${e.javaClass.simpleName}")
        }
    }

    private suspend fun onSignInCallback(query: String, attempt: Siwc.Attempt) {
        when (val cb = Siwc.parseCallback(query, attempt)) {
            is Siwc.Callback.Invalid -> log("Callback rejected: ${cb.reason}; keys=${Siwc.parseQuery(query).keys}")
            is Siwc.Callback.Error -> log("Callback error: ${cb.error} ${cb.description.orEmpty()}")
            is Siwc.Callback.Code -> {
                log("Callback OK: code received, client_id ${if (cb.clientId.startsWith("oaiapp_")) "oaiapp_…" else "other form"}, scope=${cb.scope}")
                exchange(attempt, cb)
            }
        }
    }

    private suspend fun exchange(attempt: Siwc.Attempt, cb: Siwc.Callback.Code) {
        val started = SystemClock.elapsedRealtime()
        val res = post(Siwc.TOKEN, Siwc.tokenRequest(attempt, cb.code, cb.clientId))
        log("Token exchange: HTTP ${res.status} in ${SystemClock.elapsedRealtime() - started} ms")
        if (res.status != 200) {
            log("Token exchange body: ${res.body.take(400)}")
            return
        }
        val t = Siwc.parseTokens(res.body)
        tokens = t
        clientId = cb.clientId
        log(
            "Tokens in memory: access=${t.accessToken.isNotEmpty()}, refresh=${t.refreshToken != null}, " +
                "id=${t.idToken != null}, expires_in=${t.expiresIn}, earliest_refresh_at set=${t.earliestRefreshAt != null}",
        )
        log("Granted scope: ${t.scope}; plan scope present=${Siwc.hasPlanScope(t.scope)}")
        t.idToken?.let { id ->
            val problems = runCatching {
                Siwc.idTokenProblems(Siwc.jwtClaims(id), cb.clientId, attempt.nonce, System.currentTimeMillis() / 1000)
            }.getOrElse { listOf("decode: ${it.javaClass.simpleName}") }
            log("ID token checks (iss, aud, exp, nonce; signature not checked): ${if (problems.isEmpty()) "all pass" else "failed $problems"}")
        }
        _state.update { it.copy(signedIn = true) }
        runTestCall()
    }

    fun testCall() {
        scope.launch { runTestCall() }
    }

    private suspend fun runTestCall() {
        val t = tokens ?: return log("Not signed in")
        _state.update { it.copy(busy = true, answer = "") }
        try {
            val model = state.value.model ?: pickModel(t) ?: return
            _state.update { it.copy(model = model) }
            stream(t, model)
        } catch (e: Exception) {
            log("Test call failed: ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            _state.update { it.copy(busy = false) }
        }
    }

    private fun pickModel(t: Siwc.Tokens): String? {
        val res = request("GET", "${Siwc.API}/models", t.accessToken, null)
        log("GET /v1/models: HTTP ${res.status}; ${interestingHeaders(res.headers)}")
        if (res.status != 200) {
            log("Models body: ${res.body.take(400)}")
            return null
        }
        val root = Json.parseToJsonElement(res.body).jsonObject
        val list = (root["models"] ?: root["data"]) as? JsonArray ?: JsonArray(emptyList())
        val listed = list.mapNotNull { it as? JsonObject }.filter {
            val vis = (it["visibility"] as? JsonPrimitive)?.contentOrNull
            vis == null || vis == "list"
        }
        val slugs = listed.mapNotNull { ((it["slug"] ?: it["id"]) as? JsonPrimitive)?.contentOrNull }
        log("Models listed (${slugs.size} of ${list.size}): ${slugs.joinToString()}")
        return slugs.firstOrNull().also { log("Using model: $it") }
    }

    private fun stream(t: Siwc.Tokens, model: String) {
        val body = buildJsonObject {
            put("model", model)
            put("instructions", "You are a concise cooking assistant.")
            put(
                "input",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("content", "Suggest one quick side dish using carrots and honey, in two sentences.")
                        },
                    )
                },
            )
            put("store", false)
            put("stream", true)
        }.toString()
        val started = SystemClock.elapsedRealtime()
        val conn = open("POST", "${Siwc.API}/responses", t.accessToken).apply {
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "text/event-stream")
            doOutput = true
            outputStream.use { it.write(body.toByteArray()) }
        }
        try {
            val status = conn.responseCode
            log("POST /v1/responses: HTTP $status after ${SystemClock.elapsedRealtime() - started} ms; ${interestingHeaders(conn.headerFields)}")
            if (status != 200) {
                log("Responses error body: ${(conn.errorStream ?: conn.inputStream).bufferedReader().use { it.readText() }.take(600)}")
                return
            }
            val sse = SseReader()
            val stream = ResponsesStream()
            var firstToken: Long? = null
            conn.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    val data = sse.feed(line) ?: continue
                    val delta = stream.onData(data) ?: continue
                    if (firstToken == null) firstToken = SystemClock.elapsedRealtime() - started
                    _state.update { it.copy(answer = it.answer + delta) }
                }
            }
            sse.finish()?.let(stream::onData)
            val outcome = stream.end()
            log(
                "Stream ended: $outcome; events=${stream.events}, first text after ${firstToken} ms, " +
                    "total ${SystemClock.elapsedRealtime() - started} ms, chars=${stream.text.length}, usage=${stream.usage}",
            )
            log("Answer: ${stream.text}")
        } finally {
            conn.disconnect()
        }
    }

    fun refresh() {
        scope.launch {
            val t = tokens
            val id = clientId
            if (t?.refreshToken == null || id == null) return@launch log("Nothing to refresh")
            val res = post(Siwc.TOKEN, Siwc.refreshRequest(id, t.refreshToken))
            log("Refresh: HTTP ${res.status}")
            if (res.status == 200) {
                val n = Siwc.parseTokens(res.body)
                tokens = n
                log("Refreshed: new access=${n.accessToken != t.accessToken}, refresh rotated=${n.refreshToken != null && n.refreshToken != t.refreshToken}, expires_in=${n.expiresIn}")
            } else {
                log("Refresh body: ${res.body.take(400)}")
            }
        }
    }

    fun signOut() {
        scope.launch {
            val t = tokens
            val id = clientId
            if (t?.refreshToken != null && id != null) {
                val res = post(Siwc.REVOKE, Siwc.revokeRequest(id, t.refreshToken))
                log("Revoke refresh token: HTTP ${res.status}")
            }
            tokens = null
            _state.update { it.copy(signedIn = false, answer = "", model = null) }
            log("Signed out; tokens cleared from memory (the registered client stays in ChatGPT settings)")
        }
    }

    // ---- HTTP ----

    private class Response(val status: Int, val headers: Map<String?, List<String>>, val body: String)

    private fun post(url: String, form: String): Response = request("POST", url, null, form)

    private fun request(method: String, url: String, bearer: String?, form: String?): Response {
        val conn = open(method, url, bearer)
        return try {
            if (form != null) {
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                conn.doOutput = true
                conn.outputStream.use { it.write(form.toByteArray()) }
            }
            val status = conn.responseCode
            val body = (if (status >= 400) conn.errorStream else conn.inputStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            Response(status, conn.headerFields, body)
        } finally {
            conn.disconnect()
        }
    }

    private fun open(method: String, url: String, bearer: String?) = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = 15_000
        readTimeout = 120_000
        setRequestProperty("Accept", "application/json")
        bearer?.let { setRequestProperty("Authorization", "Bearer $it") }
    }

    private fun interestingHeaders(headers: Map<String?, List<String>>): String = headers.entries
        .filter { (k, _) -> k != null && INTERESTING.containsMatchIn(k) }
        .joinToString { (k, v) -> "$k=${v.joinToString(",")}" }
        .ifEmpty { "no limit headers" }

    companion object {
        private const val TAG = "ChatGptSpike"
        private const val SIGN_IN_TIMEOUT_MS = 5 * 60_000
        private const val SELF_TEST_TIMEOUT_MS = 3 * 60_000
        private val CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss")
        private val INTERESTING = Regex("(?i)ratelimit|retry-after|request-id|openai-|codex|usage|plan")
        private const val CALLBACK_PAGE =
            "<!doctype html><meta name=viewport content='width=device-width'><title>Sous</title>" +
                "<body style='font-family:sans-serif;padding:2em'><h2>Back to Sous</h2>" +
                "<p>You can close this tab and return to Sous.</p></body>"

        @Volatile private var instance: SpikeSession? = null

        fun get(context: Context): SpikeSession = instance ?: synchronized(this) {
            instance ?: SpikeSession(context.applicationContext, Dispatchers.IO).also { instance = it }
        }
    }
}
