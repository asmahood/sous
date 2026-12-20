package com.asmahood.sous.ai.gemini

import com.asmahood.sous.ai.gemini.GeminiException.Kind
import com.asmahood.sous.testing.SousJUnitRunner
import java.io.IOException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** How Firebase AI Logic's failures are read (the SDK's exceptions can't be built outside it, so messages and causes). */
@RunWith(SousJUnitRunner::class)
class FirebaseGeminiClientTest {

    @Test
    fun `server messages name App Check and key refusals`() {
        assertEquals(Kind.APP_CHECK_REFUSED, FirebaseGeminiClient.kindOfServerMessage("Firebase App Check token is invalid."))
        assertEquals(
            Kind.KEY_REFUSED,
            FirebaseGeminiClient.kindOfServerMessage("Requests from this Android client application com.asmahood.sous.check are blocked."),
        )
        assertEquals(Kind.KEY_REFUSED, FirebaseGeminiClient.kindOfServerMessage("PERMISSION_DENIED: API_KEY_SERVICE_BLOCKED"))
        assertEquals(Kind.TOO_LONG, FirebaseGeminiClient.kindOfServerMessage("The input token count exceeds the maximum number of tokens allowed"))
        assertEquals(Kind.BUSY, FirebaseGeminiClient.kindOfServerMessage("The model is overloaded. Please try again later."))
    }

    @Test
    fun `a daily quota is told apart from a per-minute one`() {
        assertTrue(FirebaseGeminiClient.isDaily("Quota exceeded for metric: generate_content_free_tier_requests, limit: GenerateRequestsPerDayPerProjectPerModel-FreeTier"))
        assertFalse(FirebaseGeminiClient.isDaily("Quota exceeded for quota metric 'Generate content requests' per minute per user"))
        assertFalse(FirebaseGeminiClient.isDaily(null))
    }

    @Test
    fun `network failures are offline, anything unknown is other`() {
        assertEquals(Kind.OFFLINE, FirebaseGeminiClient.kindOf(UnknownHostException("firebasevertexai.googleapis.com")))
        assertEquals(Kind.OFFLINE, FirebaseGeminiClient.kindOf(IllegalStateException("wrapped", IOException("reset"))))
        assertEquals(Kind.OTHER, FirebaseGeminiClient.kindOf(IllegalStateException("odd")))
    }
}
