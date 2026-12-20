package com.asmahood.sous.ai.chatgpt

import android.util.Log
import java.io.IOException
import java.security.SecureRandom
import java.time.Clock
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Where Sign in with ChatGPT stands. */
sealed interface SignInState {
    /** The saved session hasn't been read yet. */
    data object Loading : SignInState

    data object SignedOut : SignInState

    /** The browser is open; the sign-in has to finish within [SIGN_IN_LIMIT_MINUTES] minutes. */
    data object Waiting : SignInState

    /** The browser came back; tokens are being exchanged and checked. */
    data object Finishing : SignInState

    /** The browser didn't come back in time. */
    data object TimedOut : SignInState

    data class Failed(val reason: SignInFailure) : SignInState

    data object SignedIn : SignInState

    companion object {
        /** What the screen promises: a short foreground service lives about 3 minutes. */
        const val SIGN_IN_LIMIT_MINUTES = 3
    }
}

/** Why a sign-in didn't finish. */
enum class SignInFailure {
    /** Cancelled or denied in the browser. */
    Cancelled,

    /** ChatGPT refused the sign-in or the token exchange. */
    Refused,

    /** Signed in, but the account's plan can't be used by apps (no `chatgpt.tokens.use.direct`). */
    NoPlan,

    /** No network for the token exchange. */
    Offline,

    /** Anything else, such as an ID token that failed its checks. */
    Error,
}

/** A fresh access token, or why there isn't one. */
sealed interface AccessToken {
    class Token(val value: String) : AccessToken {
        override fun toString() = "Token(<redacted>)"
    }

    /** No session, or the refresh token was refused: sign in again. */
    data object SignedOut : AccessToken

    /** The refresh failed for another reason; the session is kept. */
    data object Failed : AccessToken
}

/** Waits for the redirect on 127.0.0.1; closing it ends the wait. */
interface CallbackListener : AutoCloseable {
    val port: Int

    /** The callback's query, or null on timeout or close. */
    suspend fun await(timeoutMillis: Int, page: String): String?
}

/** What the sign-in needs from Android: the foreground service, and bringing Sous back to the front. */
interface SignInHost {
    fun startKeepAlive()

    fun stopKeepAlive()

    fun bringToFront()
}

/**
 * Sign in with ChatGPT and its tokens, for the life of the app (so leaving Settings doesn't drop a
 * sign-in in progress).
 *
 * - **Sign-in:** [startSignIn] binds the loopback listener, starts the short foreground service
 *   that keeps Sous from being frozen while the browser is in front, and returns the authorize URL
 *   to open in a Custom Tab. The callback's code is exchanged, the ID token's signature and claims
 *   are checked, and the plan scope must be granted. The listener gives up after [LISTEN_TIMEOUT_MS],
 *   just before Android stops the service ([onKeepAliveTimeout] is the backstop): [SignInState.TimedOut].
 * - **Tokens:** sealed in [store]. [accessToken] refreshes one call at a time when the token is about
 *   to expire, and keeps each rotated refresh token. A refused refresh token clears the session.
 * - **Sign out:** clears the session and revokes the refresh token (best effort). The issued client
 *   is kept so signing in again doesn't register another one.
 *
 * Nothing token-like is ever logged (see [Redact]).
 */
