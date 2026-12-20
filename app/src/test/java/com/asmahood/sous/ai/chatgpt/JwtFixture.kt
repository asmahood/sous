package com.asmahood.sous.ai.chatgpt

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64

/** Signs test ID tokens with an RSA key and serves the matching JWKS. */
class JwtFixture(val kid: String = "k1") {
    val keys: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private val b64 = Base64.getUrlEncoder().withoutPadding()

    val jwks: String
        get() {
            val public = keys.public as RSAPublicKey
            fun unsigned(n: java.math.BigInteger) = b64.encodeToString(n.toByteArray().dropWhile { it == 0.toByte() }.toByteArray())
            return """{"keys":[{"kty":"RSA","use":"sig","alg":"RS256","kid":"$kid",""" +
                """"n":"${unsigned(public.modulus)}","e":"${unsigned(public.publicExponent)}"}]}"""
        }

    fun token(
        clientId: String = "oaiapp_1",
        nonce: String = "n-1",
        exp: Long = 2_000_000_000,
        iss: String = Siwc.ISSUER,
        alg: String = "RS256",
        kid: String = this.kid,
        signWith: KeyPair = keys,
    ): String {
        val header = b64.encodeToString("""{"alg":"$alg","kid":"$kid","typ":"JWT"}""".toByteArray())
        val claims = b64.encodeToString(
            """{"iss":"$iss","aud":["$clientId"],"exp":$exp,"nonce":"$nonce","email":"cook@example.com"}""".toByteArray(),
        )
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(signWith.private)
            update("$header.$claims".toByteArray())
            sign()
        }
        return "$header.$claims.${b64.encodeToString(signature)}"
    }
}
