package com.asmahood.sous.notifications.digest

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The digest notification (#52 AC1): one, on its own channel, opening the digest screen. */
@RunWith(RobolectricTestRunner::class)
class DigestNotificationsTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val notifications = SystemDigestNotifications(app)

    private val lines = listOf(
        DigestLine.Tonight(listOf("Tray bake chicken"), leftovers = false),
        DigestLine.UseSoon(listOf("Spinach", "Cream"), more = 1),
        DigestLine.Thaw(listOf("Salmon")),
    )

    private fun grant() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun posted(): List<Notification> = shadowOf(manager).allNotifications

    @Test
    fun `posts one notification on the Daily digest channel, tonight as its title`() {
        grant()

        notifications.post(lines)

        val notification = posted().single()
        assertEquals(SystemDigestNotifications.CHANNEL_ID, notification.channelId)
        assertEquals("Daily digest", manager.getNotificationChannel(SystemDigestNotifications.CHANNEL_ID).name)
        assertEquals("Tonight: Tray bake chicken", notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(
            "Use soon: Spinach, Cream, +1\nThaw for tomorrow: Salmon",
            notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString(),
        )
        assertTrue(notification.flags and Notification.FLAG_AUTO_CANCEL != 0)
    }

    @Test
    fun `a new digest replaces the last one`() {
        grant()

        notifications.post(lines)
        notifications.post(lines.drop(1))

        assertEquals("Use soon: Spinach, Cream, +1", posted().single().extras.getCharSequence(Notification.EXTRA_TITLE).toString())
    }

    @Test
    fun `tapping it opens the digest screen in MainActivity`() {
        grant()

        notifications.post(lines)

        val intent = shadowOf(posted().single().contentIntent).savedIntent
        assertEquals(ComponentName(app, MainActivity::class.java), intent.component)
        assertTrue(intent.opensDigest())
    }

    @Test
    fun `without the notification permission it can't post and posts nothing`() {
        assertFalse(notifications.canPost())

        notifications.post(lines)

        assertTrue(posted().isEmpty())
    }

    @Test
    fun `with the app's notifications or the digest channel off it can't post`() {
        grant()
        assertTrue(notifications.canPost())

        shadowOf(manager).setNotificationsEnabled(false)
        assertFalse(notifications.canPost())

        shadowOf(manager).setNotificationsEnabled(true)
        manager.createNotificationChannel(NotificationChannel(SystemDigestNotifications.CHANNEL_ID, "Daily digest", NotificationManager.IMPORTANCE_NONE))
        assertFalse(notifications.canPost())
    }
}
