package com.asmahood.sous.notifications.digest

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.data.kitchen.MutableClock
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager

/** When the digest runs (#52 AC1) and how its alarm is set. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DigestSchedulerTest {

    private val zone = ZoneId.of("America/Toronto")
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
    private val settings = FakeSettingsRepository()
    private val clock = MutableClock(at(LocalDate.of(2026, 12, 9), 12, 0), zone)

    private fun at(date: LocalDate, hour: Int, minute: Int): Instant = ZonedDateTime.of(date, LocalTime.of(hour, minute), zone).toInstant()

    private fun TestScope.scheduler() = AlarmDigestScheduler(context, settings, clock, backgroundScope)

    private fun onlyAlarm(): ShadowAlarmManager.ScheduledAlarm = alarms.scheduledAlarms.single()

    @After
    fun tearDown() {
        ShadowAlarmManager.reset()
    }

    // ---- nextDigestRun ----

    @Test
    fun `the next run is today when the digest time is still ahead, else tomorrow`() {
        val day = LocalDate.of(2026, 12, 9)
        val five = LocalTime.of(17, 0)
        fun next(hour: Int, minute: Int) = nextDigestRun(ZonedDateTime.of(day, LocalTime.of(hour, minute), zone), five)
        assertEquals(ZonedDateTime.of(day, five, zone), next(12, 0))
        assertEquals(ZonedDateTime.of(day, five, zone), next(16, 59))
        // At the digest time it has just run: the next one is tomorrow.
        assertEquals(ZonedDateTime.of(day.plusDays(1), five, zone), next(17, 0))
        assertEquals(ZonedDateTime.of(day.plusDays(1), five, zone), next(23, 30))
    }

    @Test
    fun `a digest time at midnight runs at the start of the next day`() {
        val day = LocalDate.of(2026, 12, 9)
        val next = nextDigestRun(ZonedDateTime.of(day, LocalTime.of(9, 0), zone), LocalTime.MIDNIGHT)
        assertEquals(ZonedDateTime.of(day.plusDays(1), LocalTime.MIDNIGHT, zone), next)
    }

    @Test
    fun `a digest time in the spring-forward gap runs just after it, the same day`() {
        // 2026-03-08 02:00 doesn't exist in Toronto: clocks go to 03:00.
        val day = LocalDate.of(2026, 3, 8)
        val next = nextDigestRun(ZonedDateTime.of(day, LocalTime.of(1, 0), zone), LocalTime.of(2, 30))
        assertEquals(day, next.toLocalDate())
        assertEquals(LocalTime.of(3, 30), next.toLocalTime())
    }

    @Test
    fun `a digest time in the fall-back overlap runs once, at its first occurrence`() {
        val day = LocalDate.of(2026, 11, 1)
        val next = nextDigestRun(ZonedDateTime.of(day, LocalTime.of(0, 30), zone), LocalTime.of(1, 30))
        assertEquals(ZonedDateTime.ofLocal(day.atTime(1, 30), zone, null).withEarlierOffsetAtOverlap(), next)
    }

    // ---- The alarm ----

    @Test
    fun `an inexact digest goes off within 15 minutes after the digest time`() = runTest {
        scheduler().reschedule()

        val alarm = onlyAlarm()
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
        assertEquals(at(LocalDate.of(2026, 12, 9), 17, 0).toEpochMilli(), alarm.triggerAtTime)
        assertEquals(AlarmDigestScheduler.INEXACT_WINDOW_MILLIS, alarm.windowLengthMs)
    }

    @Test
    fun `exact timing with the alarms permission sets an exact alarm`() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        settings.settings.value = Settings(digestExactTiming = true)

        scheduler().reschedule()

        val alarm = onlyAlarm()
        assertEquals(at(LocalDate.of(2026, 12, 9), 17, 0).toEpochMilli(), alarm.triggerAtTime)
        assertEquals(ShadowAlarmManager.WINDOW_EXACT, alarm.windowLengthMs)
        assertTrue(alarm.isAllowWhileIdle)
    }

    @Test
    fun `exact timing without the alarms permission falls back to inexact`() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        settings.settings.value = Settings(digestExactTiming = true)

        val scheduler = scheduler()
        scheduler.reschedule()

        assertEquals(false, scheduler.canScheduleExact())
        assertEquals(AlarmDigestScheduler.INEXACT_WINDOW_MILLIS, onlyAlarm().windowLengthMs)
    }

    @Test
    fun `after the digest time the alarm is for tomorrow`() = runTest {
        clock.now = at(LocalDate.of(2026, 12, 9), 18, 0)

        scheduler().reschedule()

        assertEquals(at(LocalDate.of(2026, 12, 10), 17, 0).toEpochMilli(), onlyAlarm().triggerAtTime)
    }

    @Test
    fun `turning the digest off cancels its alarm`() = runTest {
        val scheduler = scheduler()
        scheduler.reschedule()
        settings.settings.value = Settings(digestEnabled = false)

        scheduler.reschedule()

        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test
    fun `rescheduling replaces the alarm rather than adding one`() = runTest {
        val scheduler = scheduler()
        scheduler.reschedule()
        scheduler.reschedule()

        assertEquals(1, alarms.scheduledAlarms.size)
    }

    @Test
    fun `once started, a change to the digest settings reschedules`() = runTest(UnconfinedTestDispatcher()) {
        scheduler().start()
        assertEquals(at(LocalDate.of(2026, 12, 9), 17, 0).toEpochMilli(), onlyAlarm().triggerAtTime)

        settings.settings.value = Settings(digestTime = LocalTime.of(19, 30))
        assertEquals(at(LocalDate.of(2026, 12, 9), 19, 30).toEpochMilli(), onlyAlarm().triggerAtTime)

        settings.settings.value = Settings(digestTime = LocalTime.of(19, 30), digestEnabled = false)
        assertTrue(alarms.scheduledAlarms.isEmpty())

        settings.settings.value = Settings(digestTime = LocalTime.of(8, 0))
        assertEquals(at(LocalDate.of(2026, 12, 10), 8, 0).toEpochMilli(), onlyAlarm().triggerAtTime)
    }
}
