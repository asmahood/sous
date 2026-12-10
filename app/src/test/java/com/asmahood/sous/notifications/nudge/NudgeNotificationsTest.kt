package com.asmahood.sous.notifications.nudge

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.MainActivity
import com.asmahood.sous.notifications.digest.SystemDigestNotifications
import com.asmahood.sous.notifications.digest.opensDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The weekly nudge notification (#53 AC1, AC2): its own channel, opening Plan my week. */
@RunWith(RobolectricTestRunner::class)
class NudgeNotificationsTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val notifications = SystemNudgeNotifications(app)

    private fun grant() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun posted(): List<Notification> = shadowOf(manager).allNotifications

    @Test
    fun `posts one notification on its own channel`() {
        grant()

        notifications.post()
        notifications.post()

        val notification = posted().single()
        assertEquals(SystemNudgeNotifications.CHANNEL_ID, notification.channelId)
        assertNotEquals(SystemDigestNotifications.CHANNEL_ID, SystemNudgeNotifications.CHANNEL_ID)
        assertNotEquals(SystemDigestNotifications.NOTIFICATION_ID, SystemNudgeNotifications.NOTIFICATION_ID)
        assertEquals("Weekly plan reminder", manager.getNotificationChannel(SystemNudgeNotifications.CHANNEL_ID).name)
        assertEquals("Plan your week", notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertTrue(notification.flags and Notification.FLAG_AUTO_CANCEL != 0)
    }

    @Test
    fun `tapping it opens Plan my week in MainActivity`() {
        grant()

        notifications.post()

        val intent = shadowOf(posted().single().contentIntent).savedIntent
        assertEquals(ComponentName(app, MainActivity::class.java), intent.component)
        assertTrue(intent.opensPlanWeek())
        assertFalse(intent.opensDigest())
    }

    @Test
    fun `without the notification permission it can't post and posts nothing`() {
        assertFalse(notifications.canPost())

        notifications.post()

        assertTrue(posted().isEmpty())
    }

    @Test
    fun `with its channel off it can't post`() {
        grant()
        assertTrue(notifications.canPost())

        manager.createNotificationChannel(
            NotificationChannel(SystemNudgeNotifications.CHANNEL_ID, "Weekly plan reminder", NotificationManager.IMPORTANCE_NONE),
        )
        assertFalse(notifications.canPost())
    }

    @Test
    fun `cancel takes the nudge away and leaves the digest`() {
        grant()
        val digest = Notification.Builder(app, SystemDigestNotifications.CHANNEL_ID).setSmallIcon(android.R.drawable.ic_dialog_info).build()
        manager.notify(SystemDigestNotifications.NOTIFICATION_ID, digest)
        notifications.post()

        notifications.cancel()

        assertEquals(listOf(SystemDigestNotifications.CHANNEL_ID), posted().map { it.channelId })
        // Nothing left to cancel: still fine.
        notifications.cancel()
    }
}
