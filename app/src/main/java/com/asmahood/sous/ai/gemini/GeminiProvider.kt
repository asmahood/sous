package com.asmahood.sous.ai.gemini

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
import com.asmahood.sous.ai.CloudAi
import com.asmahood.sous.ai.IdeaKind
import com.asmahood.sous.ai.InventoryLine
import com.asmahood.sous.ai.PhotoExtractRequest
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.ai.RubRequest
import com.asmahood.sous.ai.SeasoningIdeasRequest
import com.asmahood.sous.ai.CookPlanRequest
import com.asmahood.sous.ai.AiCookPlanLine
import com.asmahood.sous.ai.AiSeasoningOption
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.ai.chatgpt.ChatGptPrompt
import com.asmahood.sous.ai.chatgpt.ChatGptPrompts
import com.asmahood.sous.ai.chatgpt.NetworkMonitor
import com.asmahood.sous.ai.keepAsked
import com.asmahood.sous.di.ApplicationScope
import com.asmahood.sous.di.IoDispatcher
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Where Gemini's setup stands, for its availability and its Settings row. */
sealed interface GeminiState {
    /** Reading the saved setup. */
    data object Loading : GeminiState

    /** No Firebase values on this phone yet. */
    data object NotSetUp : GeminiState

    /** Set up; [accepted] once the data notice was accepted; [problem] after the project refused a request. */
    data class SetUp(val accepted: Boolean, val problem: GeminiProblem? = null) : GeminiState
}

/** Why the project refused a request: fixed in the Firebase or Cloud console, or by setting up again. */
enum class GeminiProblem {
    /** The API key was refused (wrong key, or its restrictions don't allow this app). */
    KEY_REFUSED,

    /** App Check refused this install: its secret isn't registered in the Firebase console. */
    APP_CHECK_REFUSED,

    /** Firebase AI Logic or the Gemini Developer API isn't enabled on the project. */
    NOT_ENABLED,
}

/**
 * Which Gemini model answered last, and which models are skipped until their daily limit resets
 * (#352), for the Settings row. Kept in memory: both start empty after an app start.
 */
data class GeminiUsage(
    val answeredBy: GeminiModel? = null,
    /** Models whose daily limit was reached, until midnight Pacific; in [GeminiModel] order. */
    val dailyLimited: List<GeminiModel> = emptyList(),
)

/** What Settings needs from Gemini beyond its availability: the setup, consent and App Check secret. */
interface GeminiAccount {
    val state: StateFlow<GeminiState>

    /** The model that last answered and the models out for the day. */
    val usage: Flow<GeminiUsage>

    /** Saves [config] (replacing any earlier setup) and clears a remembered problem; keeps the consent. */
    suspend fun setUp(config: GeminiConfig)

    /** Accepts ("Turn on") or withdraws ("Turn off") the one-time data notice. */
    suspend fun setAccepted(accepted: Boolean)

    /** Deletes the setup and the consent. */
    suspend fun remove()

    /** This install's App Check debug secret, to register in the Firebase console; null when not set up or unreadable. */
    suspend fun appCheckSecret(): String?

    /** Debug builds only: one fixed recipe-ideas request and one photo of a drawn recipe card, described in a line. */
    suspend fun testCall(): String
}

