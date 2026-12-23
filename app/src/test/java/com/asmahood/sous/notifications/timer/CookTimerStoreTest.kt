package com.asmahood.sous.notifications.timer

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.asmahood.sous.testing.SousTestRunner
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** The cook timers' own store: ids, order, removal and a damaged file. */
@RunWith(SousTestRunner::class)
class CookTimerStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val file get() = folder.root.resolve("cook_timers.preferences_pb")
    private val t0: Instant = Instant.parse("2026-12-12T18:00:00Z")

    @Test
    fun `timers get increasing ids and list soonest first`() = runTest {
        val store = testCookTimerStore(backgroundScope, file)

        val pasta = store.add("Pasta", 600, t0.plusSeconds(600))
        val sauce = store.add("Sauce", 120, t0.plusSeconds(120))

        assertTrue(sauce.id > pasta.id)
        assertEquals(listOf(sauce, pasta), store.timers.first())
        assertEquals(CookTimer(pasta.id, "Pasta", t0.plusSeconds(600), 600), pasta)
    }

    @Test
    fun `the end is kept to the millisecond, so the added timer equals the stored one`() = runTest {
        val store = testCookTimerStore(backgroundScope, file)

        val added = store.add("Pasta", 600, t0.plusNanos(1_234_567))

        assertEquals(t0.plusMillis(1), added.endsAt)
        assertEquals(listOf(added), store.all())
    }

    @Test
    fun `removing returns the timer once and ids are not reused`() = runTest {
        val store = testCookTimerStore(backgroundScope, file)
        val first = store.add("Rice", 900, t0.plusSeconds(900))

        assertEquals(first, store.remove(first.id))
        assertNull(store.remove(first.id))
        assertTrue(store.all().isEmpty())

        val second = store.add("Rice", 900, t0.plusSeconds(900))
        assertTrue(second.id > first.id)
    }

    @Test
    fun `an unreadable timers value reads as no timers, and adding still works`() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { file })
        dataStore.edit { it[stringPreferencesKey("timers")] = "not json" }
        val store = DataStoreCookTimerStore(dataStore)

        assertTrue(store.all().isEmpty())
        val added = store.add("Eggs", 420, t0.plusSeconds(420))
        assertEquals(listOf(added), store.all())
    }

    @Test
    fun `a timer's cook-mode target is stored with it`() = runTest {
        val store = testCookTimerStore(backgroundScope, file)
        val target = CookTimerTarget(
            recipeId = 3,
            portions = 4,
            substitutes = listOf(9L),
            seasoningId = 5,
            sideRecipeIds = listOf(6L, 7L),
            sideSeasoningIds = listOf(8L, 0L),
            eatAt = 1_766_430_000_000,
        )

        val added = store.add("Rice · 20 minutes", 1200, t0.plusSeconds(1200), target)

        assertEquals(target, added.target)
        assertEquals(listOf(added), store.all())
    }

    @Test
    fun `a target stored before sides had their own seasonings reads back without them`() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { file })
        val endsAt = t0.plusSeconds(600).toEpochMilli()
        val stored = """[{"id":4,"label":"Rice","endsAtMillis":$endsAt,"seconds":600,"target":{"recipeId":3,"sideRecipeIds":[6]}}]"""
        dataStore.edit { it[stringPreferencesKey("timers")] = stored }
        val store = DataStoreCookTimerStore(dataStore)

        assertEquals(CookTimerTarget(recipeId = 3, sideRecipeIds = listOf(6L)), store.all().single().target)
    }

    @Test
    fun `a timer stored before targets reads back without one`() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { file })
        val endsAt = t0.plusSeconds(600).toEpochMilli()
        dataStore.edit { it[stringPreferencesKey("timers")] = """[{"id":4,"label":"Pasta","endsAtMillis":$endsAt,"seconds":600}]""" }
        val store = DataStoreCookTimerStore(dataStore)

        assertEquals(listOf(CookTimer(4, "Pasta", t0.plusSeconds(600), 600, target = null)), store.all())
    }

    @Test
    fun `the exact-alarm prompt is remembered once answered`() = runTest {
        val store = testCookTimerStore(backgroundScope, file)
        assertFalse(store.exactPromptAnswered.first())

        store.setExactPromptAnswered()

        assertTrue(store.exactPromptAnswered.first())
    }
}
