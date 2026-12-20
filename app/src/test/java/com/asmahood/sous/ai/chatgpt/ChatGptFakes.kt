package com.asmahood.sous.ai.chatgpt

import java.io.File
import java.io.IOException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * A [ChatGptHttp] for tests: each request is answered by the first matching rule (method and URL
 * prefix), in order, and recorded in [requests]. A rule answers with a status, headers and body; for
 * a stream, its body's lines are fed one by one. A rule may throw instead, as a dead network would.
 */
class FakeChatGptHttp : ChatGptHttp {

    class Rule(
        val method: String,
        val urlPrefix: String,
        val status: Int,
        val body: String,
        val headers: Map<String, String>,
        val throws: IOException?,
        /** Answers this many times, then is dropped; null for always. */
        var times: Int?,
    )

    private val rules = mutableListOf<Rule>()
    val requests = mutableListOf<HttpRequest>()

    fun on(
        method: String,
        urlPrefix: String,
        status: Int = 200,
        body: String = "",
        headers: Map<String, String> = emptyMap(),
        throws: IOException? = null,
        times: Int? = null,
    ) {
        rules += Rule(method, urlPrefix, status, body, headers, throws, times)
    }

    fun requestsTo(urlPrefix: String) = requests.filter { it.url.startsWith(urlPrefix) }

    private fun answer(request: HttpRequest): Rule {
        requests += request
        val rule = rules.firstOrNull { request.method == it.method && request.url.startsWith(it.urlPrefix) }
            ?: throw AssertionError("No fake answer for $request")
        rule.times?.let { left -> if (left <= 1) rules.remove(rule) else rule.times = left - 1 }
        rule.throws?.let { throw it }
        return rule
    }

    override suspend fun send(request: HttpRequest): HttpResponse {
        val rule = answer(request)
        return HttpResponse(rule.status, rule.headers, rule.body)
    }

    override suspend fun stream(request: HttpRequest, onLine: (String) -> Unit): HttpResponse {
        val rule = answer(request)
        if (rule.status !in 200..299) return HttpResponse(rule.status, rule.headers, rule.body)
        rule.body.lines().forEach(onLine)
        return HttpResponse(rule.status, rule.headers, "")
    }
}

/** AES-GCM with a plain JVM key, as the Keystore cipher does it; Robolectric has no AndroidKeyStore. */
class JvmCipher(private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()) : SecretCipher {
    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(sealed: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, 12))
        return cipher.doFinal(sealed, 12, sealed.size - 12)
    }
}

/** A [CallbackListener] the test answers through [callback]; null is a timeout. */
class FakeListener(override val port: Int = 4321) : CallbackListener {
    val callback = CompletableDeferred<String?>()
    var closed = false
        private set
    var page: String? = null
        private set

    override suspend fun await(timeoutMillis: Int, page: String): String? {
        this.page = page
        return callback.await()
    }

    override fun close() {
        closed = true
    }
}

/** A [SignInHost] that counts what it was asked to do. */
class FakeSignInHost : SignInHost {
    var started = 0
    var stopped = 0
    var broughtToFront = 0

    override fun startKeepAlive() {
        started++
    }

    override fun stopKeepAlive() {
        stopped++
    }

    override fun bringToFront() {
        broughtToFront++
    }
}

/** A [NetworkMonitor] set directly. */
class FakeNetworkMonitor(online: Boolean = true) : NetworkMonitor {
    override val online = MutableStateFlow(online)
}

/** A [ChatGptAccount] for Settings tests. */
class FakeChatGptAccount(initial: SignInState = SignInState.SignedOut) : ChatGptAccount {
    override val signIn = MutableStateFlow(initial)
    override val lastModel: StateFlow<ModelUse?> = MutableStateFlow(null)
    override val models = MutableStateFlow<List<ChatGptModel>?>(null)

    /** What the next [refreshModels] fetches; null fails it. */
    var plan: List<ChatGptModel>? = listOf(ChatGptModel("gpt-a", "Model A"), ChatGptModel("gpt-b", "Model B"))

    /** While false, [refreshModels] waits, as a slow network would. */
    val refreshOpen = MutableStateFlow(true)
    var refreshes = 0
    var url: String? = "https://auth.example/authorize"
    var cancels = 0
    var signOuts = 0
    var dismissals = 0
    var tests = 0

    override suspend fun startSignIn(): String? {
        signIn.value = SignInState.Waiting
        return url
    }

    override suspend fun cancelSignIn() {
        cancels++
        signIn.value = SignInState.SignedOut
    }

    override fun dismissSignInResult() {
        dismissals++
    }

    override suspend fun signOut() {
        signOuts++
        signIn.value = SignInState.SignedOut
    }

    override suspend fun refreshModels(): Boolean {
        refreshes++
        refreshOpen.first { it }
        plan?.let { models.value = it }
        return plan != null
    }

    override suspend fun testCall(): String {
        tests++
        return "3 substitutes"
    }
}

/** A token store in [dir] with a JVM cipher. */
fun testStore(dir: File, cipher: SecretCipher = JvmCipher()) = ChatGptTokenStore(dir, cipher)

/** A clock the test moves. */
class MutableClock(var now: java.time.Instant) : java.time.Clock() {
    override fun getZone(): java.time.ZoneId = java.time.ZoneOffset.UTC

    override fun withZone(zone: java.time.ZoneId?): java.time.Clock = this

    override fun instant(): java.time.Instant = now
}

/** A token endpoint answer granting the plan scope. */
fun tokenBody(
    access: String = "at-1",
    refresh: String? = "rt-1",
    idToken: String? = null,
    expiresIn: Long = 3600,
    scope: String = Siwc.SCOPES,
): String = buildString {
    append("""{"access_token":"$access","expires_in":$expiresIn,"scope":"$scope"""")
    refresh?.let { append(""","refresh_token":"$it"""") }
    idToken?.let { append(""","id_token":"$it"""") }
    append("}")
}
