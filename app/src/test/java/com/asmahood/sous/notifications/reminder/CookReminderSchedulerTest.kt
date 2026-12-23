package com.asmahood.sous.notifications.reminder

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.data.cook.CookSessionRecord
import com.asmahood.sous.data.cook.CookSessionStore
import com.asmahood.sous.data.kitchen.MutableClock
import com.asmahood.sous.notifications.timer.CookTimerTarget
import com.asmahood.sous.testing.SousTestRunner
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager

/** A cook session's reminders (#395): set, replaced, fired, cleared and rescheduled, with their alarms. */
@RunWith(SousTestRunner::class)
class CookReminderSchedulerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
    private val t0: Instant = Instant.parse("2026-12-22T17:00:00Z")
    private val clock = MutableClock(t0)
    private val notifications = FakeCookReminderNotifications()
    private lateinit var store: CookSessionStore

    private val key = "cook:3:5,6"
    private val target = CookTimerTarget(recipeId = 3, sideRecipeIds = listOf(5L, 6L), sideSeasoningIds = listOf(9L, 0L))

    private suspend fun TestScope.scheduler(withSession: Boolean = true): AlarmCookReminderScheduler {
        store = testCookSessionStore(backgroundScope, folder.root.resolve("cook_sessions.preferences_pb"), clock)
        if (withSession) {
            store.update(key) {
                CookSessionRecord(key, target, t0.toEpochMilli(), routeEatAt = null, eatAtMillis = t0.plusSeconds(3600).toEpochMilli())
            }
        }
        return AlarmCookReminderScheduler(context, store, notifications, clock)
    }

    private fun minutes(n: Long): Instant = t0.plus(Duration.ofMinutes(n))

    private val rice = CookReminderSpec(minutes(20), recipeId = 5, dishes = listOf("Rice"))
    private val carrots = CookReminderSpec(minutes(40), recipeId = 6, dishes = listOf("Carrots", "Peas"))

    private suspend fun reminders() = store.session(key).first()?.reminders.orEmpty()

    /** The (session key, reminder id) of each alarm set. */
    private fun alarmed(): List<Pair<String?, Int>> = alarms.scheduledAlarms.map { alarm ->
        // The alarm's PendingIntent has no getter; the field is deprecated only for that.
        @Suppress("DEPRECATION")
        val intent: Intent = shadowOf(alarm.operation).savedIntent
        assertEquals(CookReminderReceiver.ACTION_REMINDER_DUE, intent.action)
        intent.getStringExtra(CookReminderReceiver.EXTRA_SESSION_KEY) to intent.getIntExtra(CookReminderReceiver.EXTRA_REMINDER_ID, -1)
    }

    @After
    fun tearDown() {
        ShadowAlarmManager.reset()
    }

    @Test
    fun `replace keeps the reminders still ahead and sets an alarm at each`() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val scheduler = scheduler()

        scheduler.replace(key, listOf(CookReminderSpec(t0, recipeId = 3, dishes = listOf("Chicken")), rice, carrots))

        val stored = reminders()
        assertEquals(listOf(rice.at, carrots.at), stored.map { it.at })
        assertEquals(listOf(listOf("Rice"), listOf("Carrots", "Peas")), stored.map { it.dishes })
        assertEquals(stored.map { it.atMillis }, alarms.scheduledAlarms.map { it.triggerAtMs })
        assertEquals(stored.map { key to it.id }, alarmed())
        assertTrue(alarms.scheduledAlarms.all { it.windowLengthMs == ShadowAlarmManager.WINDOW_EXACT })
    }

    @Test
    fun `replacing cancels the old alarms, and the same reminders again change nothing`() = runTest {
        val scheduler = scheduler()
        scheduler.replace(key, listOf(rice, carrots))
        val first = reminders()

        scheduler.replace(key, listOf(rice, carrots))
        assertEquals(first, reminders())

        scheduler.replace(key, listOf(rice.copy(at = minutes(25))))
        val now = reminders()
        assertEquals(listOf(minutes(25)), now.map { it.at })
        assertEquals(listOf(key to now.single().id), alarmed())
    }

    @Test
    fun `without a session nothing is set`() = runTest {
        val scheduler = scheduler(withSession = false)

        scheduler.replace(key, listOf(rice))

        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertNull(store.session(key).first())
    }

    @Test
    fun `a reminder that fires leaves the session and shows once`() = runTest {
        val scheduler = scheduler()
        scheduler.replace(key, listOf(rice, carrots))
        val (first, second) = reminders()
        clock.now = rice.at

        scheduler.fire(key, first.id)
        scheduler.fire(key, first.id)

        assertEquals(listOf(second), reminders())
        assertEquals(listOf(first), notifications.shown.map { it.second })
        assertEquals(target, notifications.shown.single().first.target)
        assertEquals(listOf(first.id), store.session(key).first()?.shown)
    }

    @Test
    fun `clear cancels the alarms, takes shown reminders away and ends the session, and nothing fires after`() = runTest {
        val scheduler = scheduler()
        scheduler.replace(key, listOf(rice, carrots))
        val (first, second) = reminders()
        scheduler.fire(key, first.id)

        scheduler.clear(key)
        scheduler.fire(key, second.id)

        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertEquals(listOf(first.id), notifications.dismissed)
        assertNull(store.session(key).first())
        assertEquals(1, notifications.shown.size)
    }

    @Test
    fun `reschedule sets the alarms again, shows what came due meanwhile and ends expired sessions`() = runTest {
        val scheduler = scheduler()
        scheduler.replace(key, listOf(rice, carrots))
        val (first, second) = reminders()
        val old = "meal:8"
        store.update(old) {
            CookSessionRecord(old, CookTimerTarget(mealId = 8), t0.minus(Duration.ofHours(11)).toEpochMilli(), null, t0.toEpochMilli())
        }
        scheduler.replace(old, listOf(CookReminderSpec(minutes(70), dishes = listOf("Soup"))))
        ShadowAlarmManager.reset()
        clock.now = minutes(61)

        scheduler.reschedule()

        assertEquals(listOf(first, second), notifications.shown.map { it.second })
        assertTrue(reminders().isEmpty())
        assertNull(store.session(old).first())
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test
    fun `reschedule sets alarms for reminders still ahead`() = runTest {
        val scheduler = scheduler()
        scheduler.replace(key, listOf(rice, carrots))
        val (first, second) = reminders()
        ShadowAlarmManager.reset()
        clock.now = minutes(30)

        scheduler.reschedule()

        assertEquals(listOf(first), notifications.shown.map { it.second })
        assertEquals(listOf(key to second.id), alarmed())
    }
}
