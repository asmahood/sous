package com.asmahood.sous.ai.chatgpt

import android.util.Log
import com.asmahood.sous.BuildConfig
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiChatPrompts
import com.asmahood.sous.ai.AiDraftParser
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.AiProgress
import com.asmahood.sous.ai.AiProvider
import com.asmahood.sous.ai.AiMealDraft
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiSubstituteDraft
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.ChatReply
import com.asmahood.sous.ai.ChatRequest
import com.asmahood.sous.ai.ChatTurn
import com.asmahood.sous.ai.CloudAi
import com.asmahood.sous.ai.IngredientAmount
import com.asmahood.sous.ai.PhotoExtractRequest
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.ai.RubRequest
import com.asmahood.sous.ai.SeasoningIdeasRequest
import com.asmahood.sous.ai.CookPlanRequest
import com.asmahood.sous.ai.AiCookPlanLine
import com.asmahood.sous.ai.AiSeasoningOption
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.ai.keepAsked
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.model.DishRole
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** The model a request asked for and the one that answered (the plan may route to another). */
data class ModelUse(val requested: String, val served: String?)

/** What Settings needs from ChatGPT beyond its availability: the sign-in, and the last model used. */
interface ChatGptAccount {
    val signIn: StateFlow<SignInState>

    /** The last request's models, or null before the first since the app started. */
    val lastModel: StateFlow<ModelUse?>

    /** The models the plan offers, as last fetched; null before the first fetch and after sign-out. */
    val models: StateFlow<List<ChatGptModel>?>

    /** Fetches the model list again; false when it couldn't be fetched. */
    suspend fun refreshModels(): Boolean

    /** Starts a sign-in; the URL to open in a Custom Tab, or null when it couldn't start. */
    suspend fun startSignIn(): String?

    suspend fun cancelSignIn()

    /** Clears a timed-out or failed sign-in's message. */
    fun dismissSignInResult()

    suspend fun signOut()

    /** Debug builds only: one fixed substitutes request, described in a line. */
    suspend fun testCall(): String
}

/**
 * ChatGPT through the user's own ChatGPT plan (Sign in with ChatGPT), optional and used only once
 * signed in. Every task, chat included; a cloud provider, so the router tries it after the
 * on-device model, in the order of the preferred cloud AI setting.
 *
 * - **Availability:** not signed in is [AiAvailability.Reason.NotSignedIn]; no network is
 *   [AiAvailability.Reason.Offline]; a usage limit is [AiAvailability.Reason.Quota] until it resets.
 *   There's no separate data notice: signing in is the consent, and its notice is shown first.
 * - **Requests:** the Responses API with `store: false` and `stream: true`, `instructions` and an
 *   `input` array (a chat's earlier turns first, as user and assistant messages); plan usage
 *   refuses `temperature`, `max_output_tokens` and `previous_response_id`, so none are sent. Only `response.completed` is a success.
 * - **Model:** the user's choice in Settings (`Settings.chatGptModel`) while `GET /v1/models` still
 *   lists it, otherwise Automatic; see [ChatGptModels.choose] and [ChatGptModels.automatic] for the
 *   rule. Substitutes, rubs and chat ask for the model's lowest reasoning effort; if the plan refuses
 *   `reasoning`, the request is sent once more without it and it isn't sent again until sign-out.
 *   The model that answered is read from the stream and kept in [lastModel].
 * - **Errors:** a usage limit (429, or `subscription_sharing_usage_limit_exceeded` mid-stream) is
 *   Quota; a refused token refreshes once, then NotSignedIn; no connection is Offline; a request over
 *   the window is [AiFailure.TooLong]; a server error is retried once, then [AiFailure.Busy].
 */
