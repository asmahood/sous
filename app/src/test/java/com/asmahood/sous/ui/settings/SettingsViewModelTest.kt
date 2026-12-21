package com.asmahood.sous.ui.settings

import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiProviderStatus
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.CloudAi
import com.asmahood.sous.ai.FakeAiProvider
import com.asmahood.sous.ai.chatgpt.ChatGptModel
import com.asmahood.sous.ai.chatgpt.FakeChatGptAccount
import com.asmahood.sous.ai.chatgpt.SignInState
import com.asmahood.sous.ai.gemini.FakeGeminiAccount
import com.asmahood.sous.ai.gemini.GeminiModel
import com.asmahood.sous.ai.gemini.GeminiState
import com.asmahood.sous.ai.gemini.GeminiUsage
import com.asmahood.sous.ai.gemini.TEST_CONFIG
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.notifications.digest.DigestScheduler
import com.asmahood.sous.notifications.digest.FakeDigestNotifications
import com.asmahood.sous.notifications.digest.FakeDigestStateStore
import com.asmahood.sous.notifications.nudge.FakeNudgeNotifications
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import java.time.DayOfWeek
import java.time.LocalTime
import app.cash.turbine.test
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class SettingsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val fakeRepository = FakeSettingsRepository(Settings(dinnerPortions = 4))
    private val notifications = FakeDigestNotifications(allowed = true)
    private val fakeScheduler = ExactScheduler()
    private val fakeDigestState = FakeDigestStateStore()
    private val nudgeNotifications = FakeNudgeNotifications(allowed = true)
    private val nano = FakeAiProvider(name = "Nano", initial = AiAvailability.NeedsDownload)
    private val chatGpt = FakeChatGptAccount()
    private val gemini = FakeGeminiAccount()
    private val subject by lazy {
        SettingsViewModel(
            fakeRepository,
            notifications,
            fakeScheduler,
            fakeDigestState,
            nudgeNotifications,
            AiRouter(fakeRepository, setOf(nano)),
            chatGpt,
            gemini,
        )
    }

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val viewModel get() = subject.also { settle() }

    /** The fakes, likewise: what they recorded after the work queued so far. */
    private val repository get() = settle().let { fakeRepository }
    private val scheduler get() = settle().let { fakeScheduler }
    private val digestState get() = settle().let { fakeDigestState }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private val saved get() = repository.settings.value
    private val loaded get() = viewModel.uiState.value as SettingsUiState.Loaded
    private val shown get() = loaded.settings

    /** A [DigestScheduler] whose Alarms & reminders permission is [exactAllowed]; it must never be rescheduled from here. */
    private class ExactScheduler(var exactAllowed: Boolean = false) : DigestScheduler {
        var reschedules = 0
        override fun start() = Unit
        override suspend fun reschedule() {
            reschedules++
        }
        override fun canScheduleExact(): Boolean = exactAllowed
    }

    private fun runWithState(block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `shows the saved settings`() = runWithState {
        assertEquals(saved, shown)
    }

    @Test
    fun `shows a change saved elsewhere`() = runWithState {
        repository.settings.update { it.copy(lunchPortions = 3) }
        assertEquals(3, shown.lunchPortions)
    }

    @Test
    fun `steppers save each step at once`() = runWithState {
        viewModel.onStep(StepperSetting.DINNER_PORTIONS, 1)
        viewModel.onStep(StepperSetting.LUNCH_PORTIONS, 1)
        viewModel.onStep(StepperSetting.USE_SOON_WINDOW, 1)
        viewModel.onStep(StepperSetting.MAX_LEFTOVER_DAYS, -1)

        assertEquals(5, saved.dinnerPortions)
        assertEquals(2, saved.lunchPortions)
        assertEquals(3, saved.useSoonWindowDays)
        assertEquals(1, saved.maxLeftoverDays)
        assertEquals(saved, shown)
    }

    @Test
    fun `steppers stop at the ends of their range`() = runWithState {
        repository.settings.update {
            it.copy(dinnerPortions = 20, lunchPortions = 1, useSoonWindowDays = 1, maxLeftoverDays = 7)
        }
        viewModel.onStep(StepperSetting.DINNER_PORTIONS, 1)
        viewModel.onStep(StepperSetting.LUNCH_PORTIONS, -1)
        viewModel.onStep(StepperSetting.USE_SOON_WINDOW, -1)
        viewModel.onStep(StepperSetting.MAX_LEFTOVER_DAYS, 1)

        assertEquals(20, saved.dinnerPortions)
        assertEquals(1, saved.lunchPortions)
        assertEquals(1, saved.useSoonWindowDays)
        assertEquals(7, saved.maxLeftoverDays)
    }

    @Test
    fun `quick steps while a save is in flight all count`() = runWithState {
        repository.writesOpen.value = false
        repeat(3) { viewModel.onStep(StepperSetting.DINNER_PORTIONS, 1) }
        viewModel.onToggleWeekendDay(DayOfWeek.FRIDAY)
        viewModel.onToggleWeekendDay(DayOfWeek.SUNDAY)
        repository.writesOpen.value = true

        assertEquals(7, saved.dinnerPortions)
        assertEquals(setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY), saved.weekendDays)
    }

    @Test
    fun `dinner time saves`() = runWithState {
        viewModel.onDinnerTimeChange(LocalTime.of(19, 30))
        assertEquals(LocalTime.of(19, 30), saved.dinnerTime)
    }

    @Test
    fun `cook-time limits save, and No limit saves null`() = runWithState {
        viewModel.onMaxCookWeeknightChange(null)
        viewModel.onMaxCookWeekendChange(90)

        assertNull(saved.maxCookMinutesWeeknight)
        assertEquals(90, saved.maxCookMinutesWeekend)
    }

    @Test
    fun `nutrition preferences start with nothing selected and a 20 g threshold`() = runWithState {
        assertEquals(emptySet<Nutrient>(), shown.favourNutrients)
        assertEquals(emptySet<Nutrient>(), shown.goEasyNutrients)
        assertEquals(20, shown.proteinThresholdGrams)
    }

    @Test
    fun `toggling a nutrient to favour adds or removes it`() = runWithState {
        viewModel.onToggleFavourNutrient(Nutrient.FIBRE)
        viewModel.onToggleFavourNutrient(Nutrient.IRON)
        assertEquals(setOf(Nutrient.FIBRE, Nutrient.IRON), saved.favourNutrients)

        viewModel.onToggleFavourNutrient(Nutrient.FIBRE)
        assertEquals(setOf(Nutrient.IRON), saved.favourNutrients)
        assertEquals(saved, shown)
    }

    @Test
    fun `toggling a nutrient to go easy on adds or removes it`() = runWithState {
        viewModel.onToggleGoEasyNutrient(Nutrient.SODIUM)
        viewModel.onToggleGoEasyNutrient(Nutrient.SAT_TRANS_FAT)
        assertEquals(setOf(Nutrient.SODIUM, Nutrient.SAT_TRANS_FAT), saved.goEasyNutrients)

        viewModel.onToggleGoEasyNutrient(Nutrient.SODIUM)
        assertEquals(setOf(Nutrient.SAT_TRANS_FAT), saved.goEasyNutrients)
        assertEquals(emptySet<Nutrient>(), saved.favourNutrients)
    }

    @Test
    fun `a nutrient outside its group is not saved`() = runWithState {
        viewModel.onToggleFavourNutrient(Nutrient.SODIUM)
        viewModel.onToggleGoEasyNutrient(Nutrient.FIBRE)

        assertEquals(emptySet<Nutrient>(), saved.favourNutrients)
        assertEquals(emptySet<Nutrient>(), saved.goEasyNutrients)
    }

    @Test
    fun `quick nutrient toggles each apply to the latest saved set`() = runWithState {
        Settings.FAVOURABLE_NUTRIENTS.forEach(viewModel::onToggleFavourNutrient)
        Settings.GO_EASY_NUTRIENTS.forEach(viewModel::onToggleGoEasyNutrient)

        assertEquals(Settings.FAVOURABLE_NUTRIENTS, saved.favourNutrients)
        assertEquals(Settings.GO_EASY_NUTRIENTS, saved.goEasyNutrients)
    }

    @Test
    fun `the protein threshold saves within 1 to 100 g`() = runWithState {
        viewModel.onProteinThresholdChange(25)
        assertEquals(25, saved.proteinThresholdGrams)
        viewModel.onProteinThresholdChange(1)
        assertEquals(1, saved.proteinThresholdGrams)
        viewModel.onProteinThresholdChange(100)
        assertEquals(100, saved.proteinThresholdGrams)
        assertEquals(saved, shown)
    }

    @Test
    fun `a protein threshold outside 1 to 100 g is ignored`() = runWithState {
        viewModel.onProteinThresholdChange(0)
        viewModel.onProteinThresholdChange(-5)
        viewModel.onProteinThresholdChange(101)

        assertEquals(20, saved.proteinThresholdGrams)
    }

    @Test
    fun `parses a protein threshold only as whole grams in range`() {
        assertEquals(25, SettingsViewModel.parseProteinThreshold("25"))
        assertEquals(25, SettingsViewModel.parseProteinThreshold(" 25 "))
        assertEquals(1, SettingsViewModel.parseProteinThreshold("1"))
        assertEquals(100, SettingsViewModel.parseProteinThreshold("100"))
        assertEquals(7, SettingsViewModel.parseProteinThreshold("007"))
        listOf("", "  ", "0", "101", "1000", "-5", "1.5", "abc", "2O", "99999999999").forEach {
            assertNull("\"$it\"", SettingsViewModel.parseProteinThreshold(it))
        }
    }

    @Test
    fun `toggling a weekend day adds or removes it`() = runWithState {
        viewModel.onToggleWeekendDay(DayOfWeek.SATURDAY)
        assertEquals(setOf(DayOfWeek.SUNDAY), saved.weekendDays)
        viewModel.onToggleWeekendDay(DayOfWeek.SUNDAY)
        assertEquals(emptySet<DayOfWeek>(), saved.weekendDays)
        viewModel.onToggleWeekendDay(DayOfWeek.FRIDAY)
        assertEquals(setOf(DayOfWeek.FRIDAY), saved.weekendDays)
    }

    // ---- Notifications ----

    @Test
    fun `turning the digest off saves it`() = runWithState {
        viewModel.onDigestEnabledChange(false)
        assertFalse(saved.digestEnabled)
        assertFalse(loaded.askingNotifications)
    }

    @Test
    fun `turning the digest on with notifications allowed saves it without asking`() = runWithState {
        repository.settings.update { it.copy(digestEnabled = false) }
        viewModel.onDigestEnabledChange(true)
        assertTrue(saved.digestEnabled)
        assertFalse(loaded.askingNotifications)
        assertFalse(loaded.digestBlocked)
    }

    @Test
    fun `turning the digest on without notifications saves it and asks`() = runWithState {
        repository.settings.update { it.copy(digestEnabled = false) }
        notifications.allowed = false
        viewModel.onDigestEnabledChange(true)
        assertTrue(saved.digestEnabled)
        assertTrue(loaded.askingNotifications)
    }

    @Test
    fun `allowing closes the explanation, and a grant unblocks the digest`() = runWithState {
        notifications.allowed = false
        viewModel.onDigestEnabledChange(true)
        viewModel.onNotificationPromptAllow()
        assertFalse(loaded.askingNotifications)

        notifications.allowed = true
        viewModel.onNotificationPermissionResult()
        assertFalse(loaded.digestBlocked)
        assertTrue(saved.digestEnabled)
        assertTrue(digestState.state.value.promptAnswered)
    }

    @Test
    fun `declining keeps the digest on and blocked, so it shows on Today`() = runWithState {
        notifications.allowed = false
        viewModel.onDigestEnabledChange(true)
        viewModel.onNotificationPromptAllow()
        viewModel.onNotificationPermissionResult()
        assertTrue(saved.digestEnabled)
        assertTrue(loaded.digestBlocked)
        assertFalse(loaded.askingNotifications)
        assertTrue(digestState.state.value.promptAnswered)
    }

    @Test
    fun `Not now keeps the digest on and answers the prompt`() = runWithState {
        notifications.allowed = false
        viewModel.onDigestEnabledChange(true)
        viewModel.onNotificationPromptDismiss()
        assertTrue(saved.digestEnabled)
        assertTrue(loaded.digestBlocked)
        assertFalse(loaded.askingNotifications)
        assertTrue(digestState.state.value.promptAnswered)
    }

    @Test
    fun `a digest that's off isn't blocked`() = runWithState {
        notifications.allowed = false
        viewModel.onDigestEnabledChange(false)
        assertFalse(loaded.digestBlocked)
        assertFalse(loaded.askingNotifications)
    }

    @Test
    fun `digest time saves`() = runWithState {
        viewModel.onDigestTimeChange(LocalTime.of(16, 15))
        assertEquals(LocalTime.of(16, 15), saved.digestTime)
    }

    @Test
    fun `exact timing on with the permission saves it`() = runWithState {
        scheduler.exactAllowed = true
        assertFalse(viewModel.onExactTimingChange(true))
        assertTrue(saved.digestExactTiming)
        assertTrue(loaded.exactTiming)
    }

    @Test
    fun `exact timing on without the permission asks for it and saves only once granted`() = runWithState {
        assertTrue(viewModel.onExactTimingChange(true))
        assertFalse(saved.digestExactTiming)

        viewModel.onExactPermissionResult()
        assertFalse(saved.digestExactTiming)

        scheduler.exactAllowed = true
        viewModel.onExactPermissionResult()
        assertTrue(saved.digestExactTiming)
        assertTrue(loaded.exactTiming)
    }

    @Test
    fun `exact timing off saves it`() = runWithState {
        repository.settings.update { it.copy(digestExactTiming = true) }
        scheduler.exactAllowed = true
        assertFalse(viewModel.onExactTimingChange(false))
        assertFalse(saved.digestExactTiming)
    }

    @Test
    fun `saved exact timing without the permission shows as off`() = runWithState {
        repository.settings.update { it.copy(digestExactTiming = true) }
        assertFalse(loaded.exactTiming)
    }

    @Test
    fun `resuming re-reads what the system allows`() = runWithState {
        assertTrue(loaded.notifications.canPost)
        assertFalse(loaded.notifications.canScheduleExact)

        notifications.allowed = false
        scheduler.exactAllowed = true
        viewModel.onResume()

        assertEquals(NotificationAccess(canPost = false, canScheduleExact = true), loaded.notifications)
    }

    @Test
    fun `the screen never reschedules the digest itself`() = runWithState {
        scheduler.exactAllowed = true
        viewModel.onDigestEnabledChange(false)
        viewModel.onDigestEnabledChange(true)
        viewModel.onDigestTimeChange(LocalTime.of(18, 0))
        viewModel.onExactTimingChange(true)
        viewModel.onExactPermissionResult()
        viewModel.onResume()
        assertEquals(0, scheduler.reschedules)
    }

    // ---- Weekly nudge ----

    @Test
    fun `the nudge is off by default, on Sunday at 10`() = runWithState {
        assertFalse(shown.weeklyNudgeEnabled)
        assertEquals(DayOfWeek.SUNDAY, shown.weeklyNudgeDay)
        assertEquals(LocalTime.of(10, 0), shown.weeklyNudgeTime)
        assertFalse(loaded.nudgeBlocked)
    }

    @Test
    fun `turning the nudge on with notifications allowed saves it without asking`() = runWithState {
        viewModel.onNudgeEnabledChange(true)
        assertTrue(saved.weeklyNudgeEnabled)
        assertFalse(loaded.askingNotifications)
        assertFalse(loaded.nudgeBlocked)
    }

    @Test
    fun `turning the nudge off saves it`() = runWithState {
        repository.settings.update { it.copy(weeklyNudgeEnabled = true) }
        viewModel.onNudgeEnabledChange(false)
        assertFalse(saved.weeklyNudgeEnabled)
        assertFalse(loaded.askingNotifications)
    }

    @Test
    fun `turning the nudge on when it can't notify saves it and asks about the nudge`() = runWithState {
        nudgeNotifications.allowed = false
        viewModel.onNudgeEnabledChange(true)
        assertTrue(saved.weeklyNudgeEnabled)
        assertEquals(NotificationPrompt.NUDGE, loaded.askingFor)
        assertTrue(loaded.nudgeBlocked)
        // The digest can still post, so it isn't blocked.
        assertFalse(loaded.digestBlocked)
    }

    @Test
    fun `the digest's prompt asks about the digest`() = runWithState {
        notifications.allowed = false
        viewModel.onDigestEnabledChange(true)
        assertEquals(NotificationPrompt.DIGEST, loaded.askingFor)
    }

    @Test
    fun `a grant after the nudge's prompt unblocks the nudge and answers the prompt`() = runWithState {
        nudgeNotifications.allowed = false
        viewModel.onNudgeEnabledChange(true)
        viewModel.onNotificationPromptAllow()
        assertFalse(loaded.askingNotifications)

        nudgeNotifications.allowed = true
        viewModel.onNotificationPermissionResult()
        assertFalse(loaded.nudgeBlocked)
        assertTrue(saved.weeklyNudgeEnabled)
        assertTrue(digestState.state.value.promptAnswered)
    }

    @Test
    fun `Not now keeps the nudge on, blocked`() = runWithState {
        nudgeNotifications.allowed = false
        viewModel.onNudgeEnabledChange(true)
        viewModel.onNotificationPromptDismiss()
        assertTrue(saved.weeklyNudgeEnabled)
        assertTrue(loaded.nudgeBlocked)
        assertFalse(loaded.askingNotifications)
        assertTrue(digestState.state.value.promptAnswered)
    }

    @Test
    fun `a nudge that's off isn't blocked`() = runWithState {
        nudgeNotifications.allowed = false
        viewModel.onResume()
        assertFalse(loaded.nudgeBlocked)
    }

    @Test
    fun `nudge day and time save`() = runWithState {
        viewModel.onNudgeDayChange(DayOfWeek.SATURDAY)
        viewModel.onNudgeTimeChange(LocalTime.of(9, 30))
        assertEquals(DayOfWeek.SATURDAY, saved.weeklyNudgeDay)
        assertEquals(LocalTime.of(9, 30), saved.weeklyNudgeTime)
        assertEquals(saved, shown)
    }

    @Test
    fun `resuming re-reads whether the nudge can notify`() = runWithState {
        assertTrue(loaded.notifications.nudgeCanPost)
        nudgeNotifications.allowed = false
        viewModel.onResume()
        assertFalse(loaded.notifications.nudgeCanPost)
    }

    // ---- AI ----

    @Test
    fun `AI is on by default and the switch saves`() = runWithState {
        assertTrue(shown.aiEnabled)

        viewModel.onAiEnabledChange(false)

        assertFalse(saved.aiEnabled)
        assertFalse(shown.aiEnabled)
    }

    @Test
    fun `lists each AI provider with its status`() = runWithState {
        assertEquals(listOf(AiProviderStatus(nano, AiAvailability.NeedsDownload)), loaded.aiProviders)

        nano.availability.value = AiAvailability.Downloading(0.4f)

        assertEquals(listOf(AiProviderStatus(nano, AiAvailability.Downloading(0.4f))), loaded.aiProviders)
    }

    @Test
    fun `download starts the provider's download`() = runWithState {
        viewModel.onAiDownload(nano)
        settle()

        assertEquals(1, nano.downloads)
    }

    @Test
    fun `the preferred cloud AI saves`() = runWithState {
        assertEquals(CloudAi.GEMINI, shown.preferredCloudAi)

        viewModel.onPreferredCloudAiChange(CloudAi.CHATGPT)

        assertEquals(CloudAi.CHATGPT, saved.preferredCloudAi)
    }

    @Test
    fun `signing in to ChatGPT opens its page and shows the wait`() = runWithState {
        assertEquals(SignInState.SignedOut, loaded.chatGpt.signIn)

        viewModel.openSignIn.test {
            viewModel.onChatGptSignIn()
            settle()
            assertEquals("https://auth.example/authorize", awaitItem())
        }
        assertEquals(SignInState.Waiting, loaded.chatGpt.signIn)
    }

    @Test
    fun `ChatGPT cancel, sign out and test reach the account`() = runWithState {
        viewModel.onChatGptCancel()
        viewModel.onChatGptSignOut()
        viewModel.onChatGptDismiss()
        viewModel.onChatGptTest()
        settle()

        assertEquals(1, chatGpt.cancels)
        assertEquals(1, chatGpt.signOuts)
        assertEquals(1, chatGpt.dismissals)
        assertEquals("3 substitutes", loaded.chatGpt.test)
    }

    @Test
    fun `signed in, the plan's models load once for the Model choice`() = runWithState {
        assertEquals(0, chatGpt.refreshes)

        chatGpt.signIn.value = SignInState.SignedIn
        settle()

        assertEquals(1, chatGpt.refreshes)
        assertEquals(listOf("gpt-a", "gpt-b"), loaded.chatGpt.models?.map { it.slug })
        assertEquals(ModelsLoad.IDLE, loaded.chatGpt.modelsLoad)
    }

    @Test
    fun `the Model choice shows loading, then a failure`() = runWithState {
        chatGpt.plan = null
        chatGpt.refreshOpen.value = false

        viewModel.onChatGptModelsRefresh()
        assertEquals(ModelsLoad.LOADING, loaded.chatGpt.modelsLoad)

        chatGpt.refreshOpen.value = true
        settle()
        assertEquals(ModelsLoad.FAILED, loaded.chatGpt.modelsLoad)
    }

    @Test
    fun `choosing a ChatGPT model saves it, and Automatic clears it`() = runWithState {
        viewModel.onChatGptModelChange("gpt-b")
        assertEquals("gpt-b", saved.chatGptModel)

        viewModel.onChatGptModelChange(null)
        assertNull(saved.chatGptModel)
    }

    @Test
    fun `the Model row shows Automatic, the chosen model, or that it's gone`() {
        val models = listOf(ChatGptModel("gpt-a", "Model A"))
        assertEquals(ModelShown.Automatic, ChatGptUi(models = models).modelShown(null))
        assertEquals(ModelShown.Chosen("Model A"), ChatGptUi(models = models).modelShown("gpt-a"))
        assertEquals(ModelShown.Chosen("gpt-x"), ChatGptUi(models = null).modelShown("gpt-x"))
        assertEquals(ModelShown.Missing("gpt-x"), ChatGptUi(models = models).modelShown("gpt-x"))
    }

    // ---- Gemini (#341) ----

    @Test
    fun `typed values set Gemini up, then the notice shows`() = runWithState {
        assertEquals(GeminiState.NotSetUp, loaded.gemini.state)

        viewModel.onGeminiValues(TEST_CONFIG.projectId, TEST_CONFIG.appId, TEST_CONFIG.apiKey)
        settle()

        assertEquals(listOf(TEST_CONFIG), gemini.setUps)
        assertEquals(GeminiState.SetUp(accepted = false), loaded.gemini.state)
        assertTrue(loaded.gemini.askingNotice)
        assertEquals("debug-secret-1", loaded.gemini.appCheckSecret)
    }

    @Test
    fun `turning on in the notice is remembered, Not now sends nothing`() = runWithState {
        gemini.state.value = GeminiState.SetUp(accepted = false)
        viewModel.onGeminiTurnOn()
        assertTrue(loaded.gemini.askingNotice)
        viewModel.onGeminiNoticeDismiss()
        assertFalse(loaded.gemini.askingNotice)
        assertEquals(GeminiState.SetUp(accepted = false), loaded.gemini.state)

        viewModel.onGeminiTurnOn()
        viewModel.onGeminiNoticeAccept()
        settle()

        assertFalse(loaded.gemini.askingNotice)
        assertEquals(GeminiState.SetUp(accepted = true), loaded.gemini.state)

        viewModel.onGeminiTurnOff()
        settle()
        assertEquals(GeminiState.SetUp(accepted = false), loaded.gemini.state)
    }

    @Test
    fun `Gemini's model use reaches its row`() = runWithState {
        val usage = GeminiUsage(GeminiModel.FLASH_LITE_3_5, listOf(GeminiModel.FLASH_3_8))
        gemini.usage.value = usage
        settle()

        assertEquals(usage, loaded.gemini.usage)
    }

    @Test
    fun `setting up again once accepted doesn't ask again`() = runWithState {
        gemini.state.value = GeminiState.SetUp(accepted = true)

        viewModel.onGeminiValues(TEST_CONFIG.projectId, TEST_CONFIG.appId, TEST_CONFIG.apiKey)
        settle()

        assertFalse(loaded.gemini.askingNotice)
    }

    @Test
    fun `bad values and files say what's wrong and save nothing`() = runWithState {
        viewModel.onGeminiValues(TEST_CONFIG.projectId, "not-an-app-id", TEST_CONFIG.apiKey)
        assertEquals(GeminiSetupError.APP_ID, loaded.gemini.setupError)
        viewModel.onGeminiSetupErrorDismiss()
        assertNull(loaded.gemini.setupError)

        viewModel.onGeminiFile(null)
        assertEquals(GeminiSetupError.UNREADABLE, loaded.gemini.setupError)
        viewModel.onGeminiFile("""{"hello": 1}""")
        assertEquals(GeminiSetupError.NOT_GOOGLE_SERVICES, loaded.gemini.setupError)
        viewModel.onGeminiFile("""{"project_info": {"project_id": "sous-test1"}, "client": []}""")
        assertEquals(GeminiSetupError.NO_APP_FOR_PACKAGE, loaded.gemini.setupError)

        assertTrue(gemini.setUps.isEmpty())
    }

    @Test
    fun `remove and test reach the account`() = runWithState {
        gemini.state.value = GeminiState.SetUp(accepted = true)
        viewModel.onGeminiTest()
        settle()
        assertEquals("3 ideas", loaded.gemini.test)

        viewModel.onGeminiRemove()
        settle()

        assertEquals(1, gemini.removes)
        assertEquals(GeminiState.NotSetUp, loaded.gemini.state)
        assertNull(loaded.gemini.appCheckSecret)
        assertNull(loaded.gemini.test)
    }
}
