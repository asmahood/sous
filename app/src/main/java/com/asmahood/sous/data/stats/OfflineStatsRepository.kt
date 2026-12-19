package com.asmahood.sous.data.stats

import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.mapper.toCookedDishes
import com.asmahood.sous.data.db.mapper.toWasteEvent
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.stats.StatsPeriod
import com.asmahood.sous.engine.stats.VarietyStats
import com.asmahood.sous.engine.stats.VarietySummary
import com.asmahood.sous.engine.stats.WasteStats
import com.asmahood.sous.engine.stats.WasteSummary
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.WeekFields
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/**
 * Stats from Room. Today comes from [dayTicker] and dates are placed in the [clock]'s zone. A
 * week starts on the device locale's first day of the week, read on every recomputation so a
 * locale change follows.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineStatsRepository @Inject constructor(
    db: SousDatabase,
    private val clock: Clock,
    private val dayTicker: DayTicker,
) : StatsRepository {

    private val dao = db.statsDao()

    override fun wasteStats(period: StatsPeriod): Flow<WasteSummary> =
        dayTicker.days().flatMapLatest { today ->
            dao.observeWasteEvents(startOf(earliestPreviousStart(today, period)), WASTE_TYPES).map { rows ->
                WasteStats.summarize(
                    events = rows.mapNotNull { it.toWasteEvent() },
                    today = today,
                    zone = clock.zone,
                    period = period,
                    weekStart = weekStart(),
                )
            }
        }

    override fun varietyStats(): Flow<VarietySummary> =
        dayTicker.days().flatMapLatest { today ->
            val from = earliestPreviousStart(today, StatsPeriod.MONTH)
            dao.observeCookedDishes(startOf(from)).map { rows ->
                VarietyStats.summarize(rows.toCookedDishes(), today, clock.zone)
            }
        }

    /**
     * The earliest the previous window can start, whatever the week start, so the events read
     * still cover it when the locale changes between recomputations.
     */
    private fun earliestPreviousStart(today: LocalDate, period: StatsPeriod): LocalDate = when (period) {
        StatsPeriod.WEEK -> today.minusDays(13)
        StatsPeriod.MONTH -> today.withDayOfMonth(1).minusMonths(1)
    }

    private fun startOf(date: LocalDate) = date.atStartOfDay(clock.zone).toInstant()

    private fun weekStart(): DayOfWeek = WeekFields.of(Locale.getDefault()).firstDayOfWeek

    private companion object {
        val WASTE_TYPES = listOf(EventType.DISCARD, EventType.USE, EventType.COOK, EventType.EAT)
    }
}