@Singleton
class ChatGptProvider @Inject constructor(
    private val auth: ChatGptAuth,
    private val http: ChatGptHttp,
    private val network: NetworkMonitor,
    private val timeSource: TimeSource.WithComparableMarks,
    private val clock: Clock,
    private val settings: SettingsRepository,
) : AiProvider, ChatGptAccount {

    override val name: String = "ChatGPT"

    override val kind: AiProvider.Kind = AiProvider.Kind.CLOUD

    override val cloud: CloudAi = CloudAi.CHATGPT

    override val tasks: Set<AiTask> = AiTask.entries.toSet()

    override val signIn: StateFlow<SignInState> get() = auth.state

    private val _lastModel = MutableStateFlow<ModelUse?>(null)
    override val lastModel: StateFlow<ModelUse?> = _lastModel.asStateFlow()

    /** Until when a usage limit holds, or null. */
    private val quotaUntil = MutableStateFlow<ComparableTimeMark?>(null)

    private val modelsLock = Mutex()
    private val _models = MutableStateFlow<List<ChatGptModel>?>(null)
    override val models: StateFlow<List<ChatGptModel>?> = _models.asStateFlow()

    /** False once the plan has refused the `reasoning` parameter, until sign-out. */
    @Volatile
    private var reasoningAccepted = true

    private val json = Json { ignoreUnknownKeys = true }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun availability(): Flow<AiAvailability> = combine(
        auth.state.filter { it != SignInState.Loading },
        network.online,
        quotaUntil.transformLatest { until ->
            val left = until?.let { it - timeSource.markNow() }
            if (left != null && left.isPositive()) {
                emit(true)
                delay(left)
                quotaUntil.compareAndSet(until, null)
            } else {
                emit(false)
            }
        },
    ) { state, online, quota ->
        when {
            state != SignInState.SignedIn -> NOT_SIGNED_IN
            !online -> OFFLINE
            quota -> QUOTA
            else -> AiAvailability.Available
        }
    }.distinctUntilChanged()

    override suspend fun download() = Unit

    override suspend fun suggestSubstitutes(request: SubstituteRequest): AiResult<List<AiSubstituteDraft>> =
        run(AiTask.SUBSTITUTES, ChatGptPrompts.substitutes(request), AiDraftParser::parseSubstitutes)

    override suspend fun suggestRubs(request: RubRequest): AiResult<List<AiRecipeDraft>> =
        when (val result = run(AiTask.RUBS, ChatGptPrompts.rubs(request), AiDraftParser::parseRecipes)) {
            is AiResult.Success -> AiResult.Success(request.keepAsked(result.value))
            else -> result
        }

    override suspend fun suggestSeasonings(request: SeasoningIdeasRequest): AiResult<List<AiSeasoningOption>> =
        when (val result = run(AiTask.SEASONING_IDEAS, ChatGptPrompts.seasoningIdeas(request), AiDraftParser::parseSeasoningOptions)) {
            is AiResult.Success -> AiResult.Success(result.value.take(ChatGptPrompts.MAX_SEASONING_OPTIONS))
            else -> result
        }

    override suspend fun generateRecipes(request: RecipeIdeasRequest): AiResult<List<AiRecipeDraft>> =
        when (val result = run(AiTask.RECIPES, ChatGptPrompts.recipes(request), AiDraftParser::parseRecipes)) {
            is AiResult.Success -> AiResult.Success(result.value.take(ChatGptPrompts.MAX_IDEAS))
            else -> result
        }

    override suspend fun generateMeals(request: RecipeIdeasRequest): AiResult<List<AiMealDraft>> =
        when (val result = run(AiTask.RECIPES, ChatGptPrompts.recipes(request), AiDraftParser::parseMealIdeas)) {
            is AiResult.Success -> AiResult.Success(result.value.take(ChatGptPrompts.MAX_IDEAS))
            else -> result
        }

    override suspend fun extractRecipeFromPhotos(request: PhotoExtractRequest): AiResult<AiRecipeDraft> =
        run(AiTask.PHOTO_EXTRACT, ChatGptPrompts.photos(request), AiDraftParser::parseRecipe)

    override suspend fun chat(request: ChatRequest): AiResult<ChatReply> =
        when (val result = run(AiTask.CHAT, AiChatPrompts.prompt(request), AiDraftParser::parseChatReply)) {
            is AiResult.Success -> AiResult.Success(result.value.fitTo(request.kitchen))
            else -> result
        }

    override suspend fun cookPlan(request: CookPlanRequest): AiResult<List<AiCookPlanLine>> =
        run(AiTask.COOK_PLAN, ChatGptPrompts.cookPlan(request), AiDraftParser::parseCookPlan)

    // ---- ChatGptAccount ----

    override suspend fun startSignIn(): String? = auth.startSignIn()

    override suspend fun cancelSignIn() = auth.cancelSignIn()

    override fun dismissSignInResult() = auth.dismissSignInResult()

    override suspend fun signOut() {
        auth.signOut()
        quotaUntil.value = null
        modelsLock.withLock { _models.value = null }
        reasoningAccepted = true
    }

    override suspend fun refreshModels(): Boolean = try {
        modelsLock.withLock { fetchModels() } is Fetched.Models
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Models: ${e.javaClass.simpleName}")
        false
    }

    override suspend fun testCall(): String {
        val request = SubstituteRequest(
            missing = IngredientAmount("Buttermilk", 1.0, "cup"),
            recipeName = "Pancakes",
            dishRole = DishRole.MAIN,
            inStock = listOf("Milk", "Lemon", "Plain yogurt", "Flour"),
        )
        val result = suggestSubstitutes(request)
        val outcome = when (result) {
            is AiResult.Success -> "${result.value.size} substitutes"
            is AiResult.Failed -> "failed: ${result.failure}"
            is AiResult.Unavailable -> "unavailable: ${result.availability}"
        }
        val models = _lastModel.value?.let { "asked ${it.requested}, served ${it.served ?: "?"}" } ?: "no model"
        return "$outcome · $models"
    }

    // ---- Requests ----

    private suspend fun <T> run(task: AiTask, prompt: ChatGptPrompt, parse: (String) -> AiResult<T>): AiResult<T> = try {
        request(task, prompt, parse)
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        Log.w(TAG, "$task: ${e.javaClass.simpleName}")
        if (e.isOffline()) AiResult.Unavailable(OFFLINE) else AiResult.Failed(AiFailure.Error)
    } catch (e: Exception) {
        Log.w(TAG, "$task failed: ${e.javaClass.simpleName}")
        AiResult.Failed(AiFailure.Error)
    }

    private suspend fun <T> request(task: AiTask, prompt: ChatGptPrompt, parse: (String) -> AiResult<T>): AiResult<T> {
        val choice = when (val picked = model(task)) {
            is Picked.Model -> picked.choice
            is Picked.Unusable -> return picked.result
        }
        val model = choice.slug
        var busyRetried = false
        while (true) {
            val stream = ResponsesStream()
            val sse = SseReader()
            val effort = choice.effort?.takeIf { reasoningAccepted }
            val body = requestBody(model, effort, prompt)
            val response = authorized { token ->
                HttpRequest("POST", "${Siwc.API}/responses", bearer = token, body = body, accept = "text/event-stream")
                    .let { http.stream(it) { line -> sse.feed(line)?.let(stream::onData) } }
            }
            val ok = when (response) {
                is Authorized.Done -> response.response
                is Authorized.Unusable -> return response.result
            }
            if (ok.status in 200..299) {
                sse.finish()?.let(stream::onData)
                val served = stream.servedModel ?: servedFromHeaders(ok.headers)
                _lastModel.value = ModelUse(model, served)
                Log.i(TAG, "$task: requested $model (effort ${effort ?: "default"}), served ${served ?: "unknown"}")
                return when (val outcome = stream.end()) {
                    ResponsesStream.Outcome.Completed -> {
                        val text = stream.text.toString()
                        if (BuildConfig.DEBUG) Log.d(TAG, "Answer: ${Redact(text)}")
                        if (text.isBlank()) AiResult.Failed(AiFailure.BadOutput) else parse(text)
                    }
                    is ResponsesStream.Outcome.Failed -> {
                        Log.w(TAG, "$task: stream ${outcome.type}, code ${outcome.code}")
                        streamFailure(outcome.code, stream.text.toString(), parse)
                    }
                }
            }
            val error = errorOf(ok.body)
            Log.w(TAG, "$task: HTTP ${ok.status}, code ${error.code}")
            when {
                ok.status == HTTP_BAD_REQUEST && effort != null && error.mentions("reasoning") -> {
                    // Plan usage refuses some parameters: drop reasoning from now on and send again.
                    Log.i(TAG, "$task: reasoning refused; sending without it")
                    reasoningAccepted = false
                }
                ok.status == HTTP_TOO_MANY && error.code != RATE_LIMITED -> return quota(error, ok.headers)
                error.code == CONTEXT_TOO_LONG -> return AiResult.Failed(AiFailure.TooLong)
                ok.status == HTTP_TOO_MANY || ok.status >= HTTP_SERVER_ERROR -> {
                    if (busyRetried) return AiResult.Failed(AiFailure.Busy)
                    busyRetried = true
                    AiProgress.retrying()
                    delay(BUSY_RETRY_DELAY)
                }
                ok.status == HTTP_NOT_FOUND || error.code?.contains("model") == true -> {
                    // The model may have gone from the list: fetch it again next time.
                    modelsLock.withLock { _models.value = null }
                    return AiResult.Failed(AiFailure.Error)
                }
                else -> return AiResult.Failed(AiFailure.Error)
            }
        }
    }

    private fun <T> streamFailure(code: String?, partial: String, parse: (String) -> AiResult<T>): AiResult<T> = when {
        code != null && isUsageLimit(code) -> quota(ApiError(code, null), emptyMap())
        code == CONTEXT_TOO_LONG -> AiResult.Failed(AiFailure.TooLong)
        code == "max_output_tokens" -> parse(partial).takeIf { it is AiResult.Success } ?: AiResult.Failed(AiFailure.BadOutput)
        code == "server_error" || code == "server_is_overloaded" -> AiResult.Failed(AiFailure.Busy)
        else -> AiResult.Failed(AiFailure.Error)
    }

    private fun quota(error: ApiError, headers: Map<String, String>): AiResult<Nothing> {
        val wait = error.resetsIn
            ?: headers["retry-after"]?.trim()?.toLongOrNull()?.seconds
            ?: DEFAULT_QUOTA_WAIT
        quotaUntil.value = timeSource.markNow() + wait.coerceIn(1.seconds, MAX_QUOTA_WAIT)
        Log.i(TAG, "Usage limit reached (${error.code}); waiting $wait")
        return AiResult.Unavailable(QUOTA)
    }

    private fun requestBody(model: String, effort: String?, prompt: ChatGptPrompt): String = buildJsonObject {
        put("model", model)
        if (effort != null) putJsonObject("reasoning") { put("effort", effort) }
        put("instructions", prompt.instructions)
        putJsonArray("input") {
            prompt.history.forEach { turn ->
                addJsonObject {
                    val user = turn.role == ChatTurn.Role.USER
                    put("role", if (user) "user" else "assistant")
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", if (user) "input_text" else "output_text")
                            put("text", turn.text)
                        }
                    }
                }
            }
            addJsonObject {
                put("role", "user")
                putJsonArray("content") {
                    addJsonObject {
                        put("type", "input_text")
                        put("text", prompt.text)
                    }
                    prompt.images.forEach { page ->
                        addJsonObject {
                            put("type", "input_image")
                            put("image_url", ChatGptPrompts.dataUrl(page))
                        }
                    }
                }
            }
        }
        put("store", false)
        put("stream", true)
    }.toString()

    /** The model for [task], from the cached list or a fresh `GET /v1/models`, and the user's choice. */
    private suspend fun model(task: AiTask): Picked {
        val chosen = settings.settings.first().chatGptModel
        val list = modelsLock.withLock {
            _models.value ?: when (val fetched = fetchModels()) {
                is Fetched.Models -> fetched.list
                is Fetched.Unusable -> return Picked.Unusable(fetched.result)
            }
        }
        return ChatGptModels.choose(list, task, chosen)?.let { Picked.Model(it) } ?: Picked.Unusable(AiResult.Failed(AiFailure.Error))
    }

    /** Fetches the model list into [models]; call with [modelsLock] held. */
    private suspend fun fetchModels(): Fetched {
        val response = authorized { token -> http.send(HttpRequest("GET", "${Siwc.API}/models", bearer = token)) }
        val ok = when (response) {
            is Authorized.Done -> response.response
            is Authorized.Unusable -> return Fetched.Unusable(response.result)
        }
        if (ok.status != HTTP_OK) {
            Log.w(TAG, "Models: HTTP ${ok.status}")
            val error = errorOf(ok.body)
            return Fetched.Unusable(
                if (ok.status == HTTP_TOO_MANY && error.code != RATE_LIMITED) quota(error, ok.headers) else AiResult.Failed(AiFailure.Error),
            )
        }
        val list = ChatGptModels.parse(ok.body)
        Log.i(TAG, "Models listed: ${list.joinToString { it.slug }}")
        // Model metadata only: nothing about the account.
        if (BuildConfig.DEBUG) list.forEach { Log.d(TAG, "Model: ${it.describe()}") }
        _models.value = list
        return Fetched.Models(list)
    }

    /** Runs [call] with an access token; a refused token is refreshed and the call tried once more. */
    private suspend fun authorized(call: suspend (String) -> HttpResponse): Authorized {
        val first = when (val grant = token(force = false)) {
            is Grant.Token -> grant.value
            is Grant.Unusable -> return Authorized.Unusable(grant.result)
        }
        val response = call(first)
        if (response.status != HTTP_UNAUTHORIZED) return Authorized.Done(response)
        val second = when (val grant = token(force = true)) {
            is Grant.Token -> grant.value
            is Grant.Unusable -> return Authorized.Unusable(grant.result)
        }
        val again = call(second)
        if (again.status == HTTP_UNAUTHORIZED) {
            auth.onRejected()
            return Authorized.Unusable(AiResult.Unavailable(NOT_SIGNED_IN))
        }
        return Authorized.Done(again)
    }

    private suspend fun token(force: Boolean): Grant = when (val token = auth.accessToken(force)) {
        is AccessToken.Token -> Grant.Token(token.value)
        AccessToken.SignedOut -> Grant.Unusable(AiResult.Unavailable(NOT_SIGNED_IN))
        AccessToken.Failed -> Grant.Unusable(AiResult.Failed(AiFailure.Error))
    }

    private fun errorOf(body: String): ApiError = try {
        val root = json.parseToJsonElement(body).jsonObject
        val error = root["error"] as? JsonObject ?: root
        fun string(key: String) = (error[key] as? JsonPrimitive)?.contentOrNull
        fun long(key: String) = (error[key] as? JsonPrimitive)?.longOrNull
        val resetsIn = long("resets_in_seconds")?.seconds
            ?: long("resets_at")?.let { (it - clock.millis() / MILLIS_PER_SECOND).seconds }
        ApiError(
            string("code") ?: string("type"),
            resetsIn?.takeIf { it.isPositive() },
            listOfNotNull(string("param"), string("message")).joinToString(" "),
        )
    } catch (e: Exception) {
        ApiError(null, null)
    }

    /** The served model from a response header, when the stream didn't say; the header is logged in debug. */
    private fun servedFromHeaders(headers: Map<String, String>): String? {
        val match = headers.entries.firstOrNull { (name, value) -> name.contains("model") && value.startsWith("gpt") }
        if (BuildConfig.DEBUG && match != null) Log.d(TAG, "Served-model header: ${match.key}")
        return match?.value
    }

    private data class ApiError(val code: String?, val resetsIn: Duration?, val detail: String = "") {
        fun mentions(word: String) = code?.contains(word) == true || detail.contains(word)
    }

    private sealed interface Picked {
        data class Model(val choice: ModelChoice) : Picked
        data class Unusable(val result: AiResult<Nothing>) : Picked
    }

    private sealed interface Fetched {
        class Models(val list: List<ChatGptModel>) : Fetched
        class Unusable(val result: AiResult<Nothing>) : Fetched
    }

    private sealed interface Grant {
        class Token(val value: String) : Grant
        class Unusable(val result: AiResult<Nothing>) : Grant
    }

    private sealed interface Authorized {
        class Done(val response: HttpResponse) : Authorized
        class Unusable(val result: AiResult<Nothing>) : Authorized
    }

    internal companion object {
        const val TAG = "ChatGpt"

        private const val HTTP_OK = 200
        private const val HTTP_BAD_REQUEST = 400
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_TOO_MANY = 429
        private const val HTTP_SERVER_ERROR = 500
        private const val MILLIS_PER_SECOND = 1000L
        private const val RATE_LIMITED = "rate_limit_exceeded"
        private const val CONTEXT_TOO_LONG = "context_length_exceeded"

        /** How long a usage limit holds when ChatGPT doesn't say. */
        val DEFAULT_QUOTA_WAIT = 30.minutes

        /** Plus's shared limit window; no wait is longer. */
        val MAX_QUOTA_WAIT = 5.hours

        val BUSY_RETRY_DELAY = 1.seconds

        private val NOT_SIGNED_IN = AiAvailability.Unavailable(AiAvailability.Reason.NotSignedIn)
        private val OFFLINE = AiAvailability.Unavailable(AiAvailability.Reason.Offline)
        private val QUOTA = AiAvailability.Unavailable(AiAvailability.Reason.Quota)

        internal fun isUsageLimit(code: String) =
            code == "subscription_sharing_usage_limit_exceeded" || code.contains("usage_limit") || code.contains("quota")

        private fun IOException.isOffline() =
            this is UnknownHostException || this is ConnectException || this is NoRouteToHostException ||
                this is SocketTimeoutException
    }
}