class ChatGptAuth(
    private val store: ChatGptTokenStore,
    private val http: ChatGptHttp,
    private val verifier: IdTokenVerifier,
    private val host: SignInHost,
    private val openListener: () -> CallbackListener,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val clock: Clock,
    private val random: SecureRandom = SecureRandom(),
) {
    private val _state = MutableStateFlow<SignInState>(SignInState.Loading)
    val state: StateFlow<SignInState> = _state.asStateFlow()

    private val tokens = Mutex()
    @Volatile
    private var session: ChatGptSession? = null
    private var signIn: Job? = null

    /** Closed on cancel too: a blocked accept() doesn't notice coroutine cancellation. */
    @Volatile
    private var listening: CallbackListener? = null

    init {
        scope.launch {
            val saved = withContext(io) { store.session() }
            tokens.withLock { session = saved }
            _state.compareAndSet(SignInState.Loading, if (saved != null) SignInState.SignedIn else SignInState.SignedOut)
        }
    }

    /** Starts a sign-in and returns the URL to open, or null when the listener couldn't be bound. */
    suspend fun startSignIn(): String? {
        cancelSignIn()
        val listener = try {
            withContext(io) { openListener() }
        } catch (e: IOException) {
            Log.w(TAG, "Couldn't bind the loopback listener: ${e.javaClass.simpleName}")
            _state.value = SignInState.Failed(SignInFailure.Error)
            return null
        }
        val (client, hint) = withContext(io) {
            val client = store.client() ?: ChatGptClient(hostId = Siwc.newHostId()).also(store::saveClient)
            client to store.session()?.idToken
        }
        listening = listener
        val attempt = Siwc.Attempt.create(random, listener.port, client.hostId, client.clientId, hint)
        Log.i(TAG, "Sign-in started (registration=${attempt.isRegistration})")
        _state.value = SignInState.Waiting
        host.startKeepAlive()
        signIn = scope.launch {
            try {
                val query = listener.await(LISTEN_TIMEOUT_MS, CALLBACK_PAGE)
                if (query == null) {
                    Log.i(TAG, "Sign-in timed out")
                    _state.compareAndSet(SignInState.Waiting, SignInState.TimedOut)
                } else {
                    host.bringToFront()
                    _state.value = SignInState.Finishing
                    _state.value = finish(query, attempt, client)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Sign-in failed: ${e.javaClass.simpleName}")
                _state.value = SignInState.Failed(SignInFailure.Error)
            } finally {
                listener.close()
                host.stopKeepAlive()
            }
        }
        return Siwc.authorizeUrl(attempt)
    }

    /** Cancel while waiting: back to signed out (or signed in, if a session is still saved). */
    suspend fun cancelSignIn() {
        val job = signIn ?: return
        signIn = null
        job.cancel()
        // A job cancelled before it ran skips its finally: close and stop here too (both are idempotent).
        listening?.close()
        host.stopKeepAlive()
        val signedIn = tokens.withLock { session != null }
        val current = _state.value
        if (current == SignInState.Waiting || current == SignInState.Finishing) {
            _state.value = if (signedIn) SignInState.SignedIn else SignInState.SignedOut
        }
    }

    /** Android stopped the foreground service: the sign-in can't finish now. */
    fun onKeepAliveTimeout() {
        if (_state.value == SignInState.Waiting) {
            signIn?.cancel()
            signIn = null
            listening?.close()
            host.stopKeepAlive()
            _state.value = SignInState.TimedOut
            Log.i(TAG, "Sign-in timed out: the foreground service was stopped")
        }
    }

    /** Clears a timed-out or failed sign-in's message. */
    fun dismissSignInResult() {
        val current = _state.value
        if (current == SignInState.TimedOut || current is SignInState.Failed) {
            _state.compareAndSet(current, if (session != null) SignInState.SignedIn else SignInState.SignedOut)
        }
    }

    private suspend fun finish(query: String, attempt: Siwc.Attempt, client: ChatGptClient): SignInState {
        val code = when (val cb = Siwc.parseCallback(query, attempt)) {
            is Siwc.Callback.Invalid -> {
                Log.w(TAG, "Callback rejected: ${cb.reason}")
                return SignInState.Failed(SignInFailure.Error)
            }
            is Siwc.Callback.Error -> {
                Log.i(TAG, "Callback error: ${Redact(cb.error)}")
                val cancelled = cb.error == "access_denied" || cb.error == "login_required"
                return SignInState.Failed(if (cancelled) SignInFailure.Cancelled else SignInFailure.Refused)
            }
            is Siwc.Callback.Code -> cb
        }
        val response = try {
            http.send(
                HttpRequest(
                    "POST",
                    Siwc.TOKEN,
                    body = Siwc.tokenRequest(attempt, code.code, code.clientId),
                    contentType = FORM,
                ),
            )
        } catch (e: IOException) {
            Log.w(TAG, "Token exchange failed: ${e.javaClass.simpleName}")
            return SignInState.Failed(SignInFailure.Offline)
        }
        Log.i(TAG, "Token exchange: HTTP ${response.status}")
        if (response.status != HTTP_OK) return SignInState.Failed(SignInFailure.Refused)
        val issued = Siwc.parseTokens(response.body)
        // The client is ChatGPT's from here on, whatever happens next: keep it so it is reused.
        if (code.clientId != client.clientId) withContext(io) { store.saveClient(client.copy(clientId = code.clientId)) }
        if (!Siwc.hasPlanScope(issued.scope ?: code.scope)) {
            Log.i(TAG, "Plan scope not granted")
            revoke(code.clientId, issued.refreshToken)
            return SignInState.Failed(SignInFailure.NoPlan)
        }
        val idToken = issued.idToken ?: return SignInState.Failed(SignInFailure.Error)
        val problem = verifier.problem(idToken, code.clientId, attempt.nonce, now())
        if (problem != null) {
            Log.w(TAG, "ID token check failed: $problem")
            revoke(code.clientId, issued.refreshToken)
            return SignInState.Failed(SignInFailure.Error)
        }
        val saved = sessionOf(issued, previous = null)
        withContext(io) { store.saveSession(saved) }
        tokens.withLock { session = saved }
        Log.i(TAG, "Signed in")
        return SignInState.SignedIn
    }

    /**
     * A usable access token: the saved one, or a refreshed one when it expires within
     * [REFRESH_MARGIN_SECONDS] (or at once when [force], after the API refused it). One refresh at a time.
     * Throws [IOException] when offline.
     */
    suspend fun accessToken(force: Boolean = false): AccessToken = tokens.withLock {
        val current = session ?: return@withLock AccessToken.SignedOut
        val now = now()
        val fresh = current.expiresAt - now > REFRESH_MARGIN_SECONDS
        if (fresh && !force) return@withLock AccessToken.Token(current.accessToken)
        val stillValid = current.expiresAt > now
        if (now < current.earliestRefreshAt && stillValid) return@withLock AccessToken.Token(current.accessToken)
        val refreshToken = current.refreshToken ?: return@withLock signedOutLocked("no refresh token")
        val clientId = withContext(io) { store.client()?.clientId } ?: return@withLock signedOutLocked("no client")
        val response = http.send(
            HttpRequest("POST", Siwc.TOKEN, body = Siwc.refreshRequest(clientId, refreshToken), contentType = FORM),
        )
        Log.i(TAG, "Refresh: HTTP ${response.status}")
        when {
            response.status == HTTP_OK -> {
                val refreshed = sessionOf(Siwc.parseTokens(response.body), previous = current)
                withContext(io) { store.saveSession(refreshed) }
                session = refreshed
                AccessToken.Token(refreshed.accessToken)
            }
            response.status in 400..499 && refusedRefresh(Siwc.oauthError(response.body)) ->
                signedOutLocked("refresh token refused")
            else -> AccessToken.Failed
        }
    }

    /** The API refused a fresh token: the session is no good. */
    suspend fun onRejected() = tokens.withLock { signedOutLocked("access token refused") }

    /** Signs out: the session is cleared at once, then the refresh token is revoked if possible. */
    suspend fun signOut() {
        cancelSignIn()
        val (old, clientId) = tokens.withLock {
            val old = session
            session = null
            val clientId = withContext(io) {
                store.clearSession()
                store.client()?.clientId
            }
            old to clientId
        }
        _state.value = SignInState.SignedOut
        Log.i(TAG, "Signed out")
        if (clientId != null) revoke(clientId, old?.refreshToken)
    }

    private suspend fun signedOutLocked(why: String): AccessToken {
        Log.i(TAG, "Session cleared: $why")
        session = null
        withContext(io) { store.clearSession() }
        _state.value = SignInState.SignedOut
        return AccessToken.SignedOut
    }

    private suspend fun revoke(clientId: String, refreshToken: String?) {
        refreshToken ?: return
        try {
            val response = http.send(
                HttpRequest("POST", Siwc.REVOKE, body = Siwc.revokeRequest(clientId, refreshToken), contentType = FORM),
            )
            Log.i(TAG, "Revoke: HTTP ${response.status}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Revoke failed: ${e.javaClass.simpleName}")
        }
    }

    private fun sessionOf(t: Siwc.Tokens, previous: ChatGptSession?) = ChatGptSession(
        accessToken = t.accessToken,
        refreshToken = t.refreshToken ?: previous?.refreshToken,
        idToken = t.idToken ?: previous?.idToken,
        expiresAt = now() + (t.expiresIn ?: DEFAULT_EXPIRES_IN),
        earliestRefreshAt = t.earliestRefreshAt ?: 0,
    )

    private fun now(): Long = clock.millis() / MILLIS_PER_SECOND

    private fun refusedRefresh(error: String?) =
        error == "invalid_grant" || error?.startsWith("refresh_token") == true

    companion object {
        private const val TAG = "ChatGptAuth"
        private const val FORM = "application/x-www-form-urlencoded"
        private const val HTTP_OK = 200
        private const val MILLIS_PER_SECOND = 1000L

        /** Just under Android's ~3-minute limit for a short foreground service. */
        const val LISTEN_TIMEOUT_MS = 170_000

        /** Refresh when the access token has less than this left. */
        const val REFRESH_MARGIN_SECONDS = 120L

        /** When the token endpoint doesn't say how long a token lasts. */
        const val DEFAULT_EXPIRES_IN = 3600L

        /** The page the browser shows once it has handed the code to Sous. */
        const val CALLBACK_PAGE =
            "<!doctype html><meta name=viewport content='width=device-width'><title>Sous</title>" +
                "<body style='font-family:sans-serif;padding:2em'><h2>Back to Sous</h2>" +
                "<p>You can close this tab and return to Sous.</p></body>"
    }
}
