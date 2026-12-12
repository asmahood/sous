package com.asmahood.sous.notifications.timer

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Starts and cancels cook timers (#47 AC4), keeping the store, each timer's alarm and its running
 * notification together. A timer keeps running when cook mode closes; its alarm goes to
 * [CookTimerAlarmReceiver], which alerts and clears it. Boot, an app update and a clock change set
 * the alarms again through the digest's reschedule receiver.
 */
interface CookTimerScheduler {

    /**
     * Starts a timer for [label] that ends [seconds] from now, with its alarm and running notification;
     * its notifications open [target]'s cook mode.
     */
    suspend fun start(label: String, seconds: Long, target: CookTimerTarget? = null): CookTimer

    /** Cancels the timer [id]: its running notification and alarm go at once, then it leaves the store. */
    suspend fun cancel(id: Int)

    /**
     * Sets every stored timer's alarm and running notification again; a timer that ended meanwhile
     * (the phone was off) alerts now and is cleared.
     */
    suspend fun reschedule()

    /** True when timers go off on time: the Alarms & reminders permission is granted. */
    fun canScheduleExact(): Boolean
}

/**
 * [CookTimerScheduler] on [AlarmManager]: `setExactAndAllowWhileIdle` when exact alarms are allowed,
 * else `setAndAllowWhileIdle`, which may be late.
 */
@Singleton
class AlarmCookTimerScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: CookTimerStore,
    private val notifications: CookTimerNotifications,
    private val clock: Clock,
) : CookTimerScheduler {

    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    override suspend fun start(label: String, seconds: Long, target: CookTimerTarget?): CookTimer {
        require(seconds > 0) { "A timer needs a positive duration, not $seconds s" }
        val timer = store.add(label, seconds, clock.instant().plusSeconds(seconds), target)
        setAlarm(timer)
        notifications.showRunning(timer)
        return timer
    }

    override suspend fun cancel(id: Int) {
        notifications.dismiss(id)
        alarmManager.cancel(alarmIntent(context, id))
        store.remove(id)
    }

    override suspend fun reschedule() {
        val now = clock.instant()
        for (timer in store.all()) {
            if (timer.endsAt.isAfter(now)) {
                setAlarm(timer)
                notifications.showRunning(timer)
            } else {
                alarmManager.cancel(alarmIntent(context, timer.id))
                if (store.remove(timer.id) != null) notifications.showDone(timer)
            }
        }
    }

    override fun canScheduleExact(): Boolean = alarmManager.canScheduleExactAlarms()

    private fun setAlarm(timer: CookTimer) {
        val operation = alarmIntent(context, timer.id)
        val at = timer.endsAt.toEpochMilli()
        if (canScheduleExact()) {
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
                return
            } catch (e: SecurityException) {
                // The permission was revoked between the check and the call: fall back to inexact.
            }
        }
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
    }

    companion object {
        /** The timer [id]'s alarm broadcast to [CookTimerAlarmReceiver]; one per timer, replaced when set again. */
        internal fun alarmIntent(context: Context, id: Int): PendingIntent = PendingIntent.getBroadcast(
            context,
            id,
            Intent(context, CookTimerAlarmReceiver::class.java)
                .setAction(CookTimerAlarmReceiver.ACTION_TIMER_DONE)
                .putExtra(CookTimerAlarmReceiver.EXTRA_TIMER_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
