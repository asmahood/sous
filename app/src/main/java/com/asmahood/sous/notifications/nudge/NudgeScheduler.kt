package com.asmahood.sous.notifications.nudge

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Schedules the weekly "plan your week" nudge (#53 AC1): one run a week on
 * [Settings.weeklyNudgeDay] at [Settings.weeklyNudgeTime] while [Settings.weeklyNudgeEnabled] is on.
 *
 * The app calls [start] once; from then on every change to the nudge settings reschedules, so the
 * Settings screen only has to save them. Boot, an app update and a clock or time zone change
 * reschedule through the digest's reschedule receiver.
 */
interface NudgeScheduler {

    /** Reschedules now and again whenever the nudge settings change; calling it again does nothing. */
    fun start()

    /** Cancels the pending run and, while the nudge is on, schedules the next one. */
    suspend fun reschedule()
}

/**
 * The next nudge after [now]: [day] at [time] this week if that's still ahead, else a week later.
 * A time in a DST gap moves forward, so the nudge still happens that day.
 */
internal fun nextNudgeRun(now: ZonedDateTime, day: DayOfWeek, time: LocalTime): ZonedDateTime {
    val date = now.toLocalDate().with(TemporalAdjusters.nextOrSame(day))
    val thisWeek = ZonedDateTime.of(date, time, now.zone)
    return if (thisWeek.isAfter(now)) thisWeek else ZonedDateTime.of(date.plusWeeks(1), time, now.zone)
}

/**
 * [NudgeScheduler] on [AlarmManager]. The alarm goes off within [INEXACT_WINDOW_MILLIS] after the
 * nudge time (`setWindow`), never before it: a weekly reminder doesn't need exact timing.
 */
@Singleton
class AlarmNudgeScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val clock: Clock,
    @ApplicationScope private val scope: CoroutineScope,
) : NudgeScheduler {

    private val alarmManager = context.getSystemService(AlarmManager::class.java)
    private var job: Job? = null

    @Synchronized
    override fun start() {
        if (job != null) return
        job = scope.launch {
            settingsRepository.settings
                .map { it.nudgeTiming() }
                .distinctUntilChanged()
                .collect { timing ->
                    try {
                        schedule(timing)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Couldn't schedule the weekly nudge", e)
                    }
                }
        }
    }

    override suspend fun reschedule() {
        schedule(settingsRepository.settings.first().nudgeTiming())
    }

    private fun schedule(timing: NudgeTiming) {
        val operation = alarmIntent(context)
        alarmManager.cancel(operation)
        if (!timing.enabled) return
        val at = nextNudgeRun(clock.instant().atZone(clock.zone), timing.day, timing.time).toInstant().toEpochMilli()
        alarmManager.setWindow(AlarmManager.RTC_WAKEUP, at, INEXACT_WINDOW_MILLIS, operation)
    }

    private fun Settings.nudgeTiming() = NudgeTiming(weeklyNudgeEnabled, weeklyNudgeDay, weeklyNudgeTime)

    private data class NudgeTiming(val enabled: Boolean, val day: DayOfWeek, val time: LocalTime)

    companion object {
        /** How late the nudge may be: "up to ~15 minutes", like the inexact digest. */
        const val INEXACT_WINDOW_MILLIS = 15 * 60 * 1000L

        private const val TAG = "NudgeScheduler"

        /** The alarm's broadcast to [NudgeAlarmReceiver]; the same each time, so it replaces the last. */
        internal fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, NudgeAlarmReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
