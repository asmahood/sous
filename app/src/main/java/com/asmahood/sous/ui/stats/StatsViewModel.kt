package com.asmahood.sous.ui.stats

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.stats.StatsRepository
import com.asmahood.sous.engine.stats.StatsPeriod
import com.asmahood.sous.engine.stats.VarietySummary
import com.asmahood.sous.engine.stats.WasteSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

/** A card's state: loading, nothing recorded yet, or figures to show. */
sealed interface StatsSection<out T> {
    data object Loading : StatsSection<Nothing>

    data object Empty : StatsSection<Nothing>

    data class Content<T>(val summary: T) : StatsSection<T>
}

/** The Stats screen: the waste [period] chosen, and each card on its own. */
data class StatsUiState(
    val period: StatsPeriod = StatsPeriod.WEEK,
    val waste: StatsSection<WasteSummary> = StatsSection.Loading,
    val variety: StatsSection<VarietySummary> = StatsSection.Loading,
)

/**
 * Waste for the chosen week or month, and cooking variety this month against last (#48). The
 * period survives rotation and process death in [savedStateHandle].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class StatsViewModel @Inject constructor(
    repository: StatsRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val period = savedStateHandle.getStateFlow(KEY_PERIOD, StatsPeriod.WEEK.name).map(::periodNamed)

    private val waste = period.flatMapLatest { chosen ->
        repository.wasteStats(chosen)
            .map<WasteSummary, StatsSection<WasteSummary>> { if (it.isEmpty()) StatsSection.Empty else StatsSection.Content(it) }
            // A new period loads afresh rather than showing the other period's figures.
            .onStart { emit(StatsSection.Loading) }
            .map { chosen to it }
    }

    private val variety = repository.varietyStats()
        .map<VarietySummary, StatsSection<VarietySummary>> { if (it.isEmpty()) StatsSection.Empty else StatsSection.Content(it) }
        .onStart { emit(StatsSection.Loading) }

    val uiState: StateFlow<StatsUiState> = combine(waste, variety) { (chosen, wasteSection), varietySection ->
        StatsUiState(period = chosen, waste = wasteSection, variety = varietySection)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), StatsUiState(period = periodNamed(savedStateHandle[KEY_PERIOD])))

    fun onPeriodChange(period: StatsPeriod) {
        savedStateHandle[KEY_PERIOD] = period.name
    }

    private fun periodNamed(name: String?): StatsPeriod =
        StatsPeriod.entries.firstOrNull { it.name == name } ?: StatsPeriod.WEEK

    companion object {
        private const val KEY_PERIOD = "period"
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

/** Nothing thrown out or saved in either window: there's no trend to show yet. */
internal fun WasteSummary.isEmpty(): Boolean =
    current.total == 0.0 && previous.total == 0.0 && current.saved == 0 && previous.saved == 0

/** Nothing cooked this month or last. */
internal fun VarietySummary.isEmpty(): Boolean = current.recipeCount == 0 && previous.recipeCount == 0
