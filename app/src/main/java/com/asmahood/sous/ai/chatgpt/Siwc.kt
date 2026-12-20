package com.asmahood.sous.ai.chatgpt

import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * The pure parts of Sign in with ChatGPT's open-source flow: OAuth 2 authorization code with PKCE
 * (S256) and OpenID Connect, dynamic client registration on first sign-in, and a loopback redirect
 * to `http://127.0.0.1:<port>/auth/callback` served by the app. Free of Android so it can be unit tested.
 *
 * Every authorize request carries `ext_agent_host_id` (a per-install `urn:uuid:`), `resource` and a
 * `nonce`; `agent_name_hint` is sent only when registering. Once a client id has been issued it is
 * reused (with `id_token_hint` when there is one), so signing in again doesn't register a new client.
 */
object Siwc {
    const val ISSUER = "https://auth.openai.com"
    const val AUTHORIZE = "$ISSUER/api/accounts/authorize"
    const val TOKEN = "$ISSUER/api/accounts/oauth/token"
    const val REVOKE = "$ISSUER/api/accounts/oauth/revoke"
    const val JWKS = "$ISSUER/.well-known/jwks.json"
    const val API = "https://api.openai.com/v1"
    const val RESOURCE = API
    const val REGISTRATION_CLIENT_ID = "dynamic_agent_client"
    const val CALLBACK_PATH = "/auth/callback"
    const val PLAN_SCOPE = "chatgpt.tokens.use.direct"
    const val SCOPES = "openid profile email offline_access resource.invoke $PLAN_SCOPE"
    const val AGENT_NAME = "Sous"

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
        /** The last ID token, sent as `id_token_hint` when signing in again with a saved client. */
        val idTokenHint: String? = null,
    ) {
        val isRegistration get() = clientId == REGISTRATION_CLIENT_ID

        override fun toString() = "Attempt(<redacted>, registration=$isRegistration)"

        companion object {
            fun create(random: SecureRandom, port: Int, hostId: String, clientId: String?, idTokenHint: String?) = Attempt(
                verifier = randomToken(random, 64),
                state = randomToken(random),
                nonce = randomToken(random),
                redirectUri = redirectUri(port),
                hostId = hostId,
                clientId = clientId ?: REGISTRATION_CLIENT_ID,
                idTokenHint = idTokenHint.takeIf { clientId != null },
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
            a.idTokenHint?.let { add("id_token_hint" to it) }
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
        data class Code(val code: String, val clientId: String, val scope: String?) : Callback {
            override fun toString() = "Code(<redacted>)"
        }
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

    /** A token endpoint answer. Never printed: [toString] is redacted. */
    class Tokens(
        val accessToken: String,
        val refreshToken: String?,
        val idToken: String?,
        val expiresIn: Long?,
        val scope: String?,
        /** Epoch seconds before which a refresh is refused, when the server says. */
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

    /** The OAuth `error` code of an error body (`invalid_grant`), or null. */
    fun oauthError(body: String): String? = try {
        (json.parseToJsonElement(body).jsonObject["error"] as? JsonPrimitive)?.contentOrNull
    } catch (e: Exception) {
        null
    }

    fun hasPlanScope(scope: String?) = scope?.split(' ', '+')?.contains(PLAN_SCOPE) == true
}
