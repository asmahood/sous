package com.asmahood.sous.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.BuildConfig
import com.asmahood.sous.ai.AiProvider
import com.asmahood.sous.ai.AiProviderStatus
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.CloudAi
import com.asmahood.sous.ai.chatgpt.ChatGptAccount
import com.asmahood.sous.ai.chatgpt.ChatGptModel
import com.asmahood.sous.ai.chatgpt.ModelUse
import com.asmahood.sous.ai.chatgpt.SignInState
import com.asmahood.sous.ai.gemini.ConfigField
import com.asmahood.sous.ai.gemini.ConfigResult
import com.asmahood.sous.ai.gemini.GeminiAccount
import com.asmahood.sous.ai.gemini.GeminiConfig
import com.asmahood.sous.ai.gemini.GeminiState
import com.asmahood.sous.ai.gemini.GeminiUsage
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.notifications.digest.DigestNotifications
import com.asmahood.sous.notifications.digest.DigestScheduler
import com.asmahood.sous.notifications.digest.DigestStateStore
import com.asmahood.sous.notifications.nudge.NudgeNotifications
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.DayOfWeek
import java.time.LocalTime
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The Settings screen: the saved [Settings] once they have loaded. */
sealed interface SettingsUiState {
    data object Loading : SettingsUiState

    data class Loaded(
        val settings: Settings,
        val notifications: NotificationAccess = NotificationAccess(),
        /**
         * The digest or the weekly nudge was just turned on without notifications: explain it and
         * ask for the permission. Null while not asking.
         */
        val askingFor: NotificationPrompt? = null,
        /** The AI providers and whether each can run; empty hides the AI section. */
        val aiProviders: List<AiProviderStatus> = emptyList(),
        /** ChatGPT's sign-in, for its row (#346). */
        val chatGpt: ChatGptUi = ChatGptUi(),
        /** Gemini's setup, for its row (#341). */
        val gemini: GeminiUi = GeminiUi(),
    ) : SettingsUiState
}

/** Gemini's row beyond its availability: its setup, App Check secret, and the setup dialogs. */
data class GeminiUi(
    val state: GeminiState = GeminiState.Loading,
    /** This install's App Check debug secret, to register in the Firebase console; null until set up. */
    val appCheckSecret: String? = null,
    /** The one-time data notice is showing. */
    val askingNotice: Boolean = false,
    /** Why the last setup attempt failed, while its message shows. */
    val setupError: GeminiSetupError? = null,
    /** Debug builds: the last Test Gemini outcome, or null. */
    val test: String? = null,
    /** The model that last answered and the models out for the day (#352). */
    val usage: GeminiUsage = GeminiUsage(),
)

/** Why Gemini's values couldn't be used. */
enum class GeminiSetupError { UNREADABLE, NOT_GOOGLE_SERVICES, NO_APP_FOR_PACKAGE, PROJECT_ID, APP_ID, API_KEY }

/** ChatGPT's row beyond its availability: where the sign-in stands, the last model used and the plan's models. */
data class ChatGptUi(
    val signIn: SignInState = SignInState.Loading,
    val lastModel: ModelUse? = null,
    /** Debug builds: the last Test ChatGPT outcome, or null. */
    val test: String? = null,
    /** The models the plan offers, as last fetched; null before the first fetch. */
    val models: List<ChatGptModel>? = null,
    /** Where fetching the model list stands. */
    val modelsLoad: ModelsLoad = ModelsLoad.IDLE,
)

/** Fetching ChatGPT's model list for the Model choice. */
enum class ModelsLoad { IDLE, LOADING, FAILED }

/** What the Model row shows for the chosen slug ([Settings.chatGptModel]). */
sealed interface ModelShown {
    /** No choice: Automatic. */
    data object Automatic : ModelShown

    /** The chosen model, as the plan lists it (or by slug until the list is known). */
    data class Chosen(val label: String) : ModelShown

    /** The chosen model isn't in the plan's list any more, so Automatic is used. */
    data class Missing(val label: String) : ModelShown
}

fun ChatGptUi.modelShown(chosen: String?): ModelShown {
    if (chosen == null) return ModelShown.Automatic
    val list = models ?: return ModelShown.Chosen(chosen)
    return list.firstOrNull { it.slug == chosen }?.let { ModelShown.Chosen(it.label) } ?: ModelShown.Missing(chosen)
}

