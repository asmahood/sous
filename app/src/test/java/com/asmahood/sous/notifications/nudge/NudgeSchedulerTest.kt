package com.asmahood.sous.notifications.nudge

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.data.kitchen.MutableClock
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import java.time.DayOfWeek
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

/** When the weekly nudge runs (#53 AC1) and how its alarm is set. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class NudgeSchedulerTest {

    private val zone = ZoneId.of("America/Toronto")
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))

    // 2026-12-09 is a Wednesday; the default nudge is Sunday at 10:00.
    private val wednesday = LocalDate.of(2026, 12, 9)
    private val sunday = LocalDate.of(2026, 12, 13)
    private val settings = FakeSettingsRepository(Settings(weeklyNudgeEnabled = true))
    private val clock = MutableClock(at(wednesday, 12, 0), zone)

    private fun at(date: LocalDate, hour: Int, minute: Int): Instant = ZonedDateTime.of(date, LocalTime.of(hour, minute), zone).toInstant()

    private fun TestScope.scheduler() = AlarmNudgeScheduler(context, settings, clock, backgroundScope)

    private fun onlyAlarm(): ShadowAlarmManager.ScheduledAlarm = alarms.scheduledAlarms.single()

    @After
    fun tearDown() {
        ShadowAlarmManager.reset()
    }

    // ---- nextNudgeRun ----

    private fun next(date: LocalDate, hour: Int, minute: Int, day: DayOfWeek = DayOfWeek.SUNDAY) =
        nextNudgeRun(ZonedDateTime.of(date, LocalTime.of(hour, minute), zone), day, LocalTime.of(10, 0))

    @Test
    fun `the next run is the coming nudge day`() {
        assertEquals(ZonedDateTime.of(sunday, LocalTime.of(10, 0), zone), next(wednesday, 12, 0))
        assertEquals(
            ZonedDateTime.of(LocalDate.of(2026, 12, 10), LocalTime.of(10, 0), zone),
            next(wednesday, 12, 0, DayOfWeek.THURSDAY),
        )
    }

    @Test
    fun `on the nudge day it is today until the nudge time, then a week later`() {
        assertEquals(ZonedDateTime.of(sunday, LocalTime.of(10, 0), zone), next(sunday, 9, 59))
        // At the nudge time it has just run: the next one is next week.
        assertEquals(ZonedDateTime.of(sunday.plusWeeks(1), LocalTime.of(10, 0), zone), next(sunday, 10, 0))
        assertEquals(ZonedDateTime.of(sunday.plusWeeks(1), LocalTime.of(10, 0), zone), next(sunday, 22, 0))
    }

    @Test
    fun `a nudge time in the spring-forward gap runs just after it, the same day`() {
        // 2026-03-08 (a Sunday) 02:00 doesn't exist in Toronto: clocks go to 03:00.
        val day = LocalDate.of(2026, 3, 8)
        val next = nextNudgeRun(ZonedDateTime.of(day, LocalTime.of(1, 0), zone), DayOfWeek.SUNDAY, LocalTime.of(2, 30))
        assertEquals(day, next.toLocalDate())
        assertEquals(LocalTime.of(3, 30), next.toLocalTime())
    }

    // ---- The alarm ----

    @Test
    fun `the nudge goes off within 15 minutes after the nudge time`() = runTest {
        scheduler().reschedule()

        val alarm = onlyAlarm()
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
        assertEquals(at(sunday, 10, 0).toEpochMilli(), alarm.triggerAtTime)
        assertEquals(AlarmNudgeScheduler.INEXACT_WINDOW_MILLIS, alarm.windowLengthMs)
    }

    @Test
    fun `off by default, there is no alarm`() = runTest {
        settings.settings.value = Settings()

        scheduler().reschedule()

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
    fun `once started, a change to the nudge settings reschedules`() = runTest(UnconfinedTestDispatcher()) {
        scheduler().start()
        assertEquals(at(sunday, 10, 0).toEpochMilli(), onlyAlarm().triggerAtTime)

        settings.settings.value = Settings(weeklyNudgeEnabled = true, weeklyNudgeDay = DayOfWeek.SATURDAY)
        assertEquals(at(LocalDate.of(2026, 12, 12), 10, 0).toEpochMilli(), onlyAlarm().triggerAtTime)

        settings.settings.value = Settings(
            weeklyNudgeEnabled = true,
            weeklyNudgeDay = DayOfWeek.SATURDAY,
            weeklyNudgeTime = LocalTime.of(8, 30),
        )
        assertEquals(at(LocalDate.of(2026, 12, 12), 8, 30).toEpochMilli(), onlyAlarm().triggerAtTime)

        settings.settings.value = Settings(weeklyNudgeEnabled = false)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }
}
