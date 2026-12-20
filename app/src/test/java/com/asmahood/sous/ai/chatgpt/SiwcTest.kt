package com.asmahood.sous.ai.chatgpt

import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class SiwcTest {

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
            "data: {\"type\":\"response.completed\",\"response\":{\"model\":\"gpt-6-luna\",\"usage\":{\"output_tokens\":2}}}", "",
        )
        lines.forEach { line -> sse.feed(line)?.let(stream::onData) }
        assertEquals("Hi there", stream.text.toString())
        assertEquals(ResponsesStream.Outcome.Completed, stream.end())
        assertEquals("gpt-6-luna", stream.servedModel)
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
    fun `a saved client signs in again with its id and the id token hint, and no name hint`() {
        val again = Siwc.Attempt.create(java.security.SecureRandom(), 5555, attempt.hostId, "oaiapp_7", "hint.jwt.x")
        val p = Siwc.parseQuery(Siwc.authorizeUrl(again).substringAfter('?'))
        assertEquals("oaiapp_7", p["client_id"])
        assertEquals("hint.jwt.x", p["id_token_hint"])
        assertFalse(p.containsKey("agent_name_hint"))
        assertEquals("http://127.0.0.1:5555/auth/callback", p["redirect_uri"])

        val first = Siwc.Attempt.create(java.security.SecureRandom(), 5555, attempt.hostId, null, "ignored")
        val q = Siwc.parseQuery(Siwc.authorizeUrl(first).substringAfter('?'))
        assertEquals("Sous", q["agent_name_hint"])
        assertFalse(q.containsKey("id_token_hint"))
    }

    @Test
    fun `a callback from another issuer is refused`() {
        assertEquals(
            Siwc.Callback.Invalid("unexpected iss"),
            Siwc.parseCallback("code=abc&state=st-1&client_id=oaiapp_1&iss=https%3A%2F%2Fevil", attempt),
        )
    }

    @Test
    fun `refresh and revoke bodies carry the client, and refresh the resource`() {
        val refresh = Siwc.parseQuery(Siwc.refreshRequest("oaiapp_1", "rt"))
        assertEquals("refresh_token", refresh["grant_type"])
        assertEquals("rt", refresh["refresh_token"])
        assertEquals("https://api.openai.com/v1", refresh["resource"])
        val revoke = Siwc.parseQuery(Siwc.revokeRequest("oaiapp_1", "rt"))
        assertEquals("rt", revoke["token"])
        assertEquals("refresh_token", revoke["token_type_hint"])
        assertEquals("oaiapp_1", revoke["client_id"])
    }

    @Test
    fun `tokens and attempts never print their secrets`() {
        val tokens = Siwc.parseTokens("""{"access_token":"at-secret","refresh_token":"rt-secret","expires_in":3600}""")
        assertFalse(tokens.toString().contains("secret"))
        assertEquals(3600L, tokens.expiresIn)
        assertFalse(attempt.toString().contains(attempt.verifier))
        assertEquals("invalid_grant", Siwc.oauthError("""{"error":"invalid_grant"}"""))
        assertEquals(null, Siwc.oauthError("not json"))
    }

    @Test
    fun `an error event carries its code at the top level`() {
        val stream = ResponsesStream()
        stream.onData("""{"type":"error","code":"subscription_sharing_usage_limit_exceeded","message":"limit"}""")
        assertEquals("subscription_sharing_usage_limit_exceeded", (stream.end() as ResponsesStream.Outcome.Failed).code)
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
