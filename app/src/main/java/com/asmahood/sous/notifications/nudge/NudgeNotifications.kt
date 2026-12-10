package com.asmahood.sous.notifications.nudge

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.asmahood.sous.MainActivity
import com.asmahood.sous.R
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Posts the weekly nudge, on its own "Weekly plan reminder" channel. */
interface NudgeNotifications {

    /**
     * True when the nudge would be shown: the notification permission is granted, the app's
     * notifications are on and the nudge's channel isn't turned off.
     */
    fun canPost(): Boolean

    /** Posts the nudge, replacing an earlier one. Does nothing if [canPost] is false. */
    fun post()

    /** Takes a posted nudge away; does nothing if none is showing. */
    fun cancel()
}

@Singleton
class SystemNudgeNotifications @Inject constructor(
    @ApplicationContext private val context: Context,
) : NudgeNotifications {

    private val manager = context.getSystemService(NotificationManager::class.java)

    override fun canPost(): Boolean {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        val channelOff = manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
        return granted && manager.areNotificationsEnabled() && !channelOff
    }

    override fun post() {
        if (!canPost()) return
        createChannel()
        val text = context.getString(R.string.nudge_text)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.nudge_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openPlanWeekPendingIntent(context))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            // The permission went away since canPost(): nothing to show.
        }
    }

    override fun cancel() {
        manager.cancel(NOTIFICATION_ID)
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.nudge_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply { description = context.getString(R.string.nudge_channel_description) }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "weekly_nudge"

        /** Apart from the digest's, so the two never replace each other. */
        const val NOTIFICATION_ID = 2
    }
}

/** The action of an intent to [MainActivity] that opens Plan my week's setup. */
const val ACTION_OPEN_PLAN_WEEK = "com.asmahood.sous.action.OPEN_PLAN_WEEK"

/** Whether this intent asks [MainActivity] to open Plan my week (#53 AC2). */
fun Intent?.opensPlanWeek(): Boolean = this?.action == ACTION_OPEN_PLAN_WEEK

/**
 * Opens Plan my week's setup over whatever the app shows: the existing task comes forward and
 * [MainActivity], on top, gets the intent in onNewIntent rather than being recreated.
 */
internal fun openPlanWeekPendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(
    context,
    0,
    Intent(context, MainActivity::class.java)
        .setAction(ACTION_OPEN_PLAN_WEEK)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)
