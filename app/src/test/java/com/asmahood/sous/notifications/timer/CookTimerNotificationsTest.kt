package com.asmahood.sous.notifications.timer

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.media.AudioAttributes
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.MainActivity
import com.asmahood.sous.testing.SousTestRunner
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** A cook timer's running countdown and its "Timer done" alert (#47 AC4). */
@RunWith(SousTestRunner::class)
class CookTimerNotificationsTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val notifications = SystemCookTimerNotifications(app)
    private val timer = CookTimer(7, "Simmer the sauce", Instant.parse("2026-12-12T18:20:00Z"), 20 * 60)

    private fun grant() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun posted(): List<Notification> = shadowOf(manager).allNotifications

    private fun postedFor(id: Int): Notification? = shadowOf(manager).getNotification(SystemCookTimerNotifications.TAG, id)

    @Test
    fun `the running countdown is a quiet ongoing chronometer to the end, with Cancel`() {
        grant()

        notifications.showRunning(timer)

        val notification = postedFor(timer.id)!!
        assertEquals(SystemCookTimerNotifications.RUNNING_CHANNEL_ID, notification.channelId)
        val channel = manager.getNotificationChannel(SystemCookTimerNotifications.RUNNING_CHANNEL_ID)
        assertEquals("Running timers", channel.name)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals("Simmer the sauce", notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(timer.endsAt.toEpochMilli(), notification.`when`)
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))

        val cancel = notification.actions.single()
        assertEquals("Cancel", cancel.title.toString())
        val intent = shadowOf(cancel.actionIntent).savedIntent
        assertEquals(ComponentName(app, CookTimerAlarmReceiver::class.java), intent.component)
        assertEquals(CookTimerAlarmReceiver.ACTION_CANCEL_TIMER, intent.action)
        assertEquals(timer.id, intent.getIntExtra(CookTimerAlarmReceiver.EXTRA_TIMER_ID, -1))
    }

    @Test
    fun `done alerts on the high-importance channel with the alarm sound and replaces the countdown`() {
        grant()
        notifications.showRunning(timer)

        notifications.showDone(timer)

        val notification = posted().single()
        assertEquals(SystemCookTimerNotifications.DONE_CHANNEL_ID, notification.channelId)
        assertEquals("Timer done", notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Simmer the sauce", notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(Notification.CATEGORY_ALARM, notification.category)
        assertTrue(notification.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertFalse(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)

        val channel = manager.getNotificationChannel(SystemCookTimerNotifications.DONE_CHANNEL_ID)
        assertEquals("Cook timers", channel.name)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertNotNull(channel.sound)
        assertEquals(AudioAttributes.USAGE_ALARM, channel.audioAttributes.usage)
    }

    @Test
    fun `tapping a timer started in cook mode opens that cook mode`() {
        grant()
        val target = CookTimerTarget(recipeId = 3, portions = 4, substitutes = listOf(9L), seasoningId = 5, sideRecipeIds = listOf(6L, 8L), eatAt = 1_766_430_000_000)
        val started = timer.copy(target = target)

        notifications.showRunning(started)
        val running = shadowOf(postedFor(7)!!.contentIntent)
        notifications.showDone(started)
        val done = shadowOf(postedFor(7)!!.contentIntent)

        for (tap in listOf(running, done)) {
            assertTrue(tap.isActivity)
            assertEquals(ComponentName(app, MainActivity::class.java), tap.savedIntent.component)
            assertEquals(ACTION_OPEN_COOK_MODE, tap.savedIntent.action)
            assertEquals(target, tap.savedIntent.cookModeTarget())
            assertEquals(7, tap.requestCode)
        }
    }

    @Test
    fun `the sides' seasonings read back from the tap (#402)`() {
        val target = CookTimerTarget(recipeId = 3, seasoningId = 5, sideRecipeIds = listOf(6L, 8L), sideSeasoningIds = listOf(11L, 0L))

        val intent = Intent(ACTION_OPEN_COOK_MODE).putCookModeTarget(target)

        assertEquals(listOf(11L, 0L), intent.cookModeTarget()?.sideSeasoningIds)
        assertEquals(target, intent.cookModeTarget())
    }

    @Test
    fun `a planned meal's target reads back with only the meal`() {
        val target = CookTimerTarget(mealId = 12)

        val intent = Intent(ACTION_OPEN_COOK_MODE).putCookModeTarget(target)

        assertEquals(target, intent.cookModeTarget())
        assertNull(Intent(Intent.ACTION_MAIN).putCookModeTarget(target).cookModeTarget())
        assertNull(Intent(ACTION_OPEN_COOK_MODE).cookModeTarget())
    }

    @Test
    fun `tapping done opens the app`() {
        grant()

        notifications.showDone(timer)

        val intent = shadowOf(posted().single().contentIntent).savedIntent
        assertEquals(ComponentName(app, MainActivity::class.java), intent.component)
    }

    @Test
    fun `each timer has its own notification, and dismissing one leaves the other`() {
        grant()
        val other = timer.copy(id = 8, label = "Rice")
        notifications.showRunning(timer)
        notifications.showRunning(other)
        assertEquals(2, posted().size)

        notifications.dismiss(timer.id)

        assertEquals("Rice", posted().single().extras.getCharSequence(Notification.EXTRA_TITLE).toString())
    }

    @Test
    fun `without the notification permission nothing is posted`() {
        assertFalse(notifications.canPostDone())
        assertFalse(notifications.canPostRunning())

        notifications.showRunning(timer)
        notifications.showDone(timer)

        assertTrue(posted().isEmpty())
    }

    @Test
    fun `with a channel off that kind isn't posted`() {
        grant()
        manager.createNotificationChannel(
            NotificationChannel(SystemCookTimerNotifications.RUNNING_CHANNEL_ID, "Running timers", NotificationManager.IMPORTANCE_NONE),
        )

        assertFalse(notifications.canPostRunning())
        assertTrue(notifications.canPostDone())
        notifications.showRunning(timer)
        assertTrue(posted().isEmpty())

        notifications.showDone(timer)
        assertEquals(SystemCookTimerNotifications.DONE_CHANNEL_ID, posted().single().channelId)
    }
}
