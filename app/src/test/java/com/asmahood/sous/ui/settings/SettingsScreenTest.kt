package com.asmahood.sous.ui.settings

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.data.backup.ExportResult
import com.asmahood.sous.data.backup.ImportSummary
import com.asmahood.sous.data.backup.ImportValidation
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiProvider
import com.asmahood.sous.ai.AiProviderStatus
import com.asmahood.sous.ai.CloudAi
import com.asmahood.sous.ai.FakeAiProvider
import com.asmahood.sous.ai.chatgpt.ChatGptModel
import com.asmahood.sous.ai.chatgpt.ModelUse
import com.asmahood.sous.ai.chatgpt.SignInFailure
import com.asmahood.sous.ai.chatgpt.SignInState
import com.asmahood.sous.ai.gemini.GeminiProblem
import com.asmahood.sous.ai.gemini.GeminiModel
import com.asmahood.sous.ai.gemini.GeminiState
import com.asmahood.sous.ai.gemini.GeminiUsage
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.backup.BackupUiState
import com.asmahood.sous.ui.theme.SousTheme
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(SousTestRunner::class)
@Config(qualifiers = "en")
class SettingsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val calls = mutableListOf<String>()

    private fun show(
        settings: Settings = Settings(dinnerPortions = 4),
        access: NotificationAccess = NotificationAccess(),
        askingFor: NotificationPrompt? = null,
        backup: BackupUiState = BackupUiState.Idle,
        aiProviders: List<AiProviderStatus> = emptyList(),
        chatGpt: ChatGptUi = ChatGptUi(),
        gemini: GeminiUi = GeminiUi(),
    ) {
        composeRule.setContent {
            SousTheme {
                SettingsContent(
                    state = SettingsUiState.Loaded(settings, access, askingFor, aiProviders, chatGpt, gemini),
                    actions = SettingsActions(
                        onBack = { calls += "back" },
                        onStep = { setting, delta -> calls += "step($setting,$delta)" },
                        onDinnerTimeChange = { calls += "dinnerTime($it)" },
                        onMaxCookWeeknightChange = { calls += "weeknight($it)" },
                        onMaxCookWeekendChange = { calls += "weekend($it)" },
                        onToggleWeekendDay = { calls += "toggle($it)" },
                        onOpenCatalog = { calls += "catalog" },
                        onOpenCuisinesAndTags = { calls += "cuisinesAndTags" },
                        onOpenStoreOrder = { calls += "storeOrder" },
                        onDigestEnabledChange = { calls += "digest($it)" },
                        onDigestTimeChange = { calls += "digestTime($it)" },
                        onExactTimingChange = { calls += "exact($it)" },
                        onAllowNotifications = { calls += "allow" },
                        onNotificationPromptDismiss = { calls += "notNow" },
                        onOpenNotificationSettings = { calls += "notificationSettings" },
                        onNudgeEnabledChange = { calls += "nudge($it)" },
                        onNudgeDayChange = { calls += "nudgeDay($it)" },
                        onNudgeTimeChange = { calls += "nudgeTime($it)" },
                        onToggleFavourNutrient = { calls += "favour($it)" },
                        onToggleGoEasyNutrient = { calls += "goEasy($it)" },
                        onProteinThresholdChange = { calls += "protein($it)" },
                        onExport = { calls += "export" },
                        onImport = { calls += "import" },
                        onConfirmImport = { calls += "confirmImport" },
                        onCancelImport = { calls += "cancelImport" },
                        onDismissBackup = { calls += "dismissBackup" },
                        onRestart = { calls += "restart" },
                        onAiEnabledChange = { calls += "ai($it)" },
                        onAiDownload = { calls += "aiDownload(${it.name})" },
                        onPreferredCloudAiChange = { calls += "preferred($it)" },
                        onChatGptSignIn = { calls += "chatGptSignIn" },
                        onChatGptCancel = { calls += "chatGptCancel" },
                        onChatGptSignOut = { calls += "chatGptSignOut" },
                        onChatGptManageUsage = { calls += "manageUsage" },
                        onChatGptModelsRefresh = { calls += "modelsRefresh" },
                        onChatGptModelChange = { calls += "model($it)" },
                        gemini = GeminiActions(
                            onChooseFile = { calls += "geminiFile" },
                            onValues = { p, a, k -> calls += "geminiValues($p,$a,$k)" },
                            onSetupErrorDismiss = { calls += "geminiErrorDismiss" },
                            onTurnOn = { calls += "geminiTurnOn" },
                            onNoticeAccept = { calls += "geminiAccept" },
                            onNoticeDismiss = { calls += "geminiNotNow" },
                            onTurnOff = { calls += "geminiTurnOff" },
                            onRemove = { calls += "geminiRemove" },
                            onTest = { calls += "geminiTest" },
                        ),
                    ),
                    backup = backup,
                )
            }
        }
    }

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun text(id: Int, vararg args: Any) = composeRule.onNodeWithText(string(id, *args))

    private fun fewer(label: Int) = composeRule.onNodeWithContentDescription(string(R.string.settings_step_fewer, string(label)))

    private fun more(label: Int) = composeRule.onNodeWithContentDescription(string(R.string.settings_step_more, string(label)))

    @Test
    fun `shows each section with the saved values`() {
        show(Settings(dinnerPortions = 4, lunchPortions = 2, dinnerTime = LocalTime.of(18, 0), useSoonWindowDays = 3, maxLeftoverDays = 1))

        text(R.string.settings_section_meals).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(string(R.string.settings_step_value, string(R.string.settings_dinner_portions), "4")).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(string(R.string.settings_step_value, string(R.string.settings_lunch_portions), "2")).assertIsDisplayed()
        composeRule.onNodeWithText("6:00 PM").assertIsDisplayed()
        text(R.string.settings_section_kitchen).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("3 days").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1 day").performScrollTo().assertIsDisplayed()
        text(R.string.settings_section_planning).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("45 min").performScrollTo().assertIsDisplayed()
        text(R.string.settings_no_limit).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the weekly nudge is offered off, with its day and time disabled`() {
        show()

        text(R.string.settings_nudge).performScrollTo().assertIsOff()
        text(R.string.settings_nudge_hint).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Sunday").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("10:00 AM").performScrollTo().assertIsDisplayed()
        text(R.string.settings_nudge_day).performScrollTo().performClick()
        text(R.string.settings_nudge_time).performScrollTo().performClick()

        text(R.string.action_cancel).assertDoesNotExist()
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `the nudge switch toggles it`() {
        show()
        text(R.string.settings_nudge).performScrollTo().performClick()
        assertEquals(listOf("nudge(true)"), calls)
    }

    @Test
    fun `with the nudge on, its day opens a day picker that saves the choice`() {
        show(Settings(weeklyNudgeEnabled = true))

        text(R.string.settings_nudge).performScrollTo().assertIsOn()
        text(R.string.settings_nudge_day).performScrollTo().performClick()
        composeRule.onNode(hasText("Sunday") and isSelectable()).assertIsSelected()
        composeRule.onNode(hasText("Saturday") and isSelectable()).assertIsNotSelected().performClick()

        assertEquals(listOf("nudgeDay(SATURDAY)"), calls)
        text(R.string.action_cancel).assertDoesNotExist()
    }

    @Test
    fun `with the nudge on, its time opens a time picker that saves on OK`() {
        show(Settings(weeklyNudgeEnabled = true, weeklyNudgeTime = LocalTime.of(9, 30)))

        text(R.string.settings_nudge_time).performScrollTo().performClick()
        text(R.string.action_ok).performClick()

        assertEquals(listOf("nudgeTime(09:30)"), calls)
    }

    @Test
    fun `a blocked nudge says it can't show and links to notification settings`() {
        show(Settings(weeklyNudgeEnabled = true), NotificationAccess(nudgeCanPost = false))

        text(R.string.settings_nudge_blocked).performScrollTo().assertIsDisplayed()
        text(R.string.settings_notification_settings).performScrollTo().performClick()

        assertEquals(listOf("notificationSettings"), calls)
    }

    @Test
    fun `the nudge's explanation names its day and time`() {
        show(Settings(weeklyNudgeEnabled = true), NotificationAccess(nudgeCanPost = false), askingFor = NotificationPrompt.NUDGE)

        text(R.string.nudge_prompt_body, "Sunday", "10:00 AM").assertIsDisplayed()
        text(R.string.digest_prompt_allow).performClick()

        assertEquals(listOf("allow"), calls)
    }

    @Test
    fun `stepper buttons step and stop at the ends of the range`() {
        show(Settings(dinnerPortions = 20, lunchPortions = 1))

        more(R.string.settings_dinner_portions).assertIsNotEnabled()
        fewer(R.string.settings_dinner_portions).assertIsEnabled().performClick()
        fewer(R.string.settings_lunch_portions).assertIsNotEnabled()
        more(R.string.settings_lunch_portions).performClick()
        more(R.string.settings_use_soon_window).performScrollTo().performClick()
        fewer(R.string.settings_max_leftover_days).performScrollTo().performClick()

        assertEquals(
            listOf(
                "step(DINNER_PORTIONS,-1)",
                "step(LUNCH_PORTIONS,1)",
                "step(USE_SOON_WINDOW,1)",
                "step(MAX_LEFTOVER_DAYS,-1)",
            ),
            calls,
        )
    }

    @Test
    fun `dinner time opens a time picker that saves on OK`() {
        show()

        text(R.string.settings_dinner_time).performClick()
        text(R.string.action_ok).performClick()

        assertEquals(listOf("dinnerTime(18:00)"), calls)
    }

    @Test
    fun `cancelling the time picker saves nothing`() {
        show()

        text(R.string.settings_dinner_time).performClick()
        text(R.string.action_cancel).performClick()

        assertEquals(emptyList<String>(), calls)
        text(R.string.action_ok).assertDoesNotExist()
    }

    @Test
    fun `choosing a weeknight cook time saves it and closes the dialog`() {
        show()

        text(R.string.settings_max_cook_weeknights).performScrollTo().performClick()
        composeRule.onNodeWithText("90 min").performClick()

        assertEquals(listOf("weeknight(90)"), calls)
        composeRule.onNodeWithText("90 min").assertDoesNotExist()
    }

    @Test
    fun `choosing No limit for weekends saves null`() {
        show(Settings(maxCookMinutesWeekend = 60))

        text(R.string.settings_max_cook_weekends).performScrollTo().performClick()
        text(R.string.settings_no_limit).performClick()

        assertEquals(listOf("weekend(null)"), calls)
    }

    @Test
    fun `a saved cook time that isn't a choice is still offered`() {
        show(Settings(maxCookMinutesWeeknight = 50))

        text(R.string.settings_max_cook_weeknights).performScrollTo().performClick()
        // The row and the dialog's option.
        composeRule.onAllNodesWithText("50 min").assertCountEquals(2)
        composeRule.onNodeWithText("15 min").assertIsDisplayed()
    }

    @Test
    fun `weekend day chips show the saved days and toggle`() {
        show(Settings(weekendDays = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)))

        composeRule.onNodeWithText("Sat").performScrollTo().assertIsSelected()
        composeRule.onNodeWithText("Fri").performScrollTo().assertIsNotSelected().performClick()

        assertEquals(listOf("toggle(FRIDAY)"), calls)
    }

    @Test
    fun `nutrition shows its hint, unselected chips and the 20 g threshold by default`() {
        show(Settings())

        text(R.string.settings_section_nutrition).performScrollTo().assertIsDisplayed()
        text(R.string.settings_nutrition_hint).performScrollTo().assertIsDisplayed()
        listOf("Fibre", "Iron", "Calcium", "Protein", "Sodium", "Sugars", "Saturated fat").forEach {
            composeRule.onNodeWithText(it).performScrollTo().assertIsNotSelected()
        }
        text(R.string.settings_nutrition_protein_threshold_value, 20).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `nutrient chips show the saved preferences and toggle`() {
        show(Settings(favourNutrients = setOf(Nutrient.FIBRE), goEasyNutrients = setOf(Nutrient.SODIUM)))

        composeRule.onNodeWithText("Fibre").performScrollTo().assertIsSelected()
        composeRule.onNodeWithText("Sodium").performScrollTo().assertIsSelected()
        composeRule.onNodeWithText("Iron").performScrollTo().assertIsNotSelected().performClick()
        composeRule.onNodeWithText("Saturated fat").performScrollTo().assertIsNotSelected().performClick()
        composeRule.onNodeWithText("Fibre").performClick()

        assertEquals(listOf("favour(IRON)", "goEasy(SAT_TRANS_FAT)", "favour(FIBRE)"), calls)
    }

    @Test
    fun `the protein threshold dialog saves a whole number of grams`() {
        show(Settings(proteinThresholdGrams = 20))

        text(R.string.settings_nutrition_protein_threshold).performScrollTo().performClick()
        composeRule.onNodeWithText("20").performTextReplacement("25")
        text(R.string.action_save).assertIsEnabled().performClick()

        assertEquals(listOf("protein(25)"), calls)
        composeRule.onNodeWithText(string(R.string.settings_nutrition_protein_threshold_field)).assertDoesNotExist()
    }

    @Test
    fun `the protein threshold dialog explains and refuses a value out of range`() {
        show(Settings(proteinThresholdGrams = 20))
        val error = string(R.string.settings_nutrition_protein_threshold_error, 1, 100)

        text(R.string.settings_nutrition_protein_threshold).performScrollTo().performClick()
        composeRule.onNodeWithText(error).assertDoesNotExist()
        composeRule.onNodeWithText("20").performTextReplacement("0")
        composeRule.onNodeWithText(error).assertIsDisplayed()
        text(R.string.action_save).assertIsNotEnabled()
        composeRule.onNodeWithText("0").performTextReplacement("150")
        composeRule.onNodeWithText(error).assertIsDisplayed()
        text(R.string.action_save).assertIsNotEnabled()
        composeRule.onNodeWithText("150").performTextReplacement("")
        text(R.string.action_save).assertIsNotEnabled()

        text(R.string.action_cancel).performClick()
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `link rows open the catalog, cuisines and tags, and store section order`() {
        show()

        text(R.string.settings_catalog).performScrollTo().performClick()
        text(R.string.settings_cuisines_tags).performScrollTo().performClick()
        text(R.string.settings_store_order).performScrollTo().performClick()
        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()

        assertEquals(listOf("catalog", "cuisinesAndTags", "storeOrder", "back"), calls)
    }

    // ---- Notifications ----

    @Test
    fun `notifications section shows the digest, its time and exact timing`() {
        show(Settings(digestEnabled = true, digestTime = LocalTime.of(17, 0), digestExactTiming = false))

        text(R.string.settings_section_notifications).performScrollTo().assertIsDisplayed()
        text(R.string.settings_digest).performScrollTo().assertIsOn()
        text(R.string.settings_digest_hint).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("5:00 PM").performScrollTo().assertIsDisplayed()
        text(R.string.settings_exact_timing).performScrollTo().assertIsOff().assertIsEnabled()
        text(R.string.settings_exact_timing_off_hint).performScrollTo().assertIsDisplayed()
        text(R.string.settings_notification_settings).assertDoesNotExist()
    }

    @Test
    fun `exact timing on with the permission says it arrives on time`() {
        show(Settings(digestExactTiming = true), NotificationAccess(canScheduleExact = true))

        text(R.string.settings_exact_timing).performScrollTo().assertIsOn()
        text(R.string.settings_exact_timing_on_hint).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `exact timing saved on without the permission shows off`() {
        show(Settings(digestExactTiming = true), NotificationAccess(canScheduleExact = false))

        text(R.string.settings_exact_timing).performScrollTo().assertIsOff()
        text(R.string.settings_exact_timing_off_hint).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `with the digest off, its time and exact timing are disabled`() {
        show(Settings(digestEnabled = false))

        text(R.string.settings_digest).performScrollTo().assertIsOff()
        text(R.string.settings_digest_time).performScrollTo().performClick()
        text(R.string.settings_exact_timing).performScrollTo().assertIsNotEnabled().performClick()

        text(R.string.action_ok).assertDoesNotExist()
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `blocked notifications say the digest shows on Today and link to notification settings`() {
        show(Settings(digestEnabled = true), NotificationAccess(canPost = false))

        text(R.string.settings_digest_blocked).performScrollTo().assertIsDisplayed()
        text(R.string.settings_notification_settings).performScrollTo().performClick()

        assertEquals(listOf("notificationSettings"), calls)
    }

    @Test
    fun `switches toggle the digest and exact timing`() {
        show(Settings(digestEnabled = true, digestExactTiming = false))

        text(R.string.settings_exact_timing).performScrollTo().performClick()
        text(R.string.settings_digest).performScrollTo().performClick()

        assertEquals(listOf("exact(true)", "digest(false)"), calls)
    }

    @Test
    fun `digest time opens a time picker that saves on OK`() {
        show(Settings(digestTime = LocalTime.of(17, 0)))

        text(R.string.settings_digest_time).performScrollTo().performClick()
        text(R.string.action_ok).performClick()

        assertEquals(listOf("digestTime(17:00)"), calls)
    }

    @Test
    fun `the explanation asks for notifications or not now`() {
        show(Settings(digestTime = LocalTime.of(17, 0)), NotificationAccess(canPost = false), askingFor = NotificationPrompt.DIGEST)

        text(R.string.digest_prompt_body, "5:00 PM").assertIsDisplayed()
        text(R.string.digest_prompt_allow).performClick()
        text(R.string.digest_prompt_not_now).performClick()

        assertEquals(listOf("allow", "notNow"), calls)
    }

    // ---- Your data ----

    @Test
    fun `your data offers export and import`() {
        show()

        text(R.string.settings_section_your_data).performScrollTo().assertIsDisplayed()
        text(R.string.backup_export_hint).performScrollTo().assertIsDisplayed()
        text(R.string.backup_export).performScrollTo().performClick()
        text(R.string.backup_import_hint).performScrollTo().assertIsDisplayed()
        text(R.string.backup_import).performScrollTo().performClick()

        assertEquals(listOf("export", "import"), calls)
    }

    @Test
    fun `each step in progress shows what it's doing`() {
        var backup by mutableStateOf<BackupUiState>(BackupUiState.Exporting)
        composeRule.setContent {
            SousTheme { SettingsContent(SettingsUiState.Loaded(Settings()), SettingsActions({}, { _, _ -> }, {}, {}, {}, {}, {}, {}, {}), backup = backup) }
        }
        text(R.string.backup_exporting).assertIsDisplayed()
        backup = BackupUiState.Checking
        text(R.string.backup_checking).assertIsDisplayed()
        backup = BackupUiState.Importing
        text(R.string.backup_importing).assertIsDisplayed()
        text(R.string.action_ok).assertDoesNotExist()
    }

    @Test
    fun `a saved export says what it holds`() {
        show(backup = BackupUiState.Exported(recipes = 42, photos = 1, skippedPhotos = 0))

        text(R.string.backup_exported_title).assertIsDisplayed()
        composeRule.onNodeWithText("42 recipes and 1 photo saved.").assertIsDisplayed()
        composeRule.onNodeWithText("left out", substring = true).assertDoesNotExist()
        text(R.string.action_ok).performClick()

        assertEquals(listOf("dismissBackup"), calls)
    }

    @Test
    fun `a saved export says which photos were left out`() {
        show(backup = BackupUiState.Exported(recipes = 1, photos = 30, skippedPhotos = 3))

        composeRule.onNodeWithText("1 recipe and 30 photos saved.").assertIsDisplayed()
        composeRule.onNodeWithText(
            "3 photos couldn’t be read and were left out; those recipes were saved without a photo.",
        ).assertIsDisplayed()
    }

    @Test
    fun `a failed export says why`() {
        show(backup = BackupUiState.ExportFailed(ExportResult.Reason.CantOpenTarget))
        text(R.string.backup_export_failed_title).assertIsDisplayed()
        text(R.string.backup_export_failed_cant_open).assertIsDisplayed()
    }

    @Test
    fun `a failed export write suggests checking space`() {
        show(backup = BackupUiState.ExportFailed(ExportResult.Reason.WriteFailed))
        text(R.string.backup_export_failed_write).assertIsDisplayed()
    }

    @Test
    fun `the confirmation says what the file holds and that everything is replaced`() {
        show(backup = BackupUiState.Confirming(ImportSummary(42, 18, 1, Instant.parse("2026-12-12T12:00:00Z"))))

        text(R.string.backup_confirm_title).assertIsDisplayed()
        composeRule.onNodeWithText("This export from Dec 12, 2026 has 42 recipes, 18 kitchen items and 1 meal.").assertIsDisplayed()
        text(R.string.backup_confirm_warning).assertIsDisplayed()
        text(R.string.action_cancel).performClick()
        text(R.string.backup_confirm_replace).performClick()

        assertEquals(listOf("cancelImport", "confirmImport"), calls)
    }

    @Test
    fun `an invalid file says why in plain words and that nothing changed`() {
        val messages = mapOf(
            ImportValidation.Reason.CantOpen to R.string.backup_invalid_cant_open,
            ImportValidation.Reason.NotAnExport to R.string.backup_invalid_not_an_export,
            ImportValidation.Reason.NewerVersion to R.string.backup_invalid_newer_version,
            ImportValidation.Reason.Corrupt to R.string.backup_invalid_corrupt,
        )
        assertEquals(ImportValidation.Reason.entries.toSet(), messages.keys)
        var backup by mutableStateOf<BackupUiState>(BackupUiState.Idle)
        composeRule.setContent {
            SousTheme { SettingsContent(SettingsUiState.Loaded(Settings()), SettingsActions({}, { _, _ -> }, {}, {}, {}, {}, {}, {}, {}), backup = backup) }
        }
        for ((reason, message) in messages) {
            backup = BackupUiState.Invalid(reason)
            text(R.string.backup_invalid_title).assertIsDisplayed()
            text(message).assertIsDisplayed()
            text(R.string.backup_nothing_changed).assertIsDisplayed()
        }
    }

    @Test
    fun `the newer version message says to update Sous`() {
        show(backup = BackupUiState.Invalid(ImportValidation.Reason.NewerVersion))
        composeRule.onNodeWithText("Update Sous", substring = true).assertIsDisplayed()
        text(R.string.action_ok).performClick()
        assertEquals(listOf("dismissBackup"), calls)
    }

    @Test
    fun `a failed import says nothing changed`() {
        show(backup = BackupUiState.ImportFailed)
        text(R.string.backup_import_failed_title).assertIsDisplayed()
        text(R.string.backup_import_failed_body).assertIsDisplayed()
    }

    @Test
    fun `a finished import says what came across and restarts on OK`() {
        show(backup = BackupUiState.Imported(recipes = 42, photos = 30, photosRestored = true, settingsRestored = true))

        text(R.string.backup_imported_title).assertIsDisplayed()
        composeRule.onNodeWithText("42 recipes and 30 photos imported.").assertIsDisplayed()
        text(R.string.backup_imported_restart).assertIsDisplayed()
        text(R.string.backup_imported_photos_later).assertDoesNotExist()
        text(R.string.backup_imported_settings_kept).assertDoesNotExist()
        text(R.string.action_ok).performClick()

        assertEquals(listOf("restart"), calls)
    }

    @Test
    fun `a partial import says what didn't come across`() {
        show(backup = BackupUiState.Imported(recipes = 42, photos = 30, photosRestored = false, settingsRestored = false))

        text(R.string.backup_imported_photos_later).assertIsDisplayed()
        text(R.string.backup_imported_settings_kept).assertIsDisplayed()
    }

    // ---- AI ----

    private val nano = FakeAiProvider(name = "Gemini Nano", kind = AiProvider.Kind.ON_DEVICE)
    private val cloud = FakeAiProvider(name = "Gemini", kind = AiProvider.Kind.CLOUD)

    private fun status(kind: Int, status: Int, vararg args: Any) =
        text(R.string.ai_provider_status, string(kind), string(status, *args))

    @Test
    fun `the AI section is hidden while no provider is installed`() {
        show()

        text(R.string.settings_section_your_data).performScrollTo().assertIsDisplayed()
        text(R.string.settings_section_ai).assertDoesNotExist()
        text(R.string.settings_ai).assertDoesNotExist()
    }

    @Test
    fun `the AI section shows the switch and each provider's status`() {
        show(
            aiProviders = listOf(
                AiProviderStatus(nano, AiAvailability.Downloading(0.4f)),
                AiProviderStatus(cloud, AiAvailability.Unavailable(AiAvailability.Reason.Offline)),
            ),
        )

        text(R.string.settings_section_ai).performScrollTo().assertIsDisplayed()
        text(R.string.settings_ai).performScrollTo().assertIsOn()
        text(R.string.settings_ai_hint).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Gemini Nano").performScrollTo().assertIsDisplayed()
        status(R.string.ai_kind_on_device, R.string.ai_status_downloading_percent, 40).performScrollTo().assertIsDisplayed()
        status(R.string.ai_kind_cloud, R.string.ai_status_offline).performScrollTo().assertIsDisplayed()
        text(R.string.ai_download).assertDoesNotExist()
    }

    @Test
    fun `each provider state has its status`() {
        show(
            aiProviders = listOf(
                AiProviderStatus(nano, AiAvailability.Available),
                AiProviderStatus(cloud, AiAvailability.NeedsConsent),
                AiProviderStatus(FakeAiProvider(name = "A"), AiAvailability.Unavailable(AiAvailability.Reason.NotSupported)),
                AiProviderStatus(FakeAiProvider(name = "B"), AiAvailability.Unavailable(AiAvailability.Reason.Quota)),
                AiProviderStatus(FakeAiProvider(name = "C"), AiAvailability.Unavailable(AiAvailability.Reason.NotSignedIn)),
                AiProviderStatus(FakeAiProvider(name = "D"), AiAvailability.Downloading(null)),
            ),
        )

        status(R.string.ai_kind_on_device, R.string.ai_status_ready).performScrollTo().assertIsDisplayed()
        status(R.string.ai_kind_cloud, R.string.ai_status_needs_consent).performScrollTo().assertIsDisplayed()
        status(R.string.ai_kind_on_device, R.string.ai_status_not_supported).performScrollTo().assertIsDisplayed()
        status(R.string.ai_kind_on_device, R.string.ai_status_quota).performScrollTo().assertIsDisplayed()
        status(R.string.ai_kind_on_device, R.string.ai_status_not_signed_in).performScrollTo().assertIsDisplayed()
        status(R.string.ai_kind_on_device, R.string.ai_status_downloading).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `a model to download offers Download`() {
        show(aiProviders = listOf(AiProviderStatus(nano, AiAvailability.NeedsDownload)))

        status(R.string.ai_kind_on_device, R.string.ai_status_needs_download).performScrollTo().assertIsDisplayed()
        text(R.string.ai_download).performScrollTo().performClick()

        assertEquals(listOf("aiDownload(Gemini Nano)"), calls)
    }

    @Test
    fun `the AI switch toggles it`() {
        show(aiProviders = listOf(AiProviderStatus(nano, AiAvailability.NeedsDownload)))
        text(R.string.settings_ai).performScrollTo().performClick()
        assertEquals(listOf("ai(false)"), calls)
    }

    @Test
    fun `with AI off the switch is off and Download is hidden`() {
        show(Settings(aiEnabled = false), aiProviders = listOf(AiProviderStatus(nano, AiAvailability.NeedsDownload)))

        text(R.string.settings_ai).performScrollTo().assertIsOff()
        text(R.string.settings_ai_off_hint).performScrollTo().assertIsDisplayed()
        text(R.string.ai_download).assertDoesNotExist()
    }

    // ---- ChatGPT (#346) ----

    private fun plural(id: Int, count: Int) =
        composeRule.onNodeWithText(context.resources.getQuantityString(id, count, count))

    private val chatGpt = FakeAiProvider(name = "ChatGPT", kind = AiProvider.Kind.CLOUD, cloud = CloudAi.CHATGPT)
    private val notSignedIn = AiAvailability.Unavailable(AiAvailability.Reason.NotSignedIn)

    private fun showChatGpt(signIn: SignInState, availability: AiAvailability = notSignedIn, model: ModelUse? = null) =
        show(
            aiProviders = listOf(AiProviderStatus(nano, AiAvailability.Available), AiProviderStatus(chatGpt, availability)),
            chatGpt = ChatGptUi(signIn, model),
        )

    @Test
    fun `signed out, Sign in shows the notice before anything is opened`() {
        showChatGpt(SignInState.SignedOut)

        text(R.string.chatgpt_status_signed_out).performScrollTo().assertIsDisplayed()
        text(R.string.chatgpt_sign_in).performScrollTo().performClick()

        plural(R.plurals.chatgpt_notice_body, SignInState.SIGN_IN_LIMIT_MINUTES).assertIsDisplayed()
        assertTrue(calls.isEmpty())
        text(R.string.chatgpt_notice_continue).performClick()
        assertEquals(listOf("chatGptSignIn"), calls)
    }

    @Test
    fun `cancelling the notice signs nothing in`() {
        showChatGpt(SignInState.SignedOut)
        text(R.string.chatgpt_sign_in).performScrollTo().performClick()

        text(R.string.action_cancel).performClick()

        text(R.string.chatgpt_notice_continue).assertDoesNotExist()
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `while waiting it says the time limit and offers Cancel`() {
        showChatGpt(SignInState.Waiting)

        plural(R.plurals.chatgpt_status_waiting, SignInState.SIGN_IN_LIMIT_MINUTES).performScrollTo().assertIsDisplayed()
        text(R.string.action_cancel).performScrollTo().performClick()

        assertEquals(listOf("chatGptCancel"), calls)
    }

    @Test
    fun `a timed out sign-in says why and offers Try again`() {
        showChatGpt(SignInState.TimedOut)

        plural(R.plurals.chatgpt_status_timed_out, SignInState.SIGN_IN_LIMIT_MINUTES).performScrollTo().assertIsDisplayed()
        text(R.string.chatgpt_try_again).performScrollTo().performClick()

        assertEquals(listOf("chatGptSignIn"), calls)
    }

    @Test
    fun `a failed sign-in names its reason`() {
        showChatGpt(SignInState.Failed(SignInFailure.NoPlan))

        text(R.string.chatgpt_status_no_plan).performScrollTo().assertIsDisplayed()
        text(R.string.chatgpt_try_again).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `signed in it shows the plan, the model that answered, Manage usage and Sign out after asking`() {
        showChatGpt(SignInState.SignedIn, AiAvailability.Available, ModelUse("gpt-a", "gpt-b"))

        text(R.string.chatgpt_status_ready).performScrollTo().assertIsDisplayed()
        text(R.string.chatgpt_last_model, "gpt-b").performScrollTo().assertIsDisplayed()
        text(R.string.chatgpt_manage_usage).performScrollTo().performClick()
        text(R.string.chatgpt_sign_out).performScrollTo().performClick()
        assertEquals(listOf("manageUsage"), calls)

        text(R.string.chatgpt_sign_out_body).assertIsDisplayed()
        composeRule.onNode(hasText(string(R.string.chatgpt_sign_out)) and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf("manageUsage", "chatGptSignOut"), calls)
    }

    @Test
    fun `at a usage limit Manage usage is the main action`() {
        showChatGpt(SignInState.SignedIn, AiAvailability.Unavailable(AiAvailability.Reason.Quota))

        text(R.string.chatgpt_status_quota).performScrollTo().assertIsDisplayed()
        text(R.string.chatgpt_manage_usage).performScrollTo().performClick()

        assertEquals(listOf("manageUsage"), calls)
    }

    @Test
    fun `the preferred cloud AI shows only once there are two cloud AIs, and choosing saves`() {
        showChatGpt(SignInState.SignedIn, AiAvailability.Available)
        text(R.string.settings_preferred_cloud_ai).assertDoesNotExist()
    }

    @Test
    fun `with Gemini and ChatGPT the preferred cloud AI can be chosen`() {
        val gemini = FakeAiProvider(name = "Gemini", kind = AiProvider.Kind.CLOUD, cloud = CloudAi.GEMINI)
        show(
            aiProviders = listOf(AiProviderStatus(gemini, AiAvailability.Available), AiProviderStatus(chatGpt, notSignedIn)),
            chatGpt = ChatGptUi(SignInState.SignedOut),
        )

        text(R.string.settings_preferred_cloud_ai).performScrollTo().performClick()
        composeRule.onNode(hasText(string(R.string.cloud_ai_chatgpt)) and isSelectable()).performClick()

        assertEquals(listOf("preferred(CHATGPT)"), calls)
    }

    // ---- ChatGPT model choice (#347) ----

    private val planModels = listOf(ChatGptModel("gpt-a", "Model A"), ChatGptModel("gpt-b", "Model B"))

    private fun showModels(chosen: String? = null, signIn: SignInState = SignInState.SignedIn, ui: ChatGptUi = ChatGptUi(signIn, models = planModels)) =
        show(
            settings = Settings(dinnerPortions = 4, chatGptModel = chosen),
            aiProviders = listOf(AiProviderStatus(chatGpt, if (signIn == SignInState.SignedIn) AiAvailability.Available else notSignedIn)),
            chatGpt = ui,
        )

    @Test
    fun `the Model choice is hidden while signed out`() {
        showModels(signIn = SignInState.SignedOut)

        text(R.string.chatgpt_status_signed_out).performScrollTo().assertIsDisplayed()
        text(R.string.chatgpt_model).assertDoesNotExist()
    }

    @Test
    fun `signed in, the Model choice shows Automatic by default`() {
        showModels()

        text(R.string.chatgpt_model).performScrollTo().assertIsDisplayed()
        text(R.string.chatgpt_model_automatic_hint).assertIsDisplayed()
    }

    @Test
    fun `a chosen model shows by name`() {
        showModels(chosen = "gpt-b")

        composeRule.onNodeWithText("Model B").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `a chosen model the plan no longer lists says Automatic is used`() {
        showModels(chosen = "gpt-gone")

        text(R.string.chatgpt_model_missing, "gpt-gone").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the dialog refreshes the list, offers Automatic and the plan's models, and choosing saves`() {
        showModels(chosen = "gpt-a")

        text(R.string.chatgpt_model).performScrollTo().performClick()

        composeRule.onNode(hasText(string(R.string.chatgpt_model_automatic)) and isSelectable()).assertIsDisplayed()
        composeRule.onNode(hasText("Model A") and isSelectable()).assertIsSelected()
        composeRule.onNode(hasText("Model B") and isSelectable()).performClick()
        assertEquals(listOf("modelsRefresh", "model(gpt-b)"), calls)
    }

    @Test
    fun `choosing Automatic clears the choice`() {
        showModels(chosen = "gpt-a")

        text(R.string.chatgpt_model).performScrollTo().performClick()
        composeRule.onNode(hasText(string(R.string.chatgpt_model_automatic)) and isSelectable()).performClick()

        assertEquals(listOf("modelsRefresh", "model(null)"), calls)
    }

    @Test
    fun `the dialog shows loading, then a failure with only Automatic`() {
        var ui by mutableStateOf(ChatGptUi(SignInState.SignedIn, modelsLoad = ModelsLoad.LOADING))
        composeRule.setContent {
            SousTheme {
                SettingsContent(
                    state = SettingsUiState.Loaded(
                        Settings(), NotificationAccess(), null,
                        listOf(AiProviderStatus(chatGpt, AiAvailability.Available)), ui, GeminiUi(),
                    ),
                    actions = SettingsActions(
                        onBack = {}, onStep = { _, _ -> }, onDinnerTimeChange = {}, onMaxCookWeeknightChange = {},
                        onMaxCookWeekendChange = {}, onToggleWeekendDay = {}, onOpenCatalog = {},
                        onOpenCuisinesAndTags = {}, onOpenStoreOrder = {},
                    ),
                    backup = BackupUiState.Idle,
                )
            }
        }

        text(R.string.chatgpt_model).performScrollTo().performClick()
        text(R.string.chatgpt_models_loading).assertIsDisplayed()

        ui = ui.copy(modelsLoad = ModelsLoad.FAILED)

        text(R.string.chatgpt_models_failed).assertIsDisplayed()
        text(R.string.chatgpt_models_loading).assertDoesNotExist()
        composeRule.onNode(hasText(string(R.string.chatgpt_model_automatic)) and isSelectable()).assertIsSelected()
    }

    // ---- Gemini (#341) ----

    private val geminiProvider = FakeAiProvider(name = "Gemini", kind = AiProvider.Kind.CLOUD, cloud = CloudAi.GEMINI)

    private fun showGemini(state: GeminiState, availability: AiAvailability, ui: GeminiUi = GeminiUi(state)) =
        show(
            aiProviders = listOf(AiProviderStatus(nano, AiAvailability.Available), AiProviderStatus(geminiProvider, availability)),
            gemini = ui,
        )

    private val notSetUp = AiAvailability.Unavailable(AiAvailability.Reason.NotSetUp)

    @Test
    fun `not set up, Set up offers a file or typed values`() {
        showGemini(GeminiState.NotSetUp, notSetUp)

        status(R.string.ai_kind_cloud, R.string.ai_status_not_set_up).performScrollTo().assertIsDisplayed()
        text(R.string.gemini_app_check_token).assertDoesNotExist()
        text(R.string.gemini_set_up).performScrollTo().performClick()
        text(R.string.gemini_setup_body).assertIsDisplayed()
        text(R.string.gemini_setup_choose_file).performClick()

        assertEquals(listOf("geminiFile"), calls)
    }

    @Test
    fun `typed values are saved once all three are filled`() {
        showGemini(GeminiState.NotSetUp, notSetUp)
        text(R.string.gemini_set_up).performScrollTo().performClick()
        text(R.string.gemini_setup_enter_values).performClick()

        text(R.string.gemini_values_save).assertIsNotEnabled()
        composeRule.onNodeWithTag(PROJECT_TAG).performTextInput("sous-test1")
        composeRule.onNodeWithTag(APP_TAG).performTextInput("1:1:android:ab")
        composeRule.onNodeWithTag(KEY_TAG).performTextInput("AIzaKey")
        text(R.string.gemini_values_save).performClick()

        assertEquals(listOf("geminiValues(sous-test1,1:1:android:ab,AIzaKey)"), calls)
    }

    @Test
    fun `set up but not turned on, Turn on, and the notice says what is sent`() {
        showGemini(GeminiState.SetUp(accepted = false), AiAvailability.NeedsConsent)

        status(R.string.ai_kind_cloud, R.string.ai_status_needs_consent).performScrollTo().assertIsDisplayed()
        text(R.string.gemini_turn_on).performScrollTo().performClick()
        assertEquals(listOf("geminiTurnOn"), calls)
    }

    @Test
    fun `the notice turns on or sends nothing`() {
        showGemini(GeminiState.SetUp(accepted = false), AiAvailability.NeedsConsent, GeminiUi(GeminiState.SetUp(false), askingNotice = true))

        text(R.string.gemini_notice_title).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.gemini_notice_body)).assertIsDisplayed()
        text(R.string.gemini_notice_not_now).performClick()
        composeRule.onNode(hasText(string(R.string.gemini_notice_turn_on)) and hasAnyAncestor(isDialog())).performClick()

        assertEquals(listOf("geminiNotNow", "geminiAccept"), calls)
    }

    @Test
    fun `ready, it shows the free tier, this phone's App Check token, Turn off and Remove after asking`() {
        showGemini(
            GeminiState.SetUp(accepted = true),
            AiAvailability.Available,
            GeminiUi(GeminiState.SetUp(true), appCheckSecret = "secret-123"),
        )

        text(R.string.gemini_status_free).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("secret-123", substring = true).performScrollTo().assertIsDisplayed()
        text(R.string.gemini_copy).performScrollTo().assertIsDisplayed()
        text(R.string.gemini_turn_off).performScrollTo().performClick()
        text(R.string.gemini_remove).performScrollTo().performClick()
        text(R.string.gemini_remove_body).assertIsDisplayed()
        text(R.string.gemini_remove_confirm).performClick()

        assertEquals(listOf("geminiTurnOff", "geminiRemove"), calls)
    }

    private fun showGeminiUsage(usage: GeminiUsage, availability: AiAvailability = AiAvailability.Available) =
        showGemini(GeminiState.SetUp(accepted = true), availability, GeminiUi(GeminiState.SetUp(true), usage = usage))

    @Test
    fun `ready, it shows the model that last answered`() {
        showGeminiUsage(GeminiUsage(answeredBy = GeminiModel.FLASH_LITE_3_5))

        text(R.string.gemini_status_free).performScrollTo().assertIsDisplayed()
        text(R.string.gemini_last_model, "Gemini 3.5 Flash Lite").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `a model out for the day names it and the model used instead`() {
        showGeminiUsage(GeminiUsage(GeminiModel.FLASH_LITE_3_5, listOf(GeminiModel.FLASH_3_8)))

        text(R.string.gemini_daily_limit_using, "Gemini 3.8 Flash", "Gemini 3.5 Flash Lite").performScrollTo().assertIsDisplayed()
        text(R.string.gemini_last_model, "Gemini 3.5 Flash Lite").assertDoesNotExist()
    }

    @Test
    fun `two models out, nothing answered since, names both`() {
        showGeminiUsage(GeminiUsage(GeminiModel.FLASH_3_8, listOf(GeminiModel.FLASH_3_8, GeminiModel.FLASH_LITE_3_5)))

        val both = string(R.string.gemini_models_and, "Gemini 3.8 Flash", "Gemini 3.5 Flash Lite")
        text(R.string.gemini_daily_limit, both).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `every model out shows the limit status, no model line`() {
        showGeminiUsage(
            GeminiUsage(GeminiModel.FLASH_3_8, GeminiModel.entries),
            AiAvailability.Unavailable(AiAvailability.Reason.Quota),
        )

        status(R.string.ai_kind_cloud, R.string.ai_status_quota).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Daily limit reached", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a refused App Check names the fix and offers Set up`() {
        showGemini(GeminiState.SetUp(accepted = true, problem = GeminiProblem.APP_CHECK_REFUSED), notSetUp)

        text(R.string.gemini_problem_app_check).performScrollTo().assertIsDisplayed()
        text(R.string.gemini_set_up).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `a setup error says what's wrong`() {
        showGemini(GeminiState.NotSetUp, notSetUp, GeminiUi(GeminiState.NotSetUp, setupError = GeminiSetupError.NO_APP_FOR_PACKAGE))

        text(R.string.gemini_setup_error_title).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.gemini_setup_error_no_app, com.asmahood.sous.BuildConfig.APPLICATION_ID)).assertIsDisplayed()
        text(R.string.action_ok).performClick()
        assertEquals(listOf("geminiErrorDismiss"), calls)
    }
}
