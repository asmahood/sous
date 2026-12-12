package com.asmahood.sous.notifications.timer

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.asmahood.sous.MainActivity
import com.asmahood.sous.R
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A cook timer's notifications: a quiet ongoing countdown with Cancel on the "Running timers"
 * channel, then "Timer done" with the alarm sound on the "Cook timers" channel. Both are posted under
 * [TAG] with the timer's id, so the done alert replaces that timer's countdown and neither clashes
 * with the digest's or the nudge's notifications.
 */
interface CookTimerNotifications {

    /** True when a "Timer done" alert would be shown: permission granted, notifications on, "Cook timers" on. */
    fun canPostDone(): Boolean

    /** True when the countdown would be shown: as [canPostDone], for the "Running timers" channel. */
    fun canPostRunning(): Boolean

    /** Posts [timer]'s ongoing countdown to its end, with Cancel. Does nothing if [canPostRunning] is false. */
    fun showRunning(timer: CookTimer)

    /** Alerts that [timer] is done, replacing its countdown. Does nothing if [canPostDone] is false. */
    fun showDone(timer: CookTimer)

    /** Takes the timer [id]'s notification away, whichever is showing. */
    fun dismiss(id: Int)
}

@Singleton
class SystemCookTimerNotifications @Inject constructor(
    @ApplicationContext private val context: Context,
) : CookTimerNotifications {

    private val manager = context.getSystemService(NotificationManager::class.java)

    override fun canPostDone(): Boolean = canPost(DONE_CHANNEL_ID)

    override fun canPostRunning(): Boolean = canPost(RUNNING_CHANNEL_ID)

    private fun canPost(channelId: String): Boolean {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        val channelOff = manager.getNotificationChannel(channelId)?.importance == NotificationManager.IMPORTANCE_NONE
        return granted && manager.areNotificationsEnabled() && !channelOff
    }

    override fun showRunning(timer: CookTimer) {
        if (!canPostRunning()) return
        createRunningChannel()
        val notification = NotificationCompat.Builder(context, RUNNING_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(timer.label)
            .setWhen(timer.endsAt.toEpochMilli())
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setContentIntent(openAppPendingIntent(context))
            .addAction(0, context.getString(R.string.cook_timer_cancel), cancelPendingIntent(context, timer.id))
            .build()
        notify(timer.id, notification)
    }

    override fun showDone(timer: CookTimer) {
        if (!canPostDone()) return
        createDoneChannel()
        val notification = NotificationCompat.Builder(context, DONE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.cook_timer_done_title))
            .setContentText(timer.label)
            .setWhen(timer.endsAt.toEpochMilli())
            .setShowWhen(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(openAppPendingIntent(context))
            .setAutoCancel(true)
            .build()
        notify(timer.id, notification)
    }

    override fun dismiss(id: Int) {
        manager.cancel(TAG, id)
    }

    private fun notify(id: Int, notification: Notification) {
        try {
            manager.notify(TAG, id, notification)
        } catch (e: SecurityException) {
            // The permission went away since canPost(): nothing to show.
        }
    }

    private fun createRunningChannel() {
        val channel = NotificationChannel(
            RUNNING_CHANNEL_ID,
            context.getString(R.string.cook_timer_running_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply { description = context.getString(R.string.cook_timer_running_channel_description) }
        manager.createNotificationChannel(channel)
    }

    private fun createDoneChannel() {
        val channel = NotificationChannel(
            DONE_CHANNEL_ID,
            context.getString(R.string.cook_timer_done_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.cook_timer_done_channel_description)
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val DONE_CHANNEL_ID = "cook_timers_done"
        const val RUNNING_CHANNEL_ID = "cook_timers_running"

        /** The tag of every cook timer notification; the id is the timer's. */
        const val TAG = "cook_timer"
    }
}

/** The running notification's Cancel: a broadcast to [CookTimerAlarmReceiver] for the timer [id]. */
internal fun cancelPendingIntent(context: Context, id: Int): PendingIntent = PendingIntent.getBroadcast(
    context,
    id,
    Intent(context, CookTimerAlarmReceiver::class.java)
        .setAction(CookTimerAlarmReceiver.ACTION_CANCEL_TIMER)
        .putExtra(CookTimerAlarmReceiver.EXTRA_TIMER_ID, id),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

/**
 * Brings the app forward as the launcher does, so it shows where it was (cook mode, if that's open).
 * A timer doesn't yet know its recipe or meal, so it can't open cook mode for it directly.
 */
internal fun openAppPendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(
    context,
    0,
    Intent(context, MainActivity::class.java)
        .setAction(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)
