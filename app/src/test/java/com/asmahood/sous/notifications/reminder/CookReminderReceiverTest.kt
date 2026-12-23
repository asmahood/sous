package com.asmahood.sous.notifications.reminder

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.MainActivity
import com.asmahood.sous.data.cook.CookSessionRecord
import com.asmahood.sous.data.cook.CookSessionStore
import com.asmahood.sous.di.ApplicationScope
import com.asmahood.sous.di.HiltTestDispatcherRule
import com.asmahood.sous.notifications.timer.ACTION_OPEN_COOK_MODE
import com.asmahood.sous.notifications.timer.CookTimerTarget
import com.asmahood.sous.notifications.timer.SystemCookTimerNotifications
import com.asmahood.sous.notifications.timer.cookModeTarget
import com.asmahood.sous.testing.SousTestRunner
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.Clock
import java.time.Duration
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/**
 * A cook reminder's alarm (#395), through the manifest's receiver and the app's real session store,
 * scheduler and notifications: "Time to start …" on the Cook timers channel, opening the dish.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltAndroidTest
@RunWith(SousTestRunner::class)
@Config(application = HiltTestApplication::class)
class CookReminderReceiverTest {

    @get:Rule(order = 0)
    val dispatcherRule = HiltTestDispatcherRule()

    @get:Rule(order = 1)
    val hiltRule = HiltAndroidRule(this)

    @Inject
    @ApplicationScope
    lateinit var appScope: CoroutineScope

    @Inject
    lateinit var scheduler: CookReminderScheduler

    @Inject
    lateinit var store: CookSessionStore

    @Inject
    lateinit var clock: Clock

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val manager = app.getSystemService(NotificationManager::class.java)

    private val key = "cook:3:5,6"
    private val target = CookTimerTarget(recipeId = 3, sideRecipeIds = listOf(5L, 6L), sideSeasoningIds = listOf(9L, 0L), eatAt = 1_766_430_000_000)

    @Before
    fun setUp() {
        hiltRule.inject()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After
    fun tearDown() {
        appScope.cancel()
        ShadowAlarmManager.reset()
    }

    private fun test(body: suspend TestScope.() -> Unit) = runTest(dispatcherRule.dispatcher) { body() }

    /** A session with reminders for Rice, then Carrots and Peas together; their alarms' intents. */
    private suspend fun TestScope.sessionWithReminders(): List<Intent> {
        val now = clock.instant()
        store.update(key) { CookSessionRecord(key, target, now.toEpochMilli(), target.eatAt, now.plus(Duration.ofHours(1)).toEpochMilli()) }
        scheduler.replace(
            key,
            listOf(
                CookReminderSpec(now.plus(Duration.ofMinutes(20)), recipeId = 5, dishes = listOf("Rice")),
                CookReminderSpec(now.plus(Duration.ofMinutes(40)), recipeId = 6, dishes = listOf("Carrots", "Peas")),
            ),
        )
        advanceUntilIdle()
        // The alarm's PendingIntent has no getter; the field is deprecated only for that.
        @Suppress("DEPRECATION")
        return alarms.scheduledAlarms.sortedBy { it.triggerAtMs }.map { shadowOf(it.operation).savedIntent }
    }

    private fun deliver(intent: Intent) = CookReminderReceiver().onReceive(app, intent)

    private fun posted(): List<Notification> = shadowOf(manager).allNotifications

    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()

    @Test
    fun `the alarm shows Time to start, and its tap opens cook mode on that dish`() = test {
        val (rice, carrots) = sessionWithReminders()

        deliver(rice)
        deliver(carrots)
        advanceUntilIdle()

        val shown = posted().sortedBy { it.`when` }
        assertEquals(listOf("Time to start Rice", "Time to start Carrots and Peas"), shown.map { it.title() })
        assertTrue(shown.all { it.channelId == SystemCookTimerNotifications.DONE_CHANNEL_ID })
        val taps = shown.map { shadowOf(it.contentIntent) }
        for (tap in taps) {
            assertTrue(tap.isActivity)
            assertEquals(ComponentName(app, MainActivity::class.java), tap.savedIntent.component)
            assertEquals(ACTION_OPEN_COOK_MODE, tap.savedIntent.action)
            assertEquals(target, tap.savedIntent.cookModeTarget())
        }
        assertEquals(listOf(5L, 6L), taps.map { it.savedIntent.cookModeOpenTab() })
        assertTrue(store.session(key).first()!!.reminders.isEmpty())
    }

    @Test
    fun `nothing fires once the cook is stopped`() = test {
        val (rice) = sessionWithReminders()
        scheduler.clear(key)
        advanceUntilIdle()

        deliver(rice)
        advanceUntilIdle()

        assertTrue(posted().isEmpty())
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test
    fun `without notifications allowed nothing is posted`() = test {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val (rice) = sessionWithReminders()

        deliver(rice)
        advanceUntilIdle()

        assertTrue(posted().isEmpty())
    }

    @Test
    fun `a broadcast without a reminder or session does nothing`() = test {
        sessionWithReminders()

        deliver(Intent(CookReminderReceiver.ACTION_REMINDER_DUE))
        advanceUntilIdle()

        assertTrue(posted().isEmpty())
        assertEquals(2, store.session(key).first()!!.reminders.size)
    }

    @Test
    fun `the manifest declares the receiver, not exported`() {
        val info = app.packageManager.getReceiverInfo(ComponentName(app, CookReminderReceiver::class.java), 0)
        assertEquals(false, info.exported)
    }
}
