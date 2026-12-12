package com.asmahood.sous.notifications.digest

import com.asmahood.sous.data.kitchen.MutableClock
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** One digest run (#52 AC1): one notification when there's something to report, none otherwise. */
@RunWith(SousJUnitRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class DigestRunnerTest {

    private val settings = FakeSettingsRepository(Settings(setupCompleted = true))
    private val kitchen = FakeKitchenStateRepository()
    private val store = FakeDigestStateStore()
    private val notifications = FakeDigestNotifications()
    private val scheduler = FakeDigestScheduler()
    private val clock = MutableClock(Instant.parse("2026-12-02T17:00:00Z"), ZoneOffset.UTC)
    private val runner = DigestRunner(settings, kitchen, store, notifications, scheduler, clock)

    @Test
    fun `a digest is posted as one notification, tonight first`() = runTest {
        kitchen.state.value = digestKitchen()

        assertEquals(DigestRunResult.POSTED, runner.run())

        assertEquals(
            listOf(
                listOf(
                    DigestLine.Tonight(listOf("Tray bake chicken", "Rice"), leftovers = false),
                    DigestLine.UseSoon(listOf("Spinach"), more = 0),
                ),
            ),
            notifications.posted,
        )
        assertEquals(DIGEST_TODAY, store.state.value.lastRunDate)
        assertEquals(1, scheduler.reschedules)
    }

    @Test
    fun `nothing to report posts nothing`() = runTest {
        kitchen.state.value = emptyDigestKitchen()

        assertEquals(DigestRunResult.NOTHING, runner.run())

        assertTrue(notifications.posted.isEmpty())
        assertEquals(1, scheduler.reschedules)
    }

    @Test
    fun `a digest of just a marinade is posted`() = runTest {
        kitchen.state.value = marinadeDigestKitchen()

        assertEquals(DigestRunResult.POSTED, runner.run())

        val line = notifications.posted.single().single() as DigestLine.Marinade
        assertEquals(8L, line.recipeId)
        assertEquals("Teriyaki marinade", line.name)
        assertEquals(MarinadeStart(MarinadeStart.Day.TONIGHT, LocalTime.of(21, 0)), line.start)
        assertEquals(MealDay.Tomorrow, line.mealDay)
        assertEquals("Salmon", line.dish)
    }

    @Test
    fun `a digest with no line to say posts nothing`() = runTest {
        kitchen.state.value = seasoningOnlyDigestKitchen()

        assertEquals(DigestRunResult.NOTHING, runner.run())

        assertTrue(notifications.posted.isEmpty())
        assertEquals(1, scheduler.reschedules)
    }

    @Test
    fun `with notifications blocked nothing is posted`() = runTest {
        kitchen.state.value = digestKitchen()
        notifications.allowed = false

        assertEquals(DigestRunResult.BLOCKED, runner.run())

        assertTrue(notifications.posted.isEmpty())
    }

    @Test
    fun `a day gets one digest, even if the alarm goes off again`() = runTest {
        kitchen.state.value = digestKitchen()

        runner.run()
        assertEquals(DigestRunResult.ALREADY_RAN, runner.run())

        assertEquals(1, notifications.posted.size)
        assertEquals(2, scheduler.reschedules)
    }

    @Test
    fun `the next day posts again`() = runTest {
        kitchen.state.value = digestKitchen()
        store.setLastRunDate(DIGEST_TODAY.minusDays(1))

        assertEquals(DigestRunResult.POSTED, runner.run())
    }

    @Test
    fun `the debug trigger runs again on the same day`() = runTest {
        kitchen.state.value = digestKitchen()

        runner.run()
        assertEquals(DigestRunResult.POSTED, runner.run(force = true))

        assertEquals(2, notifications.posted.size)
    }

    @Test
    fun `a digest turned off posts nothing`() = runTest {
        kitchen.state.value = digestKitchen()
        settings.settings.value = Settings(digestEnabled = false)

        assertEquals(DigestRunResult.DISABLED, runner.run())

        assertTrue(notifications.posted.isEmpty())
        assertEquals(null, store.state.value.lastRunDate)
        assertEquals(1, scheduler.reschedules)
    }

    @Test
    fun `a run that times out still schedules the next digest`() = runTest {
        // The kitchen never finishes computing, so the run is cut off like a receiver timeout.
        val run = launch { runner.run() }
        runCurrent()
        assertTrue("the run is still waiting", run.isActive)
        run.cancelAndJoin()

        assertEquals(1, scheduler.reschedules)
        // Not counted as today's run, so a later alarm that day can still post it.
        assertEquals(null, store.state.value.lastRunDate)
    }
}