/**
 * Gemini through Firebase AI Logic on the no-cost tier (#341), the default cloud AI. Every task:
 * recipe ideas, photo import and chat are its main work; substitutes and rubs reach it only when
 * the on-device model can't answer (the router tries on-device first).
 *
 * - **Availability:** not set up, or set up but refused by the project, is
 *   [AiAvailability.Reason.NotSetUp]; set up but the notice not accepted is
 *   [AiAvailability.NeedsConsent] (the router then never calls it); no network is
 *   [AiAvailability.Reason.Offline]; [AiAvailability.Reason.Quota] only once every model has
 *   reached a usage limit, until the first of them resets.
 * - **Models (#352):** each task has a chain of free-tier models ([CHAINS]), since each model has
 *   its own allowance. A model that reports a usage limit is skipped until it resets (a minute, or
 *   the next midnight Pacific for a daily limit) and the same request goes on to the next model at
 *   once: a quota error is immediate, so this adds no waiting. The skips live in memory; after an
 *   app start the first request finds them again with one quick error per model.
 * - **Requests:** the same prompts as ChatGPT (so a draft reads the same whichever cloud model wrote
 *   it), with a JSON response schema, read by [AiDraftParser].
 * - **Waiting:** each attempt gets [ATTEMPT_TIMEOUT], covering everything the client does (the App
 *   Check token exchange as well as the request, which the SDK's own timeout doesn't cover). A busy
 *   service or an attempt that runs out of time is retried once, after [BUSY_RETRY_DELAY], and the
 *   retry is reported to the caller's [AiProgress]. So a request never waits longer than
 *   [MAX_WAIT], about 2 minutes, before it answers or fails as [AiFailure.Busy].
 */
