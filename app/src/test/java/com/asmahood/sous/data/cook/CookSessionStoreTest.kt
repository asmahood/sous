package com.asmahood.sous.data.cook

import com.asmahood.sous.data.kitchen.MutableClock
import com.asmahood.sous.notifications.reminder.testCookSessionStore
import com.asmahood.sous.notifications.timer.CookTimerTarget
import com.asmahood.sous.testing.SousTestRunner
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** The cook sessions (#395): kept by meal, read back whole, dropped after 12 hours. */
@RunWith(SousTestRunner::class)
class CookSessionStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val t0: Instant = Instant.parse("2026-12-22T17:00:00Z")
    private val clock = MutableClock(t0)

    /** As the store reads its JSON. */
    private val lenient = Json { ignoreUnknownKeys = true }
    private val file get() = folder.root.resolve("cook_sessions.preferences_pb")

    private fun TestScope.store() = testCookSessionStore(backgroundScope, file, clock)

    private fun session(key: String, target: CookTimerTarget = CookTimerTarget(mealId = 7), startedAt: Instant = t0) = CookSessionRecord(
        key = key,
        target = target,
        startedAtMillis = startedAt.toEpochMilli(),
        routeEatAt = null,
        eatAtMillis = startedAt.plus(Duration.ofHours(1)).toEpochMilli(),
    )

    @Test
    fun `a session reads back whole`() = runTest {
        val target = CookTimerTarget(recipeId = 3, portions = 2, seasoningId = 4, sideRecipeIds = listOf(5L), sideSeasoningIds = listOf(6L), eatAt = 99)
        val stored = session("cook:3:5", target).copy(
            minutes = mapOf(5L to 25),
            reminders = listOf(CookReminder(1, t0.plusSeconds(600).toEpochMilli(), 5, listOf("Rice"))),
            shown = listOf(9),
            openTab = 5,
            aiPlan = CookAiPlan(t0.toEpochMilli(), listOf(CookAiPlanLine(40, "Preheat the oven.", 3), CookAiPlanLine(0, "Serve."))),
        )
        val store = store()
        store.update("cook:3:5") { stored }

        assertEquals(stored, store.session("cook:3:5").first())
        assertEquals(listOf(stored), store.all())
    }

    @Test
    fun `a session stored before AI plans reads back without one`() {
        val json = """{"key":"meal:7","target":{"mealId":7},"startedAtMillis":1,"routeEatAt":null,"eatAtMillis":2}"""

        val session = lenient.decodeFromString<CookSessionRecord>(json)

        assertNull(session.aiPlan)
        assertEquals(2L, session.eatAtMillis)
    }

    @Test
    fun `update sees the current session, and null removes it`() = runTest {
        val store = store()
        store.update("meal:7") { session("meal:7") }

        store.update("meal:7") { it?.copy(minutes = it.minutes + (1L to 10)) }
        assertEquals(mapOf(1L to 10), store.session("meal:7").first()?.minutes)

        store.update("meal:7") { null }
        assertNull(store.session("meal:7").first())
    }

    @Test
    fun `sessions are kept apart by key, and remove takes only its own`() = runTest {
        val store = store()
        store.update("meal:7") { session("meal:7") }
        store.update("meal:8") { session("meal:8", CookTimerTarget(mealId = 8)) }

        assertEquals("meal:7", store.remove("meal:7")?.key)

        assertNull(store.session("meal:7").first())
        assertEquals("meal:8", store.session("meal:8").first()?.key)
        assertNull(store.remove("meal:7"))
    }

    @Test
    fun `a session 12 hours old reads as none and is pruned on the next write`() = runTest {
        val store = store()
        store.update("meal:7") { session("meal:7") }
        clock.now = t0.plus(Duration.ofHours(12)).minusMillis(1)
        assertEquals("meal:7", store.session("meal:7").first()?.key)

        clock.now = t0.plus(Duration.ofHours(12))
        assertNull(store.session("meal:7").first())
        assertEquals(1, store.all().size)

        store.update("meal:8") { session("meal:8", startedAt = clock.now) }
        assertEquals(listOf("meal:8"), store.all().map { it.key })
    }

    @Test
    fun `reminder ids are never one already stored`() = runTest {
        val store = store()
        val first = store.nextReminderIds(2)
        store.update("meal:7") { session("meal:7").copy(reminders = first.map { CookReminder(it, 0) }) }

        val next = store.nextReminderIds(3)

        assertEquals(3, next.toSet().size)
        assertTrue(next.none { it in first })
    }

    @Test
    fun `the key is the planned meal, else the main and its sides in any order`() {
        assertEquals("meal:7", CookTimerTarget(mealId = 7, portions = 3).sessionKey())
        assertEquals(
            CookTimerTarget(recipeId = 3, sideRecipeIds = listOf(6L, 5L)).sessionKey(),
            CookTimerTarget(recipeId = 3, portions = 4, seasoningId = 9, sideRecipeIds = listOf(5L, 6L), eatAt = 1).sessionKey(),
        )
        assertNotEquals(CookTimerTarget(recipeId = 3).sessionKey(), CookTimerTarget(recipeId = 3, sideRecipeIds = listOf(5L)).sessionKey())
    }
}
