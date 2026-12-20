package com.asmahood.sous.ai.chatgpt

import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Spike only (#340): the pure parts of Sign in with ChatGPT's open-source flow (OAuth PKCE + OIDC,
 * dynamic client registration, loopback redirect), kept free of Android so they can be unit tested.
 */
object Siwc {
    const val ISSUER = "https://auth.openai.com"
    const val AUTHORIZE = "$ISSUER/api/accounts/authorize"
    const val TOKEN = "$ISSUER/api/accounts/oauth/token"
    const val REVOKE = "$ISSUER/api/accounts/oauth/revoke"
    const val API = "https://api.openai.com/v1"
    const val RESOURCE = API
    const val REGISTRATION_CLIENT_ID = "dynamic_agent_client"
    const val CALLBACK_PATH = "/auth/callback"
    const val PLAN_SCOPE = "chatgpt.tokens.use.direct"
    const val SCOPES = "openid profile email offline_access resource.invoke $PLAN_SCOPE"
    const val AGENT_NAME = "Sous (debug spike)"

    private val b64url = Base64.getUrlEncoder().withoutPadding()

    fun randomToken(random: SecureRandom, bytes: Int = 32): String =
        b64url.encodeToString(ByteArray(bytes).also(random::nextBytes))

    /** RFC 7636 S256: base64url(SHA-256(ASCII(verifier))), no padding. */
    fun challenge(verifier: String): String =
        b64url.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    fun newHostId(): String = "urn:uuid:${UUID.randomUUID()}"

    fun redirectUri(port: Int) = "http://127.0.0.1:$port$CALLBACK_PATH"

    /** One sign-in attempt. [clientId] is [REGISTRATION_CLIENT_ID] on first registration. */
    data class Attempt(
        val verifier: String,
        val state: String,
        val nonce: String,
        val redirectUri: String,
        val hostId: String,
        val clientId: String = REGISTRATION_CLIENT_ID,
    ) {
        val isRegistration get() = clientId == REGISTRATION_CLIENT_ID

        companion object {
            fun create(random: SecureRandom, port: Int, hostId: String) = Attempt(
                verifier = randomToken(random, 64),
                state = randomToken(random),
                nonce = randomToken(random),
                redirectUri = redirectUri(port),
                hostId = hostId,
            )
        }
    }

    fun authorizeUrl(a: Attempt): String {
        val params = buildList {
            add("response_type" to "code")
            add("client_id" to a.clientId)
            if (a.isRegistration) add("agent_name_hint" to AGENT_NAME)
            add("ext_agent_host_id" to a.hostId)
            add("redirect_uri" to a.redirectUri)
            add("scope" to SCOPES)
            add("resource" to RESOURCE)
            add("state" to a.state)
            add("nonce" to a.nonce)
            add("code_challenge" to challenge(a.verifier))
            add("code_challenge_method" to "S256")
        }
        return "$AUTHORIZE?${form(params)}"
    }

    fun form(params: List<Pair<String, String>>): String =
        params.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }

    private fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8).replace("+", "%20")

    fun parseQuery(query: String): Map<String, String> = query.split('&').filter { it.isNotEmpty() }.associate { part ->
        val i = part.indexOf('=')
        val key = if (i < 0) part else part.substring(0, i)
        val value = if (i < 0) "" else part.substring(i + 1)
        URLDecoder.decode(key, Charsets.UTF_8) to URLDecoder.decode(value, Charsets.UTF_8)
    }

    sealed interface Callback {
        data class Code(val code: String, val clientId: String, val scope: String?) : Callback
        data class Error(val error: String, val description: String?) : Callback
        data class Invalid(val reason: String) : Callback
    }

    fun parseCallback(query: String, a: Attempt): Callback {
        val p = parseQuery(query)
        if (p["state"] != a.state) return Callback.Invalid("state mismatch")
        p["error"]?.let { return Callback.Error(it, p["error_description"]) }
        val code = p["code"]?.takeIf { it.isNotEmpty() } ?: return Callback.Invalid("no code")
        p["iss"]?.let { if (it != ISSUER) return Callback.Invalid("unexpected iss") }
        val clientId = p["client_id"]?.takeIf { it.isNotEmpty() }
            ?: if (a.isRegistration) return Callback.Invalid("registration returned no client_id") else a.clientId
        return Callback.Code(code, clientId, p["scope"])
    }

    fun tokenRequest(a: Attempt, code: String, clientId: String) = form(
        listOf(
            "grant_type" to "authorization_code",
            "client_id" to clientId,
            "code" to code,
            "code_verifier" to a.verifier,
            "redirect_uri" to a.redirectUri,
            "resource" to RESOURCE,
        ),
    )

    fun refreshRequest(clientId: String, refreshToken: String) = form(
        listOf(
            "grant_type" to "refresh_token",
            "client_id" to clientId,
            "refresh_token" to refreshToken,
            "resource" to RESOURCE,
        ),
    )

    fun revokeRequest(clientId: String, refreshToken: String) = form(
        listOf("token" to refreshToken, "token_type_hint" to "refresh_token", "client_id" to clientId),
    )

    class Tokens(
        val accessToken: String,
        val refreshToken: String?,
        val idToken: String?,
        val expiresIn: Long?,
        val scope: String?,
        val earliestRefreshAt: Long?,
    ) {
        override fun toString() = "Tokens(<redacted>)"
    }

    private val json = Json { ignoreUnknownKeys = true }

    fun parseTokens(body: String): Tokens {
        val o = json.parseToJsonElement(body).jsonObject
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
        return Tokens(
            accessToken = s("access_token") ?: error("no access_token"),
            refreshToken = s("refresh_token"),
            idToken = s("id_token"),
            expiresIn = (o["expires_in"] as? JsonPrimitive)?.longOrNull,
            scope = s("scope"),
            earliestRefreshAt = (o["earliest_refresh_at"] as? JsonPrimitive)?.longOrNull,
        )
    }

    /** The JWT payload, without checking the signature (the follow-up checks it against the JWKS). */
    fun jwtClaims(jwt: String): JsonObject {
        val payload = jwt.split('.').getOrNull(1) ?: error("not a JWT")
        return json.parseToJsonElement(String(Base64.getUrlDecoder().decode(payload))).jsonObject
    }

    /** Names of the ID-token checks that failed; empty when all pass. */
    fun idTokenProblems(claims: JsonObject, clientId: String, nonce: String, nowSeconds: Long): List<String> = buildList {
        if (claims["iss"]?.jsonPrimitive?.contentOrNull != ISSUER) add("iss")
        val aud = claims["aud"]
        val audOk = when (aud) {
            is JsonPrimitive -> aud.contentOrNull == clientId
            is JsonArray -> aud.any { (it as? JsonPrimitive)?.contentOrNull == clientId }
            else -> false
        }
        if (!audOk) add("aud")
        val exp = (claims["exp"] as? JsonPrimitive)?.longOrNull
        if (exp == null || exp <= nowSeconds) add("exp")
        if (claims["nonce"]?.jsonPrimitive?.contentOrNull != nonce) add("nonce")
    }

    fun hasPlanScope(scope: String?) = scope?.split(' ', '+')?.contains(PLAN_SCOPE) == true
}

