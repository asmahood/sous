package com.asmahood.sous.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.data.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.DayOfWeek
import java.time.LocalTime
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The Settings screen: the saved [Settings] once they have loaded. */
sealed interface SettingsUiState {
    data object Loading : SettingsUiState

    data class Loaded(val settings: Settings) : SettingsUiState
}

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
) : ViewModel() {

    val uiState: StateFlow<SettingsUiState> = repository.settings
        .map<Settings, SettingsUiState> { SettingsUiState.Loaded(it) }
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

    private fun update(block: suspend (Settings) -> Unit) {
        viewModelScope.launch { writes.withLock { block(repository.settings.first()) } }
    }

    companion object {
        /** Cook-time limits offered besides No limit, in minutes. */
        val COOK_TIME_CHOICES = listOf(15, 20, 30, 45, 60, 90, 120)

        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
