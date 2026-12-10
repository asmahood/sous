package com.asmahood.sous.ui.setup

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.data.setup.SetupRepository
import com.asmahood.sous.notifications.digest.DigestNotifications
import com.asmahood.sous.notifications.digest.DigestStateStore
import com.asmahood.sous.notifications.nudge.NudgeNotifications
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import java.time.DayOfWeek
import java.time.LocalTime
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The steps of first-launch setup (#54 AC2, #19 AC5), in order. */
enum class SetupStep { PORTIONS, DIGEST, KITCHEN }

/**
 * First-launch setup: dinner portions, the daily digest and the weekly nudge (with the
 * notification permission), then stocking the kitchen with bulk add, which completes setup when it
 * saves. The nudge is offered but off until turned on (#53 AC4).
 *
 * Each step's values are saved on Next; Skip setup saves the current step's edits too (untouched
 * values keep their defaults), then completes setup.
 */
@HiltViewModel
class SetupViewModel @Inject constructor(
    private val setup: SetupRepository,
    private val settings: SettingsRepository,
    private val digestState: DigestStateStore,
    private val notifications: DigestNotifications,
    private val nudgeNotifications: NudgeNotifications,
) : ViewModel() {

    private val _state = MutableStateFlow(SetupUiState())
    val state: StateFlow<SetupUiState> = _state.asStateFlow()

    private val _askNotifications = Channel<Unit>(Channel.CONFLATED)

    /** Emits when the screen should ask for the notification permission, then call [onNotificationsAnswered]. */
    val askNotifications: Flow<Unit> = _askNotifications.receiveAsFlow()

    /** The settings as setup started, so only what the user changed is written. */
    private var saved: Settings? = null

    init {
        viewModelScope.launch {
            val current = try {
                settings.settings.first()
            } catch (e: IOException) {
                Log.e(TAG, "Couldn't read the settings for setup", e)
                Settings()
            }
            saved = current
            _state.update {
                it.copy(
                    isLoading = false,
                    portions = current.dinnerPortions,
                    digestEnabled = current.digestEnabled,
                    digestTime = current.digestTime,
                    nudgeEnabled = current.weeklyNudgeEnabled,
                    nudgeDay = current.weeklyNudgeDay,
                    nudgeTime = current.weeklyNudgeTime,
                )
            }
        }
    }

    fun stepPortions(delta: Int) = edit { it.copy(portions = (it.portions + delta).coerceIn(PORTIONS_RANGE)) }

    fun setDigestEnabled(enabled: Boolean) = edit { it.copy(digestEnabled = enabled) }

    fun setDigestTime(time: LocalTime) = edit { it.copy(digestTime = time) }

    fun setNudgeEnabled(enabled: Boolean) = edit { it.copy(nudgeEnabled = enabled) }

    fun setNudgeDay(day: DayOfWeek) = edit { it.copy(nudgeDay = day) }

    fun setNudgeTime(time: LocalTime) = edit { it.copy(nudgeTime = time) }

    /**
     * Saves this step and moves on. Leaving the digest step with the digest or the nudge on asks
     * once for the notification permission when what's on can't notify yet ([askNotifications]);
     * the one prompt covers both.
     */
    fun next() {
        val current = _state.value
        if (!current.canAct) return
        when (current.step) {
            SetupStep.PORTIONS -> saveThen(current) { it.copy(step = SetupStep.DIGEST) }
            SetupStep.DIGEST -> viewModelScope.launch {
                val blocked = !current.notificationsDeclined && !canNotify(current)
                if (blocked && !answeredBefore()) {
                    _state.update { it.copy(isAsking = true) }
                    _askNotifications.trySend(Unit)
                } else if (blocked) {
                    // Asked before (an earlier, unfinished setup): say so here rather than ask again.
                    _state.update { it.copy(notificationsDeclined = true) }
                } else {
                    saveThen(current) { it.copy(step = SetupStep.KITCHEN, notificationsDeclined = false) }
                }
            }
            SetupStep.KITCHEN -> Unit
        }
    }

    /**
     * The notification permission was answered. Either way it counts as asked, so Today doesn't
     * ask again. Granted moves on; declined stays to explain what that means for the digest and
     * the nudge, and the user can turn them off before going on.
     */
    fun onNotificationsAnswered(granted: Boolean) {
        viewModelScope.launch {
            try {
                digestState.setPromptAnswered()
            } catch (e: IOException) {
                Log.e(TAG, "Couldn't save that notifications were asked", e)
            }
        }
        _state.update { it.copy(isAsking = false) }
        val current = _state.value
        if (granted || canNotify(current)) {
            saveThen(current) { it.copy(step = SetupStep.KITCHEN, notificationsDeclined = false) }
        } else {
            _state.update { it.copy(notificationsDeclined = true) }
        }
    }

    /** Goes back a step; false on the first step, where Back leaves the app. */
    fun back(): Boolean {
        val current = _state.value
        if (current.isSkipping || current.isSkipped) return true
        val previous = SetupStep.entries.getOrNull(current.step.ordinal - 1) ?: return false
        _state.update { it.copy(step = previous) }
        return true
    }

    /**
     * Saves the current edits, marks setup completed, then sets [SetupUiState.isSkipped]: the
     * screen leaves only once the setting is written, since leaving clears this view model.
     */
    fun skip() {
        val current = _state.value
        if (current.isSkipping || current.isSkipped) return
        _state.update { it.copy(isSkipping = true) }
        viewModelScope.launch {
            try {
                save(current)
                setup.completeSetup()
            } catch (e: IOException) {
                // Still let the user in; setup is offered again next launch.
                Log.e(TAG, "Couldn't save that setup was skipped", e)
            }
            _state.update { it.copy(isSkipping = false, isSkipped = true) }
        }
    }

    private fun edit(change: (SetupUiState) -> SetupUiState) {
        if (_state.value.canAct) _state.update(change)
    }

    /** Whether everything turned on in [state] can notify; true when nothing is on. */
    private fun canNotify(state: SetupUiState): Boolean =
        (!state.digestEnabled || notifications.canPost()) && (!state.nudgeEnabled || nudgeNotifications.canPost())

    private suspend fun answeredBefore(): Boolean = try {
        digestState.state.first().promptAnswered
    } catch (e: IOException) {
        Log.e(TAG, "Couldn't read whether notifications were asked", e)
        false
    }

    private fun saveThen(current: SetupUiState, then: (SetupUiState) -> SetupUiState) {
        _state.update { it.copy(isSaving = true) }
        viewModelScope.launch {
            try {
                save(current)
            } catch (e: IOException) {
                // Setup carries on; the setting keeps its default and can be changed in Settings.
                Log.e(TAG, "Couldn't save a setup step", e)
            }
            _state.update { then(it.copy(isSaving = false)) }
        }
    }

    /** Writes whatever differs from what's saved, so untouched values stay as they were. */
    private suspend fun save(current: SetupUiState) {
        val before = saved ?: return
        if (current.portions != before.dinnerPortions) settings.setDinnerPortions(current.portions)
        if (current.digestEnabled != before.digestEnabled) settings.setDigestEnabled(current.digestEnabled)
        if (current.digestTime != before.digestTime) settings.setDigestTime(current.digestTime)
        if (current.nudgeEnabled != before.weeklyNudgeEnabled) settings.setWeeklyNudgeEnabled(current.nudgeEnabled)
        if (current.nudgeDay != before.weeklyNudgeDay) settings.setWeeklyNudgeDay(current.nudgeDay)
        if (current.nudgeTime != before.weeklyNudgeTime) settings.setWeeklyNudgeTime(current.nudgeTime)
        saved = before.copy(
            dinnerPortions = current.portions,
            digestEnabled = current.digestEnabled,
            digestTime = current.digestTime,
            weeklyNudgeEnabled = current.nudgeEnabled,
            weeklyNudgeDay = current.nudgeDay,
            weeklyNudgeTime = current.nudgeTime,
        )
    }

    companion object {
        private const val TAG = "SetupViewModel"

        /** As in Settings. */
        val PORTIONS_RANGE = 1..20
    }
}

data class SetupUiState(
    val step: SetupStep = SetupStep.PORTIONS,
    /** True until the current settings are read. */
    val isLoading: Boolean = true,
    val portions: Int = Settings.DEFAULT_DINNER_PORTIONS,
    val digestEnabled: Boolean = true,
    val digestTime: LocalTime = LocalTime.of(17, 0),
    /** The weekly "plan your week" nudge: offered, off until turned on (#53 AC4). */
    val nudgeEnabled: Boolean = false,
    val nudgeDay: DayOfWeek = DayOfWeek.SUNDAY,
    val nudgeTime: LocalTime = LocalTime.of(10, 0),
    /**
     * Notifications were asked for and declined: the digest will show as a card on Today, and the
     * nudge won't show.
     */
    val notificationsDeclined: Boolean = false,
    val isSaving: Boolean = false,
    /** The notification permission is being asked for. */
    val isAsking: Boolean = false,
    val isSkipping: Boolean = false,
    val isSkipped: Boolean = false,
) {
    /** Whether buttons do anything: not while loading, saving, asking or leaving. */
    val canAct: Boolean get() = !isLoading && !isSaving && !isAsking && !isSkipping && !isSkipped
}
