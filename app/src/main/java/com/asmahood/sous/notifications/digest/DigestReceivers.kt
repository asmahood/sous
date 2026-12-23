package com.asmahood.sous.notifications.digest

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.asmahood.sous.di.ApplicationScope
import com.asmahood.sous.notifications.nudge.NudgeScheduler
import com.asmahood.sous.notifications.reminder.CookReminderScheduler
import com.asmahood.sous.notifications.timer.CookTimerScheduler
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Runs the daily digest when its alarm goes off. */
@AndroidEntryPoint
class DigestAlarmReceiver : BroadcastReceiver() {

    @Inject
    lateinit var runner: DigestRunner

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        doAsync(scope, TAG) { Log.i(TAG, "Digest run: ${runner.run()}") }
    }

    private companion object {
        const val TAG = "DigestAlarm"
    }
}

/**
 * Reschedules the digest, the weekly nudge, the running cook timers and the cook reminders (#395) when alarms are lost or out
 * of date: after a reboot or an app update (both clear alarms), when the clock or time zone changes,
 * and when the Alarms & reminders permission changes.
 */
@AndroidEntryPoint
class DigestRescheduleReceiver : BroadcastReceiver() {

    @Inject
    lateinit var scheduler: DigestScheduler

    @Inject
    lateinit var nudgeScheduler: NudgeScheduler

    @Inject
    lateinit var cookTimerScheduler: CookTimerScheduler

    @Inject
    lateinit var cookReminderScheduler: CookReminderScheduler

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        doAsync(scope, TAG) {
            // Each on its own, so one failing doesn't leave the others unscheduled.
            try {
                scheduler.reschedule()
            } finally {
                try {
                    withContext(NonCancellable) { nudgeScheduler.reschedule() }
                } finally {
                    try {
                        withContext(NonCancellable) { cookTimerScheduler.reschedule() }
                    } finally {
                        withContext(NonCancellable) { cookReminderScheduler.reschedule() }
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "DigestReschedule"

        /** The broadcasts that reschedule; each is in the manifest's intent filter. */
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )
    }
}

/** How long a receiver's work may take before it is given up; well inside the broadcast limit. */
internal val RECEIVER_BUDGET: Duration = 20.seconds

/** Runs [work] on [scope] while the broadcast is kept alive, for at most [RECEIVER_BUDGET]. */
internal fun BroadcastReceiver.doAsync(scope: CoroutineScope, tag: String, work: suspend () -> Unit) {
    val pending = goAsync()
    scope.launch {
        try {
            withTimeout(RECEIVER_BUDGET) { work() }
        } catch (e: CancellationException) {
            Log.w(tag, "Gave up", e)
        } catch (e: Exception) {
            Log.e(tag, "Failed", e)
        } finally {
            pending?.finish()
        }
    }
}
