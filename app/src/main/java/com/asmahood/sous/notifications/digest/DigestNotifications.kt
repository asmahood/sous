package com.asmahood.sous.notifications.digest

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

/** Posts the digest notification, on its own "Daily digest" channel. */
interface DigestNotifications {

    /**
     * True when a digest notification would be shown: the notification permission is granted, the
     * app's notifications are on and the "Daily digest" channel isn't turned off.
     */
    fun canPost(): Boolean

    /** Posts [lines] as the one digest notification, replacing an earlier one. Does nothing if [canPost] is false. */
    fun post(lines: List<DigestLine>)
}

@Singleton
class SystemDigestNotifications @Inject constructor(
    @ApplicationContext private val context: Context,
) : DigestNotifications {

    private val manager = context.getSystemService(NotificationManager::class.java)

    override fun canPost(): Boolean {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        val channelOff = manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
        return granted && manager.areNotificationsEnabled() && !channelOff
    }

    override fun post(lines: List<DigestLine>) {
        if (lines.isEmpty() || !canPost()) return
        createChannel()
        val texts = lines.map { it.text(context.resources) }
        val title = texts.first()
        val rest = texts.drop(1)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .apply { if (rest.isNotEmpty()) setContentText(rest.joinToString(" · ")) }
            .setStyle(NotificationCompat.BigTextStyle().bigText(rest.joinToString("\n")).setBigContentTitle(title))
            .setContentIntent(openDigestPendingIntent(context))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            // The permission went away since canPost(): nothing to show.
        }
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.digest_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply { description = context.getString(R.string.digest_channel_description) }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "daily_digest"
        const val NOTIFICATION_ID = 1
    }
}

/** The action of an intent to [MainActivity] that opens the digest screen. */
const val ACTION_OPEN_DIGEST = "com.asmahood.sous.action.OPEN_DIGEST"

/** Whether this intent asks [MainActivity] to open the digest screen. */
fun Intent?.opensDigest(): Boolean = this?.action == ACTION_OPEN_DIGEST

/**
 * Opens the digest screen over whatever the app shows: the existing task comes forward and
 * [MainActivity], on top, gets the intent in onNewIntent rather than being recreated.
 */
internal fun openDigestPendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(
    context,
    0,
    Intent(context, MainActivity::class.java)
        .setAction(ACTION_OPEN_DIGEST)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)
