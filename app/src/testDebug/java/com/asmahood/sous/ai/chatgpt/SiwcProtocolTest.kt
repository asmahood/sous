package com.asmahood.sous.ai.chatgpt

import com.asmahood.sous.testing.SousJUnitRunner
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class SiwcProtocolTest {

    private val attempt = Siwc.Attempt(
        verifier = "dBjftJeZ4CVP-mJ92K9GoTrpQYvmgaSy2zrb2KlBHBo",
        state = "st-1",
        nonce = "n-1",
        redirectUri = Siwc.redirectUri(4321),
        hostId = "urn:uuid:00000000-0000-4000-8000-000000000000",
    )

    @Test
    fun `S256 challenge is unpadded base64url SHA-256 (checked with Python hashlib)`() {
        assertEquals("Odi7l7eS4JElcHJUBWKQBZz-ecvC4Birn9nkd_tQWEQ", Siwc.challenge(attempt.verifier))
    }

    @Test
    fun `authorize URL carries every parameter, encoded, and agent_name_hint only when registering`() {
        val url = Siwc.authorizeUrl(attempt)
        assertTrue(url.startsWith("https://auth.openai.com/api/accounts/authorize?"))
        val p = Siwc.parseQuery(url.substringAfter('?'))
        assertEquals("code", p["response_type"])
        assertEquals("dynamic_agent_client", p["client_id"])
        assertEquals("http://127.0.0.1:4321/auth/callback", p["redirect_uri"])
        assertEquals("openid profile email offline_access resource.invoke chatgpt.tokens.use.direct", p["scope"])
        assertEquals("https://api.openai.com/v1", p["resource"])
        assertEquals("S256", p["code_challenge_method"])
        assertEquals("Odi7l7eS4JElcHJUBWKQBZz-ecvC4Birn9nkd_tQWEQ", p["code_challenge"])
        assertEquals("st-1", p["state"])
        assertEquals("n-1", p["nonce"])
        assertEquals(attempt.hostId, p["ext_agent_host_id"])
        assertTrue(p.containsKey("agent_name_hint"))
        assertFalse(url.contains("+"))

        val again = Siwc.parseQuery(Siwc.authorizeUrl(attempt.copy(clientId = "oaiapp_x")).substringAfter('?'))
        assertEquals("oaiapp_x", again["client_id"])
        assertFalse(again.containsKey("agent_name_hint"))
    }

    @Test
    fun `callback needs matching state, a code and on registration the issued client id`() {
        assertEquals(
            Siwc.Callback.Code("abc", "oaiapp_1", "openid profile"),
            Siwc.parseCallback("code=abc&scope=openid+profile&state=st-1&client_id=oaiapp_1", attempt),
        )
        assertEquals(Siwc.Callback.Invalid("state mismatch"), Siwc.parseCallback("code=abc&state=other&client_id=oaiapp_1", attempt))
        assertEquals(Siwc.Callback.Error("access_denied", null), Siwc.parseCallback("error=access_denied&state=st-1", attempt))
        assertEquals(Siwc.Callback.Invalid("registration returned no client_id"), Siwc.parseCallback("code=abc&state=st-1", attempt))
        assertEquals(
            Siwc.Callback.Code("abc", "oaiapp_9", null),
            Siwc.parseCallback("code=abc&state=st-1", attempt.copy(clientId = "oaiapp_9")),
        )
    }

    @Test
    fun `token request is form encoded with the same redirect and resource`() {
        val p = Siwc.parseQuery(Siwc.tokenRequest(attempt, "c0de", "oaiapp_1"))
        assertEquals("authorization_code", p["grant_type"])
        assertEquals("oaiapp_1", p["client_id"])
        assertEquals(attempt.verifier, p["code_verifier"])
        assertEquals(attempt.redirectUri, p["redirect_uri"])
        assertEquals("https://api.openai.com/v1", p["resource"])
    }

    @Test
    fun `id token checks iss, aud, exp and nonce`() {
        fun claims(json: String) = Json.parseToJsonElement(json).jsonObject
        val good = claims("""{"iss":"https://auth.openai.com","aud":["oaiapp_1"],"exp":2000,"nonce":"n-1"}""")
        assertEquals(emptyList<String>(), Siwc.idTokenProblems(good, "oaiapp_1", "n-1", 1000))
        val bad = claims("""{"iss":"https://evil","aud":"other","exp":10,"nonce":"x"}""")
        assertEquals(listOf("iss", "aud", "exp", "nonce"), Siwc.idTokenProblems(bad, "oaiapp_1", "n-1", 1000))

        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"nonce":"n-1"}""".toByteArray())
        assertEquals("n-1", Siwc.jwtClaims("h.$payload.s")["nonce"].toString().trim('"'))
    }

    @Test
    fun `plan scope is found in space or plus separated scope`() {
        assertTrue(Siwc.hasPlanScope("openid chatgpt.tokens.use.direct"))
        assertTrue(Siwc.hasPlanScope("openid+chatgpt.tokens.use.direct"))
        assertFalse(Siwc.hasPlanScope("openid profile"))
        assertFalse(Siwc.hasPlanScope(null))
    }

    @Test
    fun `stream collects deltas and succeeds only at response completed`() {
        val sse = SseReader()
        val stream = ResponsesStream()
        val lines = listOf(
            "event: response.created", "data: {\"type\":\"response.created\"}", "",
            "event: response.output_text.delta", "data: {\"type\":\"response.output_text.delta\",\"delta\":\"Hi\"}", "",
            "data: {\"type\":\"response.output_text.delta\",\"delta\":\" there\"}", "",
            "data: {\"type\":\"response.completed\",\"response\":{\"usage\":{\"output_tokens\":2}}}", "",
        )
        lines.forEach { line -> sse.feed(line)?.let(stream::onData) }
        assertEquals("Hi there", stream.text.toString())
        assertEquals(ResponsesStream.Outcome.Completed, stream.end())
        assertEquals("2", stream.usage?.get("output_tokens").toString())
    }

    @Test
    fun `failed event carries its code and a stream without completed fails`() {
        val failed = ResponsesStream()
        failed.onData("""{"type":"response.failed","response":{"error":{"code":"subscription_sharing_usage_limit_exceeded","message":"limit"}}}""")
        assertEquals(
            ResponsesStream.Outcome.Failed("response.failed", "subscription_sharing_usage_limit_exceeded", "limit"),
            failed.end(),
        )

        val cut = ResponsesStream()
        val sse = SseReader()
        sse.feed("data: {\"type\":\"response.output_text.delta\",\"delta\":\"Hi\"}")
        sse.finish()?.let(cut::onData)
        assertEquals("Hi", cut.text.toString())
        assertTrue(cut.end() is ResponsesStream.Outcome.Failed)
    }

    @Test
    fun `redact scrubs tokens, codes, client ids and emails`() {
        val jwt = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4In0.c2lnbmF0dXJl"
        val line = Redact(
            "Authorization: Bearer abc.def code=XYZ123&state=s1 {\"access_token\":\"$jwt\",\"refresh_token\":\"rt_1\"} " +
                "id=$jwt client oaiapp_AbC123 host urn:uuid:1234-abcd mail a.b@example.com opaque ${"x".repeat(40)} model gpt-6.1-sol",
        )
        listOf("abc.def", "XYZ123", "s1 ", "rt_1", jwt, "AbC123", "1234-abcd", "a.b@example.com", "x".repeat(40)).forEach {
            assertFalse("leaked $it in $line", line.contains(it))
        }
        assertTrue(line.contains("gpt-6.1-sol"))
    }
}