@Singleton
class GeminiProvider @Inject constructor(
    private val store: GeminiStore,
    private val client: GeminiClient,
    private val network: NetworkMonitor,
    private val timeSource: TimeSource.WithComparableMarks,
    private val clock: Clock,
    @ApplicationScope scope: CoroutineScope,
    @IoDispatcher private val io: CoroutineDispatcher,
) : AiProvider, GeminiAccount {

    override val name: String = "Gemini"

    override val kind: AiProvider.Kind = AiProvider.Kind.CLOUD

    override val cloud: CloudAi = CloudAi.GEMINI

    override val tasks: Set<AiTask> = AiTask.entries.toSet()

    private val _state = MutableStateFlow<GeminiState>(GeminiState.Loading)
    override val state: StateFlow<GeminiState> = _state.asStateFlow()

    /** The saved setup, once read; null when not set up. */
    private var setup: GeminiSetup? = null

    /** A model's usage limit: skipped until [until]; [daily] for a per-day limit. */
    private data class Hold(val until: ComparableTimeMark, val daily: Boolean)

    /** The usage limits reported per model; one may have ended already (see [activeHolds]). */
    private val holds = MutableStateFlow<Map<GeminiModel, Hold>>(emptyMap())

    /** The model that last answered. */
    private val answeredBy = MutableStateFlow<GeminiModel?>(null)

    /** The holds still in force, emitted again each time one ends. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val activeHolds: Flow<Map<GeminiModel, Hold>> = holds.transformLatest { all ->
        while (true) {
            val now = timeSource.markNow()
            val active = all.filterValues { it.until > now }
            emit(active)
            val next = active.values.minOfOrNull { it.until } ?: break
            delay(next - now)
        }
    }.distinctUntilChanged()

    override val usage: Flow<GeminiUsage> = combine(answeredBy, activeHolds) { answered, active ->
        GeminiUsage(answered, GeminiModel.entries.filter { active[it]?.daily == true })
    }.distinctUntilChanged()

    init {
        scope.launch(io) { load() }
    }

    private fun load() {
        val saved = store.read()
        synchronized(this) {
            setup = saved
            _state.value = saved?.let { GeminiState.SetUp(it.accepted) } ?: GeminiState.NotSetUp
        }
    }

    override fun availability(): Flow<AiAvailability> = combine(
        state.filter { it != GeminiState.Loading },
        network.online,
        activeHolds.map { it.size == GeminiModel.entries.size },
    ) { state, online, allOut ->
        when {
            state !is GeminiState.SetUp || state.problem != null -> NOT_SET_UP
            !state.accepted -> AiAvailability.NeedsConsent
            !online -> OFFLINE
            allOut -> QUOTA
            else -> AiAvailability.Available
        }
    }.distinctUntilChanged()

    override suspend fun download() = Unit

    override suspend fun suggestSubstitutes(request: SubstituteRequest): AiResult<List<AiSubstituteDraft>> =
        run(AiTask.SUBSTITUTES, ChatGptPrompts.substitutes(request), GeminiShape.SUBSTITUTES, AiDraftParser::parseSubstitutes)

    override suspend fun suggestRubs(request: RubRequest): AiResult<List<AiRecipeDraft>> =
        when (val result = run(AiTask.RUBS, ChatGptPrompts.rubs(request), GeminiShape.RECIPES, AiDraftParser::parseRecipes)) {
            is AiResult.Success -> AiResult.Success(request.keepAsked(result.value))
            else -> result
        }

    override suspend fun suggestSeasonings(request: SeasoningIdeasRequest): AiResult<List<AiSeasoningOption>> =
        when (
            val result = run(
                AiTask.SEASONING_IDEAS,
                ChatGptPrompts.seasoningIdeas(request),
                GeminiShape.SEASONING_OPTIONS,
                AiDraftParser::parseSeasoningOptions,
            )
        ) {
            is AiResult.Success -> AiResult.Success(result.value.take(ChatGptPrompts.MAX_SEASONING_OPTIONS))
            else -> result
        }

    override suspend fun generateRecipes(request: RecipeIdeasRequest): AiResult<List<AiRecipeDraft>> =
        when (val result = run(AiTask.RECIPES, ChatGptPrompts.recipes(request), GeminiShape.RECIPES, AiDraftParser::parseRecipes)) {
            is AiResult.Success -> AiResult.Success(result.value.take(ChatGptPrompts.MAX_IDEAS))
            else -> result
        }

    override suspend fun generateMeals(request: RecipeIdeasRequest): AiResult<List<AiMealDraft>> =
        when (val result = run(AiTask.RECIPES, ChatGptPrompts.recipes(request), GeminiShape.MEALS, AiDraftParser::parseMealIdeas)) {
            is AiResult.Success -> AiResult.Success(result.value.take(ChatGptPrompts.MAX_IDEAS))
            else -> result
        }

    override suspend fun extractRecipeFromPhotos(request: PhotoExtractRequest): AiResult<AiRecipeDraft> =
        run(AiTask.PHOTO_EXTRACT, ChatGptPrompts.photos(request), GeminiShape.RECIPES, AiDraftParser::parseRecipe)

    override suspend fun chat(request: ChatRequest): AiResult<ChatReply> =
        when (val result = run(AiTask.CHAT, AiChatPrompts.prompt(request), GeminiShape.CHAT, AiDraftParser::parseChatReply)) {
            is AiResult.Success -> AiResult.Success(result.value.fitTo(request.kitchen))
            else -> result
        }

    override suspend fun cookPlan(request: CookPlanRequest): AiResult<List<AiCookPlanLine>> =
        run(AiTask.COOK_PLAN, ChatGptPrompts.cookPlan(request), GeminiShape.COOK_PLAN, AiDraftParser::parseCookPlan)

    // ---- GeminiAccount ----

    override suspend fun setUp(config: GeminiConfig) = withContext(io) {
        val accepted = setup?.accepted == true
        val saved = GeminiSetup(config, accepted)
        store.write(saved)
        synchronized(this@GeminiProvider) {
            setup = saved
            _state.value = GeminiState.SetUp(accepted)
        }
        forgetUsage()
    }

    override suspend fun setAccepted(accepted: Boolean) = withContext(io) {
        val current = setup ?: return@withContext
        val saved = current.copy(accepted = accepted)
        store.write(saved)
        synchronized(this@GeminiProvider) {
            setup = saved
            _state.update { (it as? GeminiState.SetUp)?.copy(accepted = accepted) ?: GeminiState.SetUp(accepted) }
        }
    }

    override suspend fun remove() = withContext(io) {
        store.clear()
        client.reset()
        synchronized(this@GeminiProvider) {
            setup = null
            _state.value = GeminiState.NotSetUp
        }
        forgetUsage()
    }

    /** A new or removed setup is a new project, with its own allowances. */
    private fun forgetUsage() {
        holds.value = emptyMap()
        answeredBy.value = null
    }

    override suspend fun appCheckSecret(): String? {
        val config = setup?.config ?: return null
        return try {
            client.appCheckSecret(config)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    override suspend fun testCall(): String {
        val ideas = generateRecipes(TEST_IDEAS)
        val ideasModel = answeredBy.value?.id
        val photo = extractRecipeFromPhotos(PhotoExtractRequest(listOf(TestRecipeCard.jpeg())))
        val ideasLine = when (ideas) {
            is AiResult.Success -> "${ideas.value.size} ideas ($ideasModel)"
            is AiResult.Failed -> "ideas failed: ${ideas.failure}"
            is AiResult.Unavailable -> "ideas unavailable: ${ideas.availability}"
        }
        val photoLine = when (photo) {
            is AiResult.Success -> "photo: ${photo.value.name}, ${photo.value.ingredientLines.size} lines (${answeredBy.value?.id})"
            is AiResult.Failed -> "photo failed: ${photo.failure}"
            is AiResult.Unavailable -> "photo unavailable: ${photo.availability}"
        }
        return "$ideasLine · $photoLine"
    }

    // ---- Requests ----

    /**
     * Sends [prompt] to the first model in [task]'s chain that isn't held by a usage limit, going on
     * to the next when one reports its limit. A busy service is retried once per request, on the same
     * model, so the wait stays within [MAX_WAIT].
     */
    private suspend fun <T> run(task: AiTask, prompt: ChatGptPrompt, shape: GeminiShape, parse: (String) -> AiResult<T>): AiResult<T> {
        val current = setup
        when (val state = state.value) {
            is GeminiState.SetUp -> when {
                current == null || state.problem != null -> return AiResult.Unavailable(NOT_SET_UP)
                !state.accepted -> return AiResult.Unavailable(AiAvailability.NeedsConsent)
            }
            else -> return AiResult.Unavailable(NOT_SET_UP)
        }
        if (!network.online.first()) return AiResult.Unavailable(OFFLINE)
        var busyRetried = false
        models@ for (model in CHAINS.getValue(task)) {
            if (isHeld(model)) continue
            while (true) {
                val kind = try {
                    val text = withTimeoutOrNull(ATTEMPT_TIMEOUT) { client.generate(current.config, model, prompt, shape) }
                        ?: throw GeminiException(GeminiException.Kind.BUSY)
                    answeredBy.value = model
                    return parse(text)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: GeminiException) {
                    e.kind
                } catch (e: Exception) {
                    GeminiException.Kind.OTHER
                }
                when (kind) {
                    GeminiException.Kind.QUOTA -> {
                        hold(model, QUOTA_WAIT, daily = false)
                        continue@models
                    }
                    GeminiException.Kind.QUOTA_DAILY -> {
                        hold(model, untilPacificMidnight(), daily = true)
                        continue@models
                    }
                    GeminiException.Kind.OFFLINE -> return AiResult.Unavailable(OFFLINE)
                    GeminiException.Kind.BUSY -> {
                        if (busyRetried) return AiResult.Failed(AiFailure.Busy)
                        busyRetried = true
                        AiProgress.retrying()
                        delay(BUSY_RETRY_DELAY)
                    }
                    GeminiException.Kind.KEY_REFUSED -> return refused(GeminiProblem.KEY_REFUSED)
                    GeminiException.Kind.APP_CHECK_REFUSED -> return refused(GeminiProblem.APP_CHECK_REFUSED)
                    GeminiException.Kind.NOT_ENABLED -> return refused(GeminiProblem.NOT_ENABLED)
                    GeminiException.Kind.LOCATION -> return AiResult.Unavailable(NOT_SUPPORTED)
                    GeminiException.Kind.TOO_LONG -> return AiResult.Failed(AiFailure.TooLong)
                    GeminiException.Kind.BAD_REPLY -> return AiResult.Failed(AiFailure.BadOutput)
                    GeminiException.Kind.OTHER -> return AiResult.Failed(AiFailure.Error)
                }
            }
        }
        return AiResult.Unavailable(QUOTA)
    }

    private fun isHeld(model: GeminiModel): Boolean = holds.value[model]?.let { it.until > timeSource.markNow() } == true

    private fun hold(model: GeminiModel, wait: Duration, daily: Boolean) {
        val hold = Hold(timeSource.markNow() + wait.coerceAtLeast(1.seconds), daily)
        holds.update { it + (model to hold) }
    }

    /** Remembers [problem] until the next setup or app start; Gemini is skipped until then. */
    private fun refused(problem: GeminiProblem): AiResult<Nothing> {
        _state.update { (it as? GeminiState.SetUp)?.copy(problem = problem) ?: it }
        return AiResult.Unavailable(NOT_SET_UP)
    }

    /** How long until the free tier's daily limits reset: midnight Pacific time. */
    private fun untilPacificMidnight(): Duration {
        val now = clock.instant()
        val next = LocalDate.ofInstant(now, PACIFIC).plusDays(1).atStartOfDay(PACIFIC).toInstant()
        return (next.toEpochMilli() - now.toEpochMilli()).milliseconds
    }

    internal companion object {
        /**
         * Which models each task tries, in order (#352). The Flash Lite models have 500 requests a
         * day on the free tier, 3.8 Flash only 20, so the short tasks, recipe ideas and chat (many
         * requests a conversation) start with Flash Lite; photo import starts with 3.8 Flash, the
         * best at reading printed pages.
         */
        val CHAINS: Map<AiTask, List<GeminiModel>> = run {
            val lite = listOf(GeminiModel.FLASH_LITE_3_5, GeminiModel.FLASH_LITE_3_1, GeminiModel.FLASH_3_8)
            mapOf(
                AiTask.RECIPES to lite,
                AiTask.SUBSTITUTES to lite,
                AiTask.RUBS to lite,
                AiTask.SEASONING_IDEAS to lite,
                AiTask.PHOTO_EXTRACT to listOf(GeminiModel.FLASH_3_8, GeminiModel.FLASH_LITE_3_5, GeminiModel.FLASH_LITE_3_1),
                AiTask.CHAT to lite,
                AiTask.COOK_PLAN to lite,
            )
        }

        /** How long a per-minute limit holds. */
        val QUOTA_WAIT = 1.minutes

        val BUSY_RETRY_DELAY = 1.seconds

        /**
         * How long one attempt may take. Long enough for a multi-page photo read (20-40 s), short
         * enough that a stuck first attempt (#349: 90 s, then a retry) doesn't keep the sheet
         * waiting for minutes. The client's own request timeout matches it.
         */
        val ATTEMPT_TIMEOUT = 60.seconds

        /** The longest a request waits: two attempts and the pause between them. */
        val MAX_WAIT = ATTEMPT_TIMEOUT * 2 + BUSY_RETRY_DELAY

        private val PACIFIC: ZoneId = ZoneId.of("America/Los_Angeles")

        private val NOT_SET_UP = AiAvailability.Unavailable(AiAvailability.Reason.NotSetUp)
        private val OFFLINE = AiAvailability.Unavailable(AiAvailability.Reason.Offline)
        private val QUOTA = AiAvailability.Unavailable(AiAvailability.Reason.Quota)
        private val NOT_SUPPORTED = AiAvailability.Unavailable(AiAvailability.Reason.NotSupported)

        /** The debug test's fixed request: no user data. */
        private val TEST_IDEAS = RecipeIdeasRequest(
            kind = IdeaKind.SNACK,
            cuisine = null,
            maxMinutes = 30,
            portions = 2,
            mustUse = listOf("Spinach"),
            inventory = listOf(
                InventoryLine("Spinach", 200.0, "g", useSoon = true),
                InventoryLine("Eggs", 6.0, null),
                InventoryLine("Feta", 150.0, "g"),
                InventoryLine("Rice", 500.0, "g"),
            ),
            existing = emptyList(),
        )
    }
}
