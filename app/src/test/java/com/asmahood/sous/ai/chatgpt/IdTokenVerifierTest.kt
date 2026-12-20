package com.asmahood.sous.ai.chatgpt

import com.asmahood.sous.testing.SousJUnitRunner
import java.security.KeyPairGenerator
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class IdTokenVerifierTest {

    private val jwt = JwtFixture()
    private var fetches = 0
    private var served = jwt.jwks
    private val verifier = IdTokenVerifier {
        fetches++
        served
    }

    private suspend fun check(token: String, now: Long = 1_000) = verifier.problem(token, "oaiapp_1", "n-1", now)

    @Test
    fun `a token signed by a JWKS key with the right claims passes`() = runTest {
        assertNull(check(jwt.token()))
        assertNull(check(jwt.token()))
        assertEquals(1, fetches)
    }

    @Test
    fun `a token signed by another key fails its signature`() = runTest {
        val other = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        assertEquals("signature", check(jwt.token(signWith = other)))
    }

    @Test
    fun `a tampered payload fails its signature`() = runTest {
        val parts = jwt.token().split('.')
        val forged = jwt.token(clientId = "oaiapp_evil").split('.')[1]
        assertEquals("signature", check("${parts[0]}.$forged.${parts[2]}"))
    }

    @Test
    fun `an unknown kid fetches the JWKS again once, then fails`() = runTest {
        assertNull(check(jwt.token()))
        val rotated = JwtFixture(kid = "k2")
        served = rotated.jwks
        assertNull(verifier.problem(rotated.token(), "oaiapp_1", "n-1", 1_000))
        assertEquals(2, fetches)
        assertEquals("unknown kid", check(jwt.token(kid = "k9")))
    }

    @Test
    fun `wrong issuer, audience, nonce or an expired token fail`() = runTest {
        assertEquals("iss", check(jwt.token(iss = "https://evil.example")))
        assertEquals("aud", check(jwt.token(clientId = "oaiapp_2")))
        assertEquals("nonce", check(jwt.token(nonce = "other")))
        assertEquals("exp", check(jwt.token(exp = 900), now = 1_000))
        // Within the clock skew allowance it still passes.
        assertNull(check(jwt.token(exp = 990), now = 1_000))
    }

    @Test
    fun `alg none and HS256 are refused before any key is used`() = runTest {
        assertEquals("alg", check(jwt.token(alg = "none")))
        assertEquals("alg", check(jwt.token(alg = "HS256")))
        assertEquals("not a JWT", check("abc"))
        assertEquals(0, fetches)
    }
}
