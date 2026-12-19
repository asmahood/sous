package com.asmahood.sous.ui.stats

import com.asmahood.sous.data.stats.StatsRepository
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.stats.DateSpan
import com.asmahood.sous.engine.stats.PeriodVariety
import com.asmahood.sous.engine.stats.PeriodWaste
import com.asmahood.sous.engine.stats.StatsPeriod
import com.asmahood.sous.engine.stats.TrendDirection
import com.asmahood.sous.engine.stats.VarietySummary
import com.asmahood.sous.engine.stats.WasteSummary
import com.asmahood.sous.engine.stats.WasteTrend
import com.asmahood.sous.engine.stats.WastedIngredient
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull

/** A [StatsRepository] over one flow per period; null means not emitted yet. */
class FakeStatsRepository : StatsRepository {
    val waste = StatsPeriod.entries.associateWith { MutableStateFlow<WasteSummary?>(null) }
    val variety = MutableStateFlow<VarietySummary?>(null)
    val requested = mutableListOf<StatsPeriod>()

    override fun wasteStats(period: StatsPeriod): Flow<WasteSummary> {
        requested += period
        return waste.getValue(period).filterNotNull()
    }

    override fun varietyStats(): Flow<VarietySummary> = variety.filterNotNull()
}

private val SPAN = DateSpan(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 16))

fun periodWaste(items: Int = 0, portions: Double = 0.0, saved: Int = 0) = PeriodWaste(SPAN, items, portions, saved)

fun wasteSummary(
    period: StatsPeriod = StatsPeriod.WEEK,
    current: PeriodWaste = periodWaste(),
    previous: PeriodWaste = periodWaste(),
    mostWasted: List<WastedIngredient> = emptyList(),
): WasteSummary {
    val difference = current.total - previous.total
    val direction = when {
        difference > 0 -> TrendDirection.UP
        difference < 0 -> TrendDirection.DOWN
        else -> TrendDirection.SAME
    }
    return WasteSummary(period, current, previous, WasteTrend(direction, difference), mostWasted)
}

fun periodVariety(recipes: List<String> = emptyList(), cuisines: List<String> = emptyList(), proteins: List<Protein> = emptyList()) =
    PeriodVariety(SPAN, recipes, cuisines, proteins)

fun varietySummary(current: PeriodVariety = periodVariety(), previous: PeriodVariety = periodVariety()) = VarietySummary(current, previous)