/** The Preferred cloud AI choice shows once there's a choice: two or more cloud providers. */
val SettingsUiState.Loaded.choosesCloudAi: Boolean
    get() = aiProviders.count { it.provider.kind == AiProvider.Kind.CLOUD } >= 2

/** What was turned on and needs notifications, so the explanation speaks of it. */
enum class NotificationPrompt { DIGEST, NUDGE }

/** Whether the notification explanation is showing. */
val SettingsUiState.Loaded.askingNotifications: Boolean get() = askingFor != null

/** What the system lets the digest and the nudge do, read again each time the screen resumes. */
data class NotificationAccess(
    /** A digest notification would be shown: permission granted, app and "Daily digest" channel on. */
    val canPost: Boolean = true,
    /** The Alarms & reminders permission is granted, so exact timing can be used. */
    val canScheduleExact: Boolean = true,
    /** The weekly nudge would be shown: permission granted, app and "Weekly plan reminder" channel on. */
    val nudgeCanPost: Boolean = true,
)

/** The digest is on but can't notify, so it shows on Today instead (#52 AC7). */
val SettingsUiState.Loaded.digestBlocked: Boolean get() = settings.digestEnabled && !notifications.canPost

/** The weekly nudge is on but can't notify, so it won't show. */
val SettingsUiState.Loaded.nudgeBlocked: Boolean get() = settings.weeklyNudgeEnabled && !notifications.nudgeCanPost

/** Exact timing as it works: saved on and the Alarms & reminders permission granted. */
val SettingsUiState.Loaded.exactTiming: Boolean get() = settings.digestExactTiming && notifications.canScheduleExact

/** A setting changed with a − / + stepper, and the values it allows. */
enum class StepperSetting(val range: IntRange) {
    DINNER_PORTIONS(1..20),
    LUNCH_PORTIONS(1..20),
    USE_SOON_WINDOW(1..14),
    MAX_LEFTOVER_DAYS(1..7),
    ;

    fun valueIn(settings: Settings): Int = when (this) {
        DINNER_PORTIONS -> settings.dinnerPortions
        LUNCH_PORTIONS -> settings.lunchPortions
        USE_SOON_WINDOW -> settings.useSoonWindowDays
        MAX_LEFTOVER_DAYS -> settings.maxLeftoverDays
    }
}

