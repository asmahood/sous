package com.asmahood.sous.notifications.digest

import android.app.AlarmManager
import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.notifications.nudge.AlarmNudgeScheduler
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.LocalDate
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.TimeZone
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/**
 * A reboot, an app update, a clock change or a time zone change reschedules the digest, through the
 * manifest's receiver and the app's real scheduler.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class DigestRescheduleReceiverTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val defaultZone = TimeZone.getDefault()

    @Before
    fun setUp() {
        hiltRule.inject()
        TimeZone.setDefault(TimeZone.getTimeZone("America/Toronto"))
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(defaultZone)
        ShadowAlarmManager.reset()
    }

    /** Delivers [action] to the manifest receiver and waits for its async reschedule. */
    private fun receive(action: String) {
        receive(action, expectedAlarms = 1)
    }

    /** Like [receive], also clearing the nudge's alarm, and waits for [expectedAlarms] alarms. */
    private fun receive(action: String, expectedAlarms: Int) {
        val alarmManager = app.getSystemService(AlarmManager::class.java)
        alarmManager.cancel(AlarmDigestScheduler.alarmIntent(app))
        alarmManager.cancel(AlarmNudgeScheduler.alarmIntent(app))
        DigestRescheduleReceiver().onReceive(app, Intent(action))
        val deadline = System.currentTimeMillis() + 10_000
        while (alarms.scheduledAlarms.size < expectedAlarms && System.currentTimeMillis() < deadline) Thread.sleep(10)
    }

    /** The scheduled digest alarm's time, as a local date-time in [zone]. */
    private fun alarmAt(zone: ZoneId): ZonedDateTime =
        java.time.Instant.ofEpochMilli(alarms.scheduledAlarms.single().triggerAtTime).atZone(zone)

    @Test
    fun `boot, update, clock and time zone changes each schedule the digest`() {
        for (action in listOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )) {
            receive(action)
            assertEquals(action, 1, alarms.scheduledAlarms.size)
            assertEquals(action, LocalTime.of(17, 0), alarmAt(ZoneId.of("America/Toronto")).toLocalTime())
        }
    }

    @Test
    fun `after a time zone change the digest is at the digest time in the new zone`() {
        receive(Intent.ACTION_BOOT_COMPLETED)
        val toronto = alarmAt(ZoneId.of("America/Toronto"))

        TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"))
        receive(Intent.ACTION_TIMEZONE_CHANGED)

        val london = alarmAt(ZoneId.of("Europe/London"))
        assertEquals(LocalTime.of(17, 0), london.toLocalTime())
        assertTrue("moved from $toronto to $london", london.toInstant() != toronto.toInstant())
        assertTrue(!london.toLocalDate().isBefore(LocalDate.now(ZoneId.of("Europe/London"))))
    }

    @Test
    fun `with the weekly nudge on, the same broadcasts schedule it too`() {
        runBlocking { settingsRepository.setWeeklyNudgeEnabled(true) }

        for (action in DigestRescheduleReceiver.ACTIONS) {
            receive(action, expectedAlarms = 2)
            assertEquals(action, 2, alarms.scheduledAlarms.size)
            val nudge = alarms.scheduledAlarms
                .map { java.time.Instant.ofEpochMilli(it.triggerAtTime).atZone(ZoneId.of("America/Toronto")) }
                .single { it.dayOfWeek == DayOfWeek.SUNDAY && it.toLocalTime() == LocalTime.of(10, 0) }
            assertTrue(action, !nudge.toLocalDate().isBefore(LocalDate.now(ZoneId.of("America/Toronto"))))
        }
    }

    @Test
    fun `other broadcasts are ignored`() {
        DigestRescheduleReceiver().onReceive(app, Intent(Intent.ACTION_SCREEN_ON))
        Thread.sleep(200)

        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test
    fun `the manifest declares the receiver for every reschedule broadcast`() {
        for (action in DigestRescheduleReceiver.ACTIONS) {
            val receivers = app.packageManager.queryBroadcastReceivers(Intent(action).setPackage(app.packageName), 0)
            assertTrue(action, receivers.any { it.activityInfo.name == DigestRescheduleReceiver::class.java.name })
        }
    }
}
