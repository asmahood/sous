package com.asmahood.sous.ai.chatgpt

import java.math.BigInteger
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * Checks an ID token from the sign-in: an RS256 signature by a key in OpenAI's JWKS (matched by
 * `kid`), then `iss`, `aud` (the issued client id), `exp` (with [SKEW_SECONDS] of leeway) and `nonce`.
 * Any other `alg` is refused. The JWKS is cached and fetched again once when a `kid` isn't in it,
 * so a key rotation doesn't fail a sign-in.
 */
class IdTokenVerifier(
    /** Fetches the JWKS JSON ([Siwc.JWKS]). */
    private val fetchJwks: suspend () -> String,
) {
    private val mutex = Mutex()
    private var keys: Map<String, PublicKey>? = null

    /** The first check that failed, or null when the token is good. */
    suspend fun problem(idToken: String, clientId: String, nonce: String, nowSeconds: Long): String? {
        val parts = idToken.split('.')
        if (parts.size != 3) return "not a JWT"
        val header = decode(parts[0]) ?: return "header"
        val claims = decode(parts[1]) ?: return "claims"
        if (header.string("alg") != "RS256") return "alg"
        val kid = header.string("kid") ?: return "kid"
        val key = key(kid) ?: return "unknown kid"
        val signature = try {
            Base64.getUrlDecoder().decode(parts[2])
        } catch (e: IllegalArgumentException) {
            return "signature"
        }
        val ok = Signature.getInstance("SHA256withRSA").run {
            initVerify(key)
            update("${parts[0]}.${parts[1]}".toByteArray(Charsets.US_ASCII))
            runCatching { verify(signature) }.getOrDefault(false)
        }
        if (!ok) return "signature"
        return claimsProblem(claims, clientId, nonce, nowSeconds)
    }

    private suspend fun key(kid: String): PublicKey? = mutex.withLock {
        keys?.get(kid)?.let { return it }
        // Unknown or not yet fetched: fetch (again) once.
        keys = parseJwks(fetchJwks())
        keys?.get(kid)
    }

    companion object {
        /** Clock leeway for `exp`. */
        const val SKEW_SECONDS = 60L

        private val json = Json { ignoreUnknownKeys = true }

        internal fun claimsProblem(claims: JsonObject, clientId: String, nonce: String, nowSeconds: Long): String? {
            if (claims.string("iss") != Siwc.ISSUER) return "iss"
            val audOk = when (val aud = claims["aud"]) {
                is JsonPrimitive -> aud.contentOrNull == clientId
                is JsonArray -> aud.any { (it as? JsonPrimitive)?.contentOrNull == clientId }
                else -> false
            }
            if (!audOk) return "aud"
            val exp = (claims["exp"] as? JsonPrimitive)?.longOrNull
            if (exp == null || exp + SKEW_SECONDS <= nowSeconds) return "exp"
            if (claims.string("nonce") != nonce) return "nonce"
            return null
        }

        /** The RSA signing keys in a JWKS, by `kid`. */
        internal fun parseJwks(body: String): Map<String, PublicKey> {
            val list = json.parseToJsonElement(body).jsonObject["keys"] as? JsonArray ?: return emptyMap()
            val factory = KeyFactory.getInstance("RSA")
            return list.mapNotNull { it as? JsonObject }
                .filter { it.string("kty") == "RSA" && (it.string("use") ?: "sig") == "sig" }
                .mapNotNull { k ->
                    val kid = k.string("kid") ?: return@mapNotNull null
                    val n = k.string("n")?.let(::unsigned) ?: return@mapNotNull null
                    val e = k.string("e")?.let(::unsigned) ?: return@mapNotNull null
                    runCatching { kid to factory.generatePublic(RSAPublicKeySpec(n, e)) }.getOrNull()
                }
                .toMap()
        }

        private fun unsigned(b64: String): BigInteger? =
            runCatching { BigInteger(1, Base64.getUrlDecoder().decode(b64)) }.getOrNull()

        private fun decode(part: String): JsonObject? =
            runCatching { json.parseToJsonElement(String(Base64.getUrlDecoder().decode(part))).jsonObject }.getOrNull()

        private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
    }
}