/**
 * Settings (#54 AC1). Shows the saved settings and saves each change at once through
 * [SettingsRepository]; everything that reads settings follows the change (suggestions re-rank,
 * the plan recalculates). There is no draft and no Save.
 *
 * Changes are applied one at a time, each to the latest saved settings, so quick repeated stepper
 * taps or chip toggles never undo one another.
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repository: SettingsRepository,
    private val notifications: DigestNotifications,
    private val scheduler: DigestScheduler,
    private val digestState: DigestStateStore,
    private val nudgeNotifications: NudgeNotifications,
    private val ai: AiRouter,
    private val chatGpt: ChatGptAccount,
    private val gemini: GeminiAccount,
) : ViewModel() {

    private val access = MutableStateFlow(readAccess())
    private val asking = MutableStateFlow<NotificationPrompt?>(null)
    private val chatGptTest = MutableStateFlow<String?>(null)

    private val modelsLoad = MutableStateFlow(ModelsLoad.IDLE)

    private val chatGptUi: Flow<ChatGptUi> =
        combine(chatGpt.signIn, chatGpt.lastModel, chatGptTest, chatGpt.models, modelsLoad) { signIn, model, test, models, load ->
            ChatGptUi(signIn, model, test, models, load)
        }

    private val geminiTest = MutableStateFlow<String?>(null)
    private val geminiAsking = MutableStateFlow(false)
    private val geminiSetupError = MutableStateFlow<GeminiSetupError?>(null)

    /** The App Check secret, read again whenever the setup changes (it's made when Gemini is set up). */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val geminiSecret: Flow<String?> =
        gemini.state.mapLatest { if (it is GeminiState.SetUp) gemini.appCheckSecret() else null }

    private val geminiUi: Flow<GeminiUi> =
        combine(gemini.state, geminiSecret, geminiAsking, geminiSetupError, geminiTest) { state, secret, asking, error, test ->
            GeminiUi(state, secret, asking, error, test)
        }.combine(gemini.usage) { ui, usage -> ui.copy(usage = usage) }

    val uiState: StateFlow<SettingsUiState> =
        combine(
            repository.settings,
            access,
            asking,
            ai.providers(),
            combine(chatGptUi, geminiUi, ::Pair),
        ) { settings, access, asking, providers, (chatGpt, gemini) ->
            // Asking stops once what asked can post, however that came about.
            val stillAsking = asking?.takeUnless { access.canPostFor(it) }
            SettingsUiState.Loaded(settings, access, stillAsking, providers, chatGpt, gemini)
        }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), SettingsUiState.Loading)

    private val urls = Channel<String>(Channel.BUFFERED)

    /** A sign-in page to open in a Custom Tab. */
    val openSignIn: Flow<String> = urls.receiveAsFlow()

    private val writes = Mutex()

    init {
        // Signed in with no list yet: fetch it, so the Model row can say when a chosen model has gone.
        viewModelScope.launch {
            chatGpt.signIn.collect { if (it == SignInState.SignedIn && chatGpt.models.value == null) onChatGptModelsRefresh() }
        }
    }

    /** Moves [setting] by [delta], kept within its range. */
    fun onStep(setting: StepperSetting, delta: Int) = update { current ->
        val old = setting.valueIn(current)
        val new = (old + delta).coerceIn(setting.range)
        if (new == old) return@update
        when (setting) {
            StepperSetting.DINNER_PORTIONS -> repository.setDinnerPortions(new)
            StepperSetting.LUNCH_PORTIONS -> repository.setLunchPortions(new)
            StepperSetting.USE_SOON_WINDOW -> repository.setUseSoonWindowDays(new)
            StepperSetting.MAX_LEFTOVER_DAYS -> repository.setMaxLeftoverDays(new)
        }
    }

    fun onDinnerTimeChange(time: LocalTime) = update { repository.setDinnerTime(time) }

    /** The weeknight cook-time limit in minutes; `null` is no limit. */
    fun onMaxCookWeeknightChange(minutes: Int?) = update { repository.setMaxCookMinutesWeeknight(minutes) }

    /** The weekend cook-time limit in minutes; `null` is no limit. */
    fun onMaxCookWeekendChange(minutes: Int?) = update { repository.setMaxCookMinutesWeekend(minutes) }

    /** Adds [day] to the weekend days, or takes it out. */
    fun onToggleWeekendDay(day: DayOfWeek) = update { current ->
        val days = current.weekendDays
        repository.setWeekendDays(if (day in days) days - day else days + day)
    }

    // ---- Nutrition ----

    /** Adds [nutrient] to the nutrients to favour, or takes it out (#69 AC1). */
    fun onToggleFavourNutrient(nutrient: Nutrient) = update { current ->
        if (nutrient !in Settings.FAVOURABLE_NUTRIENTS) return@update
        val nutrients = current.favourNutrients
        repository.setFavourNutrients(if (nutrient in nutrients) nutrients - nutrient else nutrients + nutrient)
    }

    /** Adds [nutrient] to the nutrients to go easy on, or takes it out (#69 AC1). */
    fun onToggleGoEasyNutrient(nutrient: Nutrient) = update { current ->
        if (nutrient !in Settings.GO_EASY_NUTRIENTS) return@update
        val nutrients = current.goEasyNutrients
        repository.setGoEasyNutrients(if (nutrient in nutrients) nutrients - nutrient else nutrients + nutrient)
    }

    /** Saves the "High in protein" threshold; values outside [PROTEIN_THRESHOLD_RANGE] are ignored. */
    fun onProteinThresholdChange(grams: Int) {
        if (grams !in PROTEIN_THRESHOLD_RANGE) return
        update { current -> if (current.proteinThresholdGrams != grams) repository.setProteinThresholdGrams(grams) }
    }

    // ---- Notifications ----

    /**
     * Turns the daily digest on or off. On saves at once and, when notifications can't be posted,
     * explains the digest before asking for the permission, as Today does (#52 AC7).
     */
    fun onDigestEnabledChange(enabled: Boolean) {
        update { repository.setDigestEnabled(enabled) }
        askIfBlocked(enabled, NotificationPrompt.DIGEST)
    }

    /** Allow notifications on the explanation: it closes while the screen asks for the permission. */
    fun onNotificationPromptAllow() {
        asking.value = null
    }

    /**
     * The system notification permission dialog was answered. The digest or nudge stays on either
     * way. Whether each can post is read again rather than taken from the answer: the permission
     * alone isn't enough while the app's notifications or that feature's channel are off.
     */
    fun onNotificationPermissionResult() {
        asking.value = null
        access.update { it.copy(canPost = notifications.canPost(), nudgeCanPost = nudgeNotifications.canPost()) }
        markPromptAnswered()
    }

    /** Not now on the explanation: the digest stays on and shows on Today; the nudge stays on, unseen. */
    fun onNotificationPromptDismiss() {
        asking.value = null
        markPromptAnswered()
    }

    fun onDigestTimeChange(time: LocalTime) = update { repository.setDigestTime(time) }

    /**
     * Turns exact timing on or off. Turning it on without the Alarms & reminders permission saves
     * nothing and returns true: the screen opens the system page, then calls [onExactPermissionResult].
     */
    fun onExactTimingChange(exact: Boolean): Boolean {
        val canExact = scheduler.canScheduleExact()
        access.update { it.copy(canScheduleExact = canExact) }
        if (exact && !canExact) return true
        update { repository.setDigestExactTiming(exact) }
        return false
    }

    /** Back from the Alarms & reminders page: exact timing is on if the permission was granted. */
    fun onExactPermissionResult() {
        access.value = readAccess()
        if (access.value.canScheduleExact) update { repository.setDigestExactTiming(true) }
    }

    /**
     * Turns the weekly nudge on or off (#53 AC4). Saving is all it takes: the nudge reschedules
     * itself. On, when it can't notify, explains it and asks for the permission, as the digest does.
     */
    fun onNudgeEnabledChange(enabled: Boolean) {
        update { repository.setWeeklyNudgeEnabled(enabled) }
        askIfBlocked(enabled, NotificationPrompt.NUDGE)
    }

    fun onNudgeDayChange(day: DayOfWeek) = update { repository.setWeeklyNudgeDay(day) }

    fun onNudgeTimeChange(time: LocalTime) = update { repository.setWeeklyNudgeTime(time) }

    // ---- AI ----

    /** Turns AI on or off. Off hides every AI action; nothing is sent to any provider. */
    fun onAiEnabledChange(enabled: Boolean) = update { repository.setAiEnabled(enabled) }

    /** Download on a provider's row: starts its model download; progress shows in the row. */
    fun onAiDownload(provider: AiProvider) {
        viewModelScope.launch { ai.download(provider) }
    }

    fun onPreferredCloudAiChange(cloud: CloudAi) = update { repository.setPreferredCloudAi(cloud) }

    /** Continue with ChatGPT (or Try again): starts the sign-in and opens its page. */
    fun onChatGptSignIn() {
        viewModelScope.launch { chatGpt.startSignIn()?.let { urls.send(it) } }
    }

    /** Cancel while waiting, or the browser couldn't be opened. */
    fun onChatGptCancel() {
        viewModelScope.launch { chatGpt.cancelSignIn() }
    }

    fun onChatGptDismiss() = chatGpt.dismissSignInResult()

    fun onChatGptSignOut() {
        chatGptTest.value = null
        viewModelScope.launch { chatGpt.signOut() }
    }

    /** Fetches ChatGPT's model list again, as the Model choice opens. */
    fun onChatGptModelsRefresh() {
        if (modelsLoad.value == ModelsLoad.LOADING) return
        modelsLoad.value = ModelsLoad.LOADING
        viewModelScope.launch {
            modelsLoad.value = if (chatGpt.refreshModels()) ModelsLoad.IDLE else ModelsLoad.FAILED
        }
    }

    /** Saves the ChatGPT model; null is Automatic. */
    fun onChatGptModelChange(slug: String?) = update { current ->
        if (current.chatGptModel != slug) repository.setChatGptModel(slug)
    }

    /** Debug builds only: Test ChatGPT. */
    fun onChatGptTest() {
        chatGptTest.value = "…"
        viewModelScope.launch { chatGptTest.value = chatGpt.testCall() }
    }

    /** Set up from a picked google-services.json: its text, or null when it couldn't be read. */
    fun onGeminiFile(text: String?) {
        if (text == null) {
            geminiSetupError.value = GeminiSetupError.UNREADABLE
            return
        }
        setUpGemini(GeminiConfig.fromGoogleServices(text, BuildConfig.APPLICATION_ID))
    }

    /** Set up from values typed in. */
    fun onGeminiValues(projectId: String, appId: String, apiKey: String) =
        setUpGemini(GeminiConfig.of(projectId, appId, apiKey))

    /** Saves good values, then shows the notice unless it was already accepted; otherwise says what's wrong. */
    private fun setUpGemini(result: ConfigResult) {
        when (result) {
            is ConfigResult.Ok -> viewModelScope.launch {
                geminiTest.value = null
                gemini.setUp(result.config)
                if ((gemini.state.value as? GeminiState.SetUp)?.accepted != true) geminiAsking.value = true
            }
            ConfigResult.NotGoogleServices -> geminiSetupError.value = GeminiSetupError.NOT_GOOGLE_SERVICES
            is ConfigResult.NoAppForPackage -> geminiSetupError.value = GeminiSetupError.NO_APP_FOR_PACKAGE
            is ConfigResult.Invalid -> geminiSetupError.value = when (result.field) {
                ConfigField.PROJECT_ID -> GeminiSetupError.PROJECT_ID
                ConfigField.APP_ID -> GeminiSetupError.APP_ID
                ConfigField.API_KEY -> GeminiSetupError.API_KEY
            }
        }
    }

    fun onGeminiSetupErrorDismiss() {
        geminiSetupError.value = null
    }

    /** Turn on: shows the one-time notice. */
    fun onGeminiTurnOn() {
        geminiAsking.value = true
    }

    /** Turn on in the notice: remembered; Gemini can be used from now on. */
    fun onGeminiNoticeAccept() {
        geminiAsking.value = false
        viewModelScope.launch { gemini.setAccepted(true) }
    }

    /** Not now in the notice: nothing is sent and Gemini stays off. */
    fun onGeminiNoticeDismiss() {
        geminiAsking.value = false
    }

    /** Turn off: withdraws the consent; Gemini isn't used until it's turned on again. */
    fun onGeminiTurnOff() {
        viewModelScope.launch { gemini.setAccepted(false) }
    }

    /** Remove on the confirmation: deletes Gemini's values and consent. */
    fun onGeminiRemove() {
        geminiTest.value = null
        viewModelScope.launch { gemini.remove() }
    }

    /** Debug builds only: Test Gemini. */
    fun onGeminiTest() {
        geminiTest.value = "…"
        viewModelScope.launch { geminiTest.value = gemini.testCall() }
    }

    /** Re-reads what the system allows: it may have changed in system settings. */
    fun onResume() {
        access.value = readAccess()
    }

    private fun readAccess() = NotificationAccess(
        canPost = notifications.canPost(),
        canScheduleExact = scheduler.canScheduleExact(),
        nudgeCanPost = nudgeNotifications.canPost(),
    )

    private fun askIfBlocked(enabled: Boolean, prompt: NotificationPrompt) {
        access.value = readAccess()
        asking.value = prompt.takeIf { enabled && !access.value.canPostFor(it) }
    }

    private fun NotificationAccess.canPostFor(prompt: NotificationPrompt) = when (prompt) {
        NotificationPrompt.DIGEST -> canPost
        NotificationPrompt.NUDGE -> nudgeCanPost
    }

    // The prompt is answered here as it is on Today, so Today doesn't ask again.
    private fun markPromptAnswered() {
        viewModelScope.launch { digestState.setPromptAnswered() }
    }

    private fun update(block: suspend (Settings) -> Unit) {
        viewModelScope.launch { writes.withLock { block(repository.settings.first()) } }
    }

    companion object {
        /** Cook-time limits offered besides No limit, in minutes. */
        val COOK_TIME_CHOICES = listOf(15, 20, 30, 45, 60, 90, 120)

        /** Protein per serving, in grams, the "High in protein" threshold can be set to. */
        val PROTEIN_THRESHOLD_RANGE = 1..100

        /** [text] as a protein threshold: a whole number of grams in [PROTEIN_THRESHOLD_RANGE], else null. */
        fun parseProteinThreshold(text: String): Int? {
            val trimmed = text.trim()
            if (trimmed.isEmpty() || !trimmed.all { it in '0'..'9' }) return null
            return trimmed.toIntOrNull()?.takeIf { it in PROTEIN_THRESHOLD_RANGE }
        }

        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
