package com.asmahood.sous.notifications.timer

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.data.kitchen.MutableClock
import com.asmahood.sous.testing.SousTestRunner
import java.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager

/** Starting, cancelling and rescheduling cook timers (#47 AC4): the store, the alarms and the notifications together. */
@RunWith(SousTestRunner::class)
class CookTimerSchedulerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
    private val t0: Instant = Instant.parse("2026-12-12T18:00:00Z")
    private val clock = MutableClock(t0)
    private val notifications = FakeCookTimerNotifications()
    private lateinit var store: CookTimerStore

    private fun TestScope.scheduler(): AlarmCookTimerScheduler {
        store = testCookTimerStore(backgroundScope, folder.root.resolve("cook_timers.preferences_pb"))
        return AlarmCookTimerScheduler(context, store, notifications, clock)
    }

    /** The timer id each scheduled alarm is for (each test's timers end at different times). */
    private suspend fun alarmIds(): List<Int> {
        val byEnd = store.all().associate { it.endsAt.toEpochMilli() to it.id }
        return alarms.scheduledAlarms.map { byEnd[it.triggerAtMs] ?: -1 }
    }

    @After
    fun tearDown() {
        ShadowAlarmManager.reset()
    }

    @Test
    fun `starting a timer stores it, sets its alarm at the end and shows its countdown`() = runTest {
        val scheduler = scheduler()

        val timer = scheduler.start("Simmer the sauce", 20 * 60)

        assertEquals(t0.plusSeconds(20 * 60), timer.endsAt)
        assertEquals(listOf(timer), store.all())
        val alarm = alarms.scheduledAlarms.single()
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.getType())
        assertEquals(timer.endsAt.toEpochMilli(), alarm.triggerAtMs)
        assertEquals(listOf(timer.id), alarmIds())
        assertEquals(timer, notifications.running[timer.id])
    }

    @Test
    fun `with exact alarms allowed the alarm is exact and goes off while idle`() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val scheduler = scheduler()

        scheduler.start("Eggs", 7 * 60)

        assertTrue(scheduler.canScheduleExact())
        val alarm = alarms.scheduledAlarms.single()
        assertEquals(ShadowAlarmManager.WINDOW_EXACT, alarm.windowLengthMs)
        assertTrue(alarm.isAllowWhileIdle)
    }

    @Test
    fun `without exact alarms it falls back to an inexact alarm that still goes off while idle`() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val scheduler = scheduler()

        scheduler.start("Eggs", 7 * 60)

        assertFalse(scheduler.canScheduleExact())
        val alarm = alarms.scheduledAlarms.single()
        assertNotEquals(ShadowAlarmManager.WINDOW_EXACT, alarm.windowLengthMs)
        assertTrue(alarm.isAllowWhileIdle)
    }

    @Test
    fun `each timer has its own alarm, and cancelling one leaves the other`() = runTest {
        val scheduler = scheduler()
        val rice = scheduler.start("Rice", 15 * 60)
        val fish = scheduler.start("Fish", 8 * 60)
        assertEquals(setOf(rice.id, fish.id), alarmIds().toSet())

        scheduler.cancel(rice.id)

        assertEquals(listOf(fish.id), alarmIds())
        assertEquals(listOf(fish), store.all())
        assertEquals(setOf(fish.id), notifications.running.keys)
        assertEquals(listOf(rice.id), notifications.dismissed)
    }

    @Test
    fun `cancelling an unknown timer still takes its notification away`() = runTest {
        val scheduler = scheduler()

        scheduler.cancel(42)

        assertEquals(listOf(42), notifications.dismissed)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test
    fun `rescheduling sets running timers again and alerts the ones that ended meanwhile`() = runTest {
        val scheduler = scheduler()
        val short = scheduler.start("Short", 60)
        val long = scheduler.start("Long", 60 * 60)
        // A reboot: the alarms and notifications are gone, and the short timer ended while off.
        ShadowAlarmManager.reset()
        notifications.running.clear()
        clock.now = t0.plusSeconds(10 * 60)

        scheduler.reschedule()

        assertEquals(listOf(long.id), alarmIds())
        assertEquals(long.endsAt.toEpochMilli(), alarms.scheduledAlarms.single().triggerAtMs)
        assertEquals(setOf(long.id), notifications.running.keys)
        assertEquals(listOf(short), notifications.done)
        assertEquals(listOf(long), store.all())
    }

    @Test
    fun `rescheduling replaces each alarm rather than adding one`() = runTest {
        val scheduler = scheduler()
        scheduler.start("Rice", 15 * 60)

        scheduler.reschedule()
        scheduler.reschedule()

        assertEquals(1, alarms.scheduledAlarms.size)
    }
}