/**
 * Server-sent events for a streamed Responses call. Feed it lines; it returns the event's JSON
 * `data` when a blank line ends an event.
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

/** Folds Responses stream events into text and an outcome. Success only at `response.completed`. */
class ResponsesStream {
    val text = StringBuilder()
    var outcome: Outcome? = null
        private set
    var usage: JsonObject? = null
        private set
    var events = 0
        private set

    sealed interface Outcome {
        data object Completed : Outcome
        data class Failed(val type: String, val code: String?, val message: String?) : Outcome
    }

    private val json = Json { ignoreUnknownKeys = true }

    /** Returns the text delta this event added, if any. */
    fun onData(data: String): String? {
        if (data == "[DONE]") return null
        events++
        val o = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return null
        val type = o["type"]?.jsonPrimitive?.contentOrNull ?: return null
        when (type) {
            "response.output_text.delta" -> {
                val delta = o["delta"]?.jsonPrimitive?.contentOrNull ?: return null
                text.append(delta)
                return delta
            }
            "response.completed" -> {
                usage = (o["response"] as? JsonObject)?.get("usage") as? JsonObject
                outcome = Outcome.Completed
            }
            "response.failed", "response.incomplete", "error" -> {
                val err = (o["response"] as? JsonObject)?.get("error") as? JsonObject
                    ?: o["error"] as? JsonObject
                    ?: o
                val incomplete = ((o["response"] as? JsonObject)?.get("incomplete_details") as? JsonObject)
                outcome = Outcome.Failed(
                    type = type,
                    code = (err["code"] as? JsonPrimitive)?.contentOrNull
                        ?: (incomplete?.get("reason") as? JsonPrimitive)?.contentOrNull,
                    message = (err["message"] as? JsonPrimitive)?.contentOrNull,
                )
            }
        }
        return null
    }

    /** Ends the stream: no `response.completed` means failure. */
    fun end(): Outcome = outcome ?: Outcome.Failed("eof", null, "stream ended without response.completed").also { outcome = it }
}

/** Scrubs anything token-, code- or account-like from a line before it is logged or shown. */
object Redact {
    private val rules = listOf(
        Regex("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]*") to "<jwt>",
        Regex("(?i)bearer\\s+\\S+") to "Bearer <redacted>",
        Regex("(?i)\\b(code|access_token|refresh_token|id_token|id_token_hint|code_verifier|code_challenge|token|state|nonce|client_id|ext_agent_host_id)=([^&\\s\"]+)") to "$1=<redacted>",
        Regex("(?i)\"(access_token|refresh_token|id_token|code|client_id|email|sub|account_id|user_id)\"\\s*:\\s*\"[^\"]*\"") to "\"$1\":\"<redacted>\"",
        Regex("oaiapp_[A-Za-z0-9_-]+") to "oaiapp_<redacted>",
        Regex("urn:uuid:[0-9a-fA-F-]+") to "urn:uuid:<redacted>",
        Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}") to "<email>",
        Regex("[A-Za-z0-9_-]{32,}") to "<redacted>",
    )

    operator fun invoke(s: String): String = rules.fold(s) { acc, (re, rep) -> re.replace(acc, rep) }
}
