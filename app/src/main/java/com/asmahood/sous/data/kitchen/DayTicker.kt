package com.asmahood.sous.data.kitchen

import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow

/** The local date, emitted now and again whenever it changes. */
fun interface DayTicker {
    fun days(): Flow<LocalDate>
}

/**
 * Reads the [clock]'s local date until just after the next local midnight, at
 * most [MAX_WAIT] at a time. Coroutine delays stop while the device sleeps,
 * and the date also moves when the user changes the clock or zone, so the
 * date is re-read at least that often rather than trusting one long wait.
 */
class ClockDayTicker @Inject constructor(private val clock: Clock) : DayTicker {

    override fun days(): Flow<LocalDate> = flow {
        while (true) {
            val now = clock.instant().atZone(clock.zone)
            emit(now.toLocalDate())
            val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
            val untilMidnight = java.time.Duration.between(now, midnight).toMillis().milliseconds + SLACK
            delay(minOf(untilMidnight, MAX_WAIT))
        }
    }.distinctUntilChanged()

    companion object {
        val MAX_WAIT = 1.minutes

        /** Past midnight by a little, so the next read is surely the new day. */
        private val SLACK = 50.milliseconds
    }
}
