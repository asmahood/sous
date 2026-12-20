package com.asmahood.sous.ai.chatgpt

import com.asmahood.sous.testing.SousTestRunner
import java.io.IOException
import java.net.UnknownHostException
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(SousTestRunner::class)
class ChatGptAuthTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val jwt = JwtFixture()
    private val http = FakeChatGptHttp()
    private val host = FakeSignInHost()
    private var listener = FakeListener()
    private val clock = MutableClock(Instant.ofEpochSecond(1_000_000))
    private val store by lazy { testStore(folder.newFolder("chatgpt")) }

    /** Runs [block] with an auth on the test's scheduler; its app scope is cancelled afterwards. */
    private fun test(block: suspend TestScope.(ChatGptAuth) -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val appScope = CoroutineScope(SupervisorJob() + dispatcher)
        val auth = ChatGptAuth(store, http, IdTokenVerifier { jwt.jwks }, host, { listener }, appScope, dispatcher, clock)
        try {
            auth.state.first { it != SignInState.Loading }
            block(auth)
        } finally {
            appScope.cancel()
        }
    }

    private fun params(url: String) = Siwc.parseQuery(url.substringAfter('?'))

    /** Answers the open sign-in's redirect with a code, and the token endpoint with [body] (an ID token for its nonce by default). */
    private fun redirect(url: String, body: (nonce: String) -> String = { tokenBody(idToken = jwt.token(nonce = it)) }) {
        val p = params(url)
        http.on("POST", Siwc.TOKEN, body = body(p.getValue("nonce")), times = 1)
        listener.callback.complete("code=c0de&state=${p.getValue("state")}&client_id=oaiapp_1")
    }

    private suspend fun signIn(auth: ChatGptAuth) {
        redirect(auth.startSignIn()!!)
        auth.state.first { it == SignInState.SignedIn }
    }

    @Test
    fun `a sign-in exchanges the code, checks the ID token and saves the session`() = test { auth ->
        assertEquals(SignInState.SignedOut, auth.state.value)

        val url = auth.startSignIn()!!

        assertEquals(SignInState.Waiting, auth.state.value)
        assertEquals(1, host.started)
        assertEquals("http://127.0.0.1:4321/auth/callback", params(url)["redirect_uri"])
        assertEquals("Sous", params(url)["agent_name_hint"])
        redirect(url)
        auth.state.first { it == SignInState.SignedIn }
        assertEquals("at-1", store.session()?.accessToken)
        assertEquals("oaiapp_1", store.client()?.clientId)
        assertEquals(1, host.broughtToFront)
        assertEquals(1, host.stopped)
        assertTrue(listener.closed)
        val exchange = Siwc.parseQuery(http.requestsTo(Siwc.TOKEN).single().body!!)
        assertEquals("c0de", exchange["code"])
        assertEquals("oaiapp_1", exchange["client_id"])
    }

    @Test
    fun `without the plan scope the sign-in fails and the tokens are revoked`() = test { auth ->
        http.on("POST", Siwc.REVOKE)
        redirect(auth.startSignIn()!!) { tokenBody(idToken = jwt.token(nonce = it), scope = "openid profile") }

        assertEquals(SignInState.Failed(SignInFailure.NoPlan), auth.state.first { it is SignInState.Failed })
        assertNull(store.session())
        assertEquals("rt-1", Siwc.parseQuery(http.requestsTo(Siwc.REVOKE).single().body!!)["token"])
    }

    @Test
    fun `an ID token for another nonce fails the sign-in`() = test { auth ->
        http.on("POST", Siwc.REVOKE)
        redirect(auth.startSignIn()!!) { tokenBody(idToken = jwt.token(nonce = "replayed")) }

        assertEquals(SignInState.Failed(SignInFailure.Error), auth.state.first { it is SignInState.Failed })
        assertNull(store.session())
    }

    @Test
    fun `denied in the browser is cancelled`() = test { auth ->
        val state = params(auth.startSignIn()!!).getValue("state")
        listener.callback.complete("error=access_denied&state=$state")

        assertEquals(SignInState.Failed(SignInFailure.Cancelled), auth.state.first { it is SignInState.Failed })
    }

    @Test
    fun `a refused exchange is refused`() = test { auth ->
        val url = auth.startSignIn()!!
        http.on("POST", Siwc.TOKEN, status = 400, body = """{"error":"invalid_grant"}""")
        listener.callback.complete("code=c&state=${params(url).getValue("state")}&client_id=oaiapp_1")

        assertEquals(SignInState.Failed(SignInFailure.Refused), auth.state.first { it is SignInState.Failed })
        assertNull(store.session())
    }

    @Test
    fun `no network for the exchange is offline`() = test { auth ->
        val url = auth.startSignIn()!!
        http.on("POST", Siwc.TOKEN, throws = UnknownHostException())
        listener.callback.complete("code=c&state=${params(url).getValue("state")}&client_id=oaiapp_1")

        assertEquals(SignInState.Failed(SignInFailure.Offline), auth.state.first { it is SignInState.Failed })
    }

    @Test
    fun `no redirect before the listener's timeout is timed out, and the service stops`() = test { auth ->
        auth.startSignIn()
        listener.callback.complete(null)

        auth.state.first { it == SignInState.TimedOut }
        advanceUntilIdle()
        assertEquals(1, host.stopped)

        auth.dismissSignInResult()
        assertEquals(SignInState.SignedOut, auth.state.value)
    }

    @Test
    fun `the service's own time limit times the sign-in out`() = test { auth ->
        auth.startSignIn()

        auth.onKeepAliveTimeout()

        assertEquals(SignInState.TimedOut, auth.state.value)
        assertTrue(listener.closed)
    }

    @Test
    fun `cancel goes back to signed out and closes the listener`() = test { auth ->
        auth.startSignIn()

        auth.cancelSignIn()
        advanceUntilIdle()

        assertEquals(SignInState.SignedOut, auth.state.value)
        assertTrue(listener.closed)
        assertEquals(1, host.stopped)
    }

    @Test
    fun `signing in again reuses the issued client without a name hint`() = test { auth ->
        signIn(auth)
        http.on("POST", Siwc.REVOKE)
        auth.signOut()

        listener = FakeListener()
        val p = params(auth.startSignIn()!!)

        assertEquals("oaiapp_1", p["client_id"])
        assertFalse(p.containsKey("agent_name_hint"))
        assertEquals(store.client()?.hostId, p["ext_agent_host_id"])
    }

    @Test
    fun `a fresh token is used as it is`() = test { auth ->
        signIn(auth)
        http.requests.clear()

        val token = auth.accessToken() as AccessToken.Token

        assertEquals("at-1", token.value)
        assertTrue(http.requests.isEmpty())
    }

    @Test
    fun `a token about to expire is refreshed once for concurrent callers, keeping the rotated refresh token`() = test { auth ->
        signIn(auth)
        clock.now = clock.now.plusSeconds(3600 - 60)
        http.on("POST", Siwc.TOKEN, body = tokenBody(access = "at-2", refresh = "rt-2"))
        http.requests.clear()

        val a = async { auth.accessToken() }
        val b = async { auth.accessToken() }

        assertEquals("at-2", (a.await() as AccessToken.Token).value)
        assertEquals("at-2", (b.await() as AccessToken.Token).value)
        val refresh = Siwc.parseQuery(http.requestsTo(Siwc.TOKEN).single().body!!)
        assertEquals("rt-1", refresh["refresh_token"])
        assertEquals("rt-2", store.session()?.refreshToken)
    }

    @Test
    fun `a refused refresh token signs out`() = test { auth ->
        signIn(auth)
        http.on("POST", Siwc.TOKEN, status = 400, body = """{"error":"invalid_grant"}""")

        assertEquals(AccessToken.SignedOut, auth.accessToken(force = true))
        assertEquals(SignInState.SignedOut, auth.state.value)
        assertNull(store.session())
    }

    @Test
    fun `a server error on refresh keeps the session`() = test { auth ->
        signIn(auth)
        http.on("POST", Siwc.TOKEN, status = 503)

        assertEquals(AccessToken.Failed, auth.accessToken(force = true))
        assertNotNull(store.session())
        assertEquals(SignInState.SignedIn, auth.state.value)
    }

    @Test
    fun `refresh offline throws for the provider to map`() = test { auth ->
        signIn(auth)
        http.on("POST", Siwc.TOKEN, throws = IOException("offline"))

        val thrown = runCatching { auth.accessToken(force = true) }.exceptionOrNull()

        assertTrue(thrown is IOException)
        assertNotNull(store.session())
    }

    @Test
    fun `sign out clears the session at once and revokes the refresh token`() = test { auth ->
        signIn(auth)
        http.on("POST", Siwc.REVOKE)

        auth.signOut()

        assertEquals(SignInState.SignedOut, auth.state.value)
        assertNull(store.session())
        assertEquals("oaiapp_1", store.client()?.clientId)
        val revoke = Siwc.parseQuery(http.requestsTo(Siwc.REVOKE).single().body!!)
        assertEquals("rt-1", revoke["token"])
        assertEquals(AccessToken.SignedOut, auth.accessToken())
    }

    @Test
    fun `a saved session is signed in at start`() {
        store.saveSession(ChatGptSession("at-9", "rt-9", null, expiresAt = 9_999_999_999))
        test { auth ->
            assertEquals(SignInState.SignedIn, auth.state.value)
            assertEquals("at-9", (auth.accessToken() as AccessToken.Token).value)
        }
    }
}
