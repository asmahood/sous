package com.asmahood.sous.notifications.timer

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.di.ApplicationScope
import com.asmahood.sous.di.HiltTestDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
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
 * A cook timer's alarm and its notification's Cancel, through the manifest's receiver and the app's
 * real store, scheduler and notifications. The app scope and the timers' store run on the test
 * scheduler, so each broadcast's work finishes in virtual time.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltAndroidTest
@RunWith(SousTestRunner::class)
@Config(application = HiltTestApplication::class)
class CookTimerAlarmReceiverTest {

    @get:Rule(order = 0)
    val dispatcherRule = HiltTestDispatcherRule()

    @get:Rule(order = 1)
    val hiltRule = HiltAndroidRule(this)

    @Inject
    @ApplicationScope
    lateinit var appScope: CoroutineScope

    @Inject
    lateinit var scheduler: CookTimerScheduler

    @Inject
    lateinit var store: CookTimerStore

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val manager = app.getSystemService(NotificationManager::class.java)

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

    private fun send(action: String, id: Int) {
        CookTimerAlarmReceiver().onReceive(
            app,
            Intent(app, CookTimerAlarmReceiver::class.java).setAction(action).putExtra(CookTimerAlarmReceiver.EXTRA_TIMER_ID, id),
        )
    }

    private fun posted(): List<Notification> = shadowOf(manager).allNotifications

    @Test
    fun `the alarm clears the timer and alerts that it's done`() = test {
        val timer = scheduler.start("Simmer the sauce", 20 * 60)

        send(CookTimerAlarmReceiver.ACTION_TIMER_DONE, timer.id)
        advanceUntilIdle()

        assertTrue(store.all().isEmpty())
        val done = posted().single()
        assertEquals(SystemCookTimerNotifications.DONE_CHANNEL_ID, done.channelId)
        assertEquals("Simmer the sauce", done.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }

    @Test
    fun `an alarm for a timer that was already cancelled shows nothing`() = test {
        val timer = scheduler.start("Rice", 15 * 60)
        scheduler.cancel(timer.id)

        send(CookTimerAlarmReceiver.ACTION_TIMER_DONE, timer.id)
        advanceUntilIdle()

        assertTrue(posted().isEmpty())
    }

    @Test
    fun `Cancel takes the countdown away at once, then the timer and its alarm`() = test {
        val timer = scheduler.start("Rice", 15 * 60)
        val other = scheduler.start("Fish", 8 * 60)
        assertEquals(2, posted().size)

        send(CookTimerAlarmReceiver.ACTION_CANCEL_TIMER, timer.id)
        // Before any async work runs.
        assertEquals("Fish", posted().single().extras.getCharSequence(Notification.EXTRA_TITLE).toString())

        advanceUntilIdle()
        assertEquals(listOf(other), store.all())
        assertEquals(1, alarms.scheduledAlarms.size)
    }

    @Test
    fun `a broadcast without a timer id does nothing`() = test {
        scheduler.start("Rice", 15 * 60)

        CookTimerAlarmReceiver().onReceive(app, Intent(CookTimerAlarmReceiver.ACTION_CANCEL_TIMER))
        advanceUntilIdle()

        assertEquals(1, store.all().size)
        assertEquals(1, posted().size)
    }

    @Test
    fun `the manifest declares the receiver, not exported`() {
        val info = app.packageManager.getReceiverInfo(
            android.content.ComponentName(app, CookTimerAlarmReceiver::class.java),
            0,
        )
        assertEquals(false, info.exported)
    }
}
