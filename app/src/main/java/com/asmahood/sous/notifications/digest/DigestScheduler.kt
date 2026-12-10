package com.asmahood.sous.notifications.digest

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
import java.time.LocalTime
import java.time.ZonedDateTime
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
 * Schedules the daily digest (#52 AC1): one run a day at [Settings.digestTime] while
 * [Settings.digestEnabled] is on.
 *
 * The app calls [start] once; from then on every change to the digest settings reschedules, so the
 * Settings screen only has to save them. Boot, an app update, a clock or time zone change and a
 * change to the Alarms & reminders permission reschedule through [DigestRescheduleReceiver].
 */
interface DigestScheduler {

    /** Reschedules now and again whenever the digest settings change; calling it again does nothing. */
    fun start()

    /** Cancels the pending run and, while the digest is on, schedules the next one. */
    suspend fun reschedule()

    /**
     * True when exact timing can be used: the Alarms & reminders permission is granted. Without it,
     * [Settings.digestExactTiming] falls back to the inexact alarm.
     */
    fun canScheduleExact(): Boolean
}

/** The next digest run after [now]: today at [time] if that's still ahead, else tomorrow at [time]. */
internal fun nextDigestRun(now: ZonedDateTime, time: LocalTime): ZonedDateTime {
    val today = ZonedDateTime.of(now.toLocalDate(), time, now.zone)
    // ZonedDateTime.of moves a time in a DST gap forward, so the run still happens that day.
    return if (today.isAfter(now)) today else ZonedDateTime.of(now.toLocalDate().plusDays(1), time, now.zone)
}

/**
 * [DigestScheduler] on [AlarmManager]. Exact timing uses `setExactAndAllowWhileIdle` when the
 * permission allows; otherwise the alarm goes off within [INEXACT_WINDOW_MILLIS] after the digest
 * time (`setWindow`), never before it.
 */
@Singleton
class AlarmDigestScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val clock: Clock,
    @ApplicationScope private val scope: CoroutineScope,
) : DigestScheduler {

    private val alarmManager = context.getSystemService(AlarmManager::class.java)
    private var job: Job? = null

    @Synchronized
    override fun start() {
        if (job != null) return
        job = scope.launch {
            settingsRepository.settings
                .map { DigestTiming(it.digestEnabled, it.digestTime, it.digestExactTiming) }
                .distinctUntilChanged()
                .collect { timing ->
                    try {
                        schedule(timing)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Couldn't schedule the digest", e)
                    }
                }
        }
    }

    override suspend fun reschedule() {
        val settings = settingsRepository.settings.first()
        schedule(DigestTiming(settings.digestEnabled, settings.digestTime, settings.digestExactTiming))
    }

    override fun canScheduleExact(): Boolean = alarmManager.canScheduleExactAlarms()

    private fun schedule(timing: DigestTiming) {
        val operation = alarmIntent(context)
        alarmManager.cancel(operation)
        if (!timing.enabled) return
        val at = nextDigestRun(clock.instant().atZone(clock.zone), timing.time).toInstant().toEpochMilli()
        if (timing.exact && canScheduleExact()) {
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
                return
            } catch (e: SecurityException) {
                // The permission was revoked between the check and the call: fall back to inexact.
            }
        }
        alarmManager.setWindow(AlarmManager.RTC_WAKEUP, at, INEXACT_WINDOW_MILLIS, operation)
    }

    private data class DigestTiming(val enabled: Boolean, val time: LocalTime, val exact: Boolean)

    companion object {
        /** How late an inexact digest may be: "up to ~15 minutes". */
        const val INEXACT_WINDOW_MILLIS = 15 * 60 * 1000L

        private const val TAG = "DigestScheduler"

        /** The alarm's broadcast to [DigestAlarmReceiver]; the same each time, so it replaces the last. */
        internal fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, DigestAlarmReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
