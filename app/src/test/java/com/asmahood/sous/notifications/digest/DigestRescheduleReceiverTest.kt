package com.asmahood.sous.notifications.digest

import android.app.AlarmManager
import android.app.Application
import android.content.Intent
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.di.ApplicationScope
import com.asmahood.sous.di.CoroutinesModule
import com.asmahood.sous.di.DataStoreModule
import com.asmahood.sous.di.DefaultDispatcher
import com.asmahood.sous.di.IoDispatcher
import com.asmahood.sous.notifications.nudge.AlarmNudgeScheduler
import com.asmahood.sous.testing.SousTestRunner
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.TimeZone
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/**
 * A reboot, an app update, a clock change or a time zone change reschedules the digest, through the
 * manifest's receiver and the app's real scheduler. The app scope and the settings store run on the
 * test scheduler, so each broadcast's work finishes in virtual time.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltAndroidTest
@RunWith(SousTestRunner::class)
@Config(application = HiltTestApplication::class)
@UninstallModules(CoroutinesModule::class, DataStoreModule::class)
class DigestRescheduleReceiverTest {

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val tmp = TemporaryFolder()

    private val scheduler = TestCoroutineScheduler()

    @BindValue
    @field:DefaultDispatcher
    val dispatcher: CoroutineDispatcher = StandardTestDispatcher(scheduler)

    @BindValue
    @field:IoDispatcher
    val ioDispatcher: CoroutineDispatcher = dispatcher

    @BindValue
    @field:ApplicationScope
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher)

    @BindValue
    val settingsStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        scope = appScope,
        produceFile = { File(tmp.root, "settings.preferences_pb") },
    )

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
        appScope.cancel()
        TimeZone.setDefault(defaultZone)
        ShadowAlarmManager.reset()
    }

    private fun test(body: suspend TestScope.() -> Unit) = runTest(dispatcher) { body() }

    /** Clears both alarms, delivers [action] to the manifest receiver and runs its async reschedule. */
    private fun TestScope.receive(action: String) {
        val alarmManager = app.getSystemService(AlarmManager::class.java)
        alarmManager.cancel(AlarmDigestScheduler.alarmIntent(app))
        alarmManager.cancel(AlarmNudgeScheduler.alarmIntent(app))
        DigestRescheduleReceiver().onReceive(app, Intent(action))
        advanceUntilIdle()
    }

    /** The scheduled digest alarm's time, as a local date-time in [zone]. */
    private fun alarmAt(zone: ZoneId): ZonedDateTime =
        java.time.Instant.ofEpochMilli(alarms.scheduledAlarms.single().triggerAtMs).atZone(zone)

    @Test
    fun `boot, update, clock and time zone changes each schedule the digest`() = test {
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
    fun `after a time zone change the digest is at the digest time in the new zone`() = test {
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
    fun `with the weekly nudge on, the same broadcasts schedule it too`() = test {
        settingsRepository.setWeeklyNudgeEnabled(true)
        advanceUntilIdle()

        for (action in DigestRescheduleReceiver.ACTIONS) {
            receive(action)
            assertEquals(action, 2, alarms.scheduledAlarms.size)
            val nudge = alarms.scheduledAlarms
                .map { java.time.Instant.ofEpochMilli(it.triggerAtMs).atZone(ZoneId.of("America/Toronto")) }
                .single { it.dayOfWeek == DayOfWeek.SUNDAY && it.toLocalTime() == LocalTime.of(10, 0) }
            assertTrue(action, !nudge.toLocalDate().isBefore(LocalDate.now(ZoneId.of("America/Toronto"))))
        }
    }

    @Test
    fun `other broadcasts are ignored`() = test {
        receive(Intent.ACTION_SCREEN_ON)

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
