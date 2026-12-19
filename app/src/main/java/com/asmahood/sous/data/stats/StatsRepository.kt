package com.asmahood.sous.data.stats

import com.asmahood.sous.engine.stats.StatsPeriod
import com.asmahood.sous.engine.stats.VarietySummary
import com.asmahood.sous.engine.stats.WasteSummary
import kotlinx.coroutines.flow.Flow

/** Waste and variety stats over the inventory and cook history (#48). */
interface StatsRepository {

    /** Waste and saves for the [period] containing today; emits again when events change or the day turns. */
    fun wasteStats(period: StatsPeriod): Flow<WasteSummary>

    /** Cooking variety this month against last; emits again when cooked meals change or the day turns. */
    fun varietyStats(): Flow<VarietySummary>
}
