package com.asmahood.sous.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.notifications.digest.DigestNotifications
import com.asmahood.sous.notifications.digest.DigestScheduler
import com.asmahood.sous.notifications.digest.DigestStateStore
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.DayOfWeek
import java.time.LocalTime
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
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
        /** The digest was just turned on without notifications: explain it and ask for the permission. */
        val askingNotifications: Boolean = false,
    ) : SettingsUiState
}

/** What the system lets the digest do, read again each time the screen resumes. */
data class NotificationAccess(
    /** A digest notification would be shown: permission granted, app and "Daily digest" channel on. */
    val canPost: Boolean = true,
    /** The Alarms & reminders permission is granted, so exact timing can be used. */
    val canScheduleExact: Boolean = true,
)

/** The digest is on but can't notify, so it shows on Today instead (#52 AC7). */
val SettingsUiState.Loaded.digestBlocked: Boolean get() = settings.digestEnabled && !notifications.canPost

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
) : ViewModel() {

    private val access = MutableStateFlow(readAccess())
    private val askingNotifications = MutableStateFlow(false)

    val uiState: StateFlow<SettingsUiState> =
        combine(repository.settings, access, askingNotifications) { settings, access, asking ->
            SettingsUiState.Loaded(settings, access, asking && !access.canPost)
        }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), SettingsUiState.Loading)

    private val writes = Mutex()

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

    // ---- Notifications ----

    /**
     * Turns the daily digest on or off. On saves at once and, when notifications can't be posted,
     * explains the digest before asking for the permission, as Today does (#52 AC7).
     */
    fun onDigestEnabledChange(enabled: Boolean) {
        update { repository.setDigestEnabled(enabled) }
        access.value = readAccess()
        askingNotifications.value = enabled && !access.value.canPost
    }

    /** Allow notifications on the explanation: it closes while the screen asks for the permission. */
    fun onNotificationPromptAllow() {
        askingNotifications.value = false
    }

    /**
     * The system notification permission dialog was answered. The digest stays on either way.
     * Whether it can post is read again rather than taken from the answer: the permission alone
     * isn't enough while the app's notifications or the "Daily digest" channel are off.
     */
    fun onNotificationPermissionResult() {
        askingNotifications.value = false
        access.update { it.copy(canPost = notifications.canPost()) }
        markPromptAnswered()
    }

    /** Not now on the explanation: the digest stays on and shows on Today. */
    fun onNotificationPromptDismiss() {
        askingNotifications.value = false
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

    /** Re-reads what the system allows: it may have changed in system settings. */
    fun onResume() {
        access.value = readAccess()
    }

    private fun readAccess() = NotificationAccess(canPost = notifications.canPost(), canScheduleExact = scheduler.canScheduleExact())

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

        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
