package com.asmahood.sous.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.cash.turbine.test
import com.asmahood.sous.engine.model.Nutrient
import java.io.File
import java.io.IOException
import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfflineSettingsRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var file: File

    private fun TestScope.newDataStore(scope: CoroutineScope = backgroundScope): DataStore<Preferences> {
        if (!::file.isInitialized) file = File(tmp.root, "settings.preferences_pb")
        return PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
    }

    private fun TestScope.newRepository() = OfflineSettingsRepository(newDataStore())

    @Test
    fun `empty store returns every default`() = runTest {
        val settings = newRepository().settings.first()

        assertEquals(Settings(), settings)
        assertEquals(2, settings.dinnerPortions)
        assertEquals(1, settings.lunchPortions)
        assertEquals(LocalTime.of(18, 0), settings.dinnerTime)
        assertEquals(true, settings.digestEnabled)
        assertEquals(LocalTime.of(17, 0), settings.digestTime)
        assertEquals(false, settings.digestExactTiming)
        assertEquals(false, settings.weeklyNudgeEnabled)
        assertEquals(DayOfWeek.SUNDAY, settings.weeklyNudgeDay)
        assertEquals(LocalTime.of(10, 0), settings.weeklyNudgeTime)
        assertEquals(2, settings.useSoonWindowDays)
        assertEquals(2, settings.maxLeftoverDays)
        assertEquals(45, settings.maxCookMinutesWeeknight)
        assertNull(settings.maxCookMinutesWeekend)
        assertEquals(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), settings.weekendDays)
        assertEquals(emptySet<Nutrient>(), settings.favourNutrients)
        assertEquals(emptySet<Nutrient>(), settings.goEasyNutrients)
        assertEquals(20, settings.proteinThresholdGrams)
        assertEquals(false, settings.setupCompleted)
        assertEquals(emptySet<DayOfWeek>(), settings.rememberedCookNights)
        assertEquals(0, settings.appliedSeedVersion)
    }

    @Test
    fun `setters update every setting`() = runTest {
        val repository = newRepository()

        repository.setAll()

        assertEquals(CHANGED, repository.settings.first())
    }

    @Test
    fun `settings persist across store instances`() = runTest {
        val firstJob = Job()
        OfflineSettingsRepository(newDataStore(CoroutineScope(coroutineContext + firstJob))).setAll()
        // DataStore allows one active instance per file, so close the first.
        firstJob.cancelAndJoin()

        assertEquals(CHANGED, OfflineSettingsRepository(newDataStore()).settings.first())
    }

    @Test
    fun `cook-time limits can be cleared and restored`() = runTest {
        val repository = newRepository()

        repository.setMaxCookMinutesWeeknight(null)
        repository.setMaxCookMinutesWeekend(90)
        repository.settings.first().let {
            assertNull(it.maxCookMinutesWeeknight)
            assertEquals(90, it.maxCookMinutesWeekend)
        }

        repository.setMaxCookMinutesWeeknight(30)
        repository.setMaxCookMinutesWeekend(null)
        repository.settings.first().let {
            assertEquals(30, it.maxCookMinutesWeeknight)
            assertNull(it.maxCookMinutesWeekend)
        }
    }

    @Test
    fun `day sets can be emptied`() = runTest {
        val repository = newRepository()

        repository.setWeekendDays(emptySet())

        assertEquals(emptySet<DayOfWeek>(), repository.settings.first().weekendDays)
    }

    @Test
    fun `flow emits when a setting changes`() = runTest {
        val repository = newRepository()

        repository.settings.test {
            assertEquals(Settings(), awaitItem())
            repository.setLunchPortions(3)
            assertEquals(Settings(lunchPortions = 3), awaitItem())
        }
    }

    @Test
    fun `flow keeps collecting after a read error and delivers later changes`() = runTest {
        val store = newDataStore()
        store.edit { it[intPreferencesKey("dinner_portions")] = 4 }
        val repository = OfflineSettingsRepository(FlakyDataStore(store, IOException("read failed")))

        repository.settings.test {
            // Defaults while the error lasts, since nothing has been read yet.
            assertEquals(Settings(), awaitItem())
            // The retry reads the store.
            assertEquals(Settings(dinnerPortions = 4), awaitItem())
            // A change made after the error reaches the same collector.
            repository.setLunchPortions(3)
            assertEquals(Settings(dinnerPortions = 4, lunchPortions = 3), awaitItem())
        }
    }

    @Test
    fun `read error after a good value keeps that value instead of defaults`() = runTest {
        val store = newDataStore()
        store.edit { it[intPreferencesKey("dinner_portions")] = 4 }
        val repository = OfflineSettingsRepository(
            FlakyDataStore(store, IOException("read failed"), emitBeforeFailing = true),
        )

        repository.settings.test {
            assertEquals(Settings(dinnerPortions = 4), awaitItem())
            // The error and the retry go by without a defaults emission.
            testScheduler.advanceUntilIdle()
            expectNoEvents()

            repository.setLunchPortions(3)
            assertEquals(Settings(dinnerPortions = 4, lunchPortions = 3), awaitItem())
        }
    }

    @Test
    fun `non-IO read errors still propagate`() = runTest {
        val repository = OfflineSettingsRepository(
            FlakyDataStore(newDataStore(), IllegalStateException("bug")),
        )

        repository.settings.test {
            assertTrue(awaitError() is IllegalStateException)
        }
    }

    @Test
    fun `read retry delay doubles up to a cap without overflowing`() {
        assertEquals(1.seconds, readRetryDelay(0))
        assertEquals(2.seconds, readRetryDelay(1))
        assertEquals(32.seconds, readRetryDelay(5))
        assertEquals(60.seconds, readRetryDelay(6))
        assertEquals(60.seconds, readRetryDelay(63))
        assertEquals(60.seconds, readRetryDelay(Long.MAX_VALUE))
    }

    @Test
    fun `undecodable stored values fall back to defaults`() = runTest {
        val dataStore = newDataStore()
        dataStore.edit {
            it[intPreferencesKey("dinner_time_minute_of_day")] = 24 * 60
            it[stringPreferencesKey("weekly_nudge_day")] = "FUNDAY"
            it[stringSetPreferencesKey("weekend_days")] = setOf("FRIDAY", "FUNDAY")
            it[stringSetPreferencesKey("favour_nutrients")] = setOf("IRON", "SODIUM", "VITAMIN_Z")
        }

        val settings = OfflineSettingsRepository(dataStore).settings.first()

        assertEquals(LocalTime.of(18, 0), settings.dinnerTime)
        assertEquals(DayOfWeek.SUNDAY, settings.weeklyNudgeDay)
        assertEquals(setOf(DayOfWeek.FRIDAY), settings.weekendDays)
        assertEquals(setOf(Nutrient.IRON), settings.favourNutrients)
    }

    @Test
    fun `setters reject out-of-range values`() = runTest {
        val repository = newRepository()
        val rejected: List<suspend () -> Unit> = listOf(
            { repository.setDinnerPortions(0) },
            { repository.setLunchPortions(0) },
            { repository.setUseSoonWindowDays(-1) },
            { repository.setMaxLeftoverDays(-1) },
            { repository.setMaxCookMinutesWeeknight(0) },
            { repository.setMaxCookMinutesWeekend(-5) },
            { repository.setFavourNutrients(setOf(Nutrient.FIBRE, Nutrient.SODIUM)) },
            { repository.setGoEasyNutrients(setOf(Nutrient.PROTEIN)) },
            { repository.setProteinThresholdGrams(0) },
            { repository.setAppliedSeedVersion(-1) },
        )

        rejected.forEachIndexed { index, setter ->
            val error = runCatching { setter() }.exceptionOrNull()
            assertTrue("setter $index should reject", error is IllegalArgumentException)
        }
        assertEquals(Settings(), repository.settings.first())
    }

    private suspend fun SettingsRepository.setAll() {
        setDinnerPortions(CHANGED.dinnerPortions)
        setLunchPortions(CHANGED.lunchPortions)
        setDinnerTime(CHANGED.dinnerTime)
        setDigestEnabled(CHANGED.digestEnabled)
        setDigestTime(CHANGED.digestTime)
        setDigestExactTiming(CHANGED.digestExactTiming)
        setWeeklyNudgeEnabled(CHANGED.weeklyNudgeEnabled)
        setWeeklyNudgeDay(CHANGED.weeklyNudgeDay)
        setWeeklyNudgeTime(CHANGED.weeklyNudgeTime)
        setUseSoonWindowDays(CHANGED.useSoonWindowDays)
        setMaxLeftoverDays(CHANGED.maxLeftoverDays)
        setMaxCookMinutesWeeknight(CHANGED.maxCookMinutesWeeknight)
        setMaxCookMinutesWeekend(CHANGED.maxCookMinutesWeekend)
        setWeekendDays(CHANGED.weekendDays)
        setFavourNutrients(CHANGED.favourNutrients)
        setGoEasyNutrients(CHANGED.goEasyNutrients)
        setProteinThresholdGrams(CHANGED.proteinThresholdGrams)
        setSetupCompleted(CHANGED.setupCompleted)
        setRememberedCookNights(CHANGED.rememberedCookNights)
        setAppliedSeedVersion(CHANGED.appliedSeedVersion)
    }

    /**
     * Wraps [delegate] so the first subscription to [data] throws [error], after
     * emitting the stored value first when [emitBeforeFailing]. Later
     * subscriptions read [delegate] normally.
     */
    private class FlakyDataStore(
        private val delegate: DataStore<Preferences>,
        private val error: Throwable,
        private val emitBeforeFailing: Boolean = false,
    ) : DataStore<Preferences> {
        private var failed = false

        override val data: Flow<Preferences> = flow {
            if (failed) {
                emitAll(delegate.data)
            } else {
                failed = true
                if (emitBeforeFailing) emit(delegate.data.first())
                throw error
            }
        }

        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences,
        ): Preferences = delegate.updateData(transform)
    }

    private companion object {
        /** A value different from the default for every field. */
        val CHANGED = Settings(
            dinnerPortions = 4,
            lunchPortions = 2,
            dinnerTime = LocalTime.of(19, 30),
            digestEnabled = false,
            digestTime = LocalTime.of(16, 15),
            digestExactTiming = true,
            weeklyNudgeEnabled = true,
            weeklyNudgeDay = DayOfWeek.SATURDAY,
            weeklyNudgeTime = LocalTime.of(9, 5),
            useSoonWindowDays = 3,
            maxLeftoverDays = 4,
            maxCookMinutesWeeknight = 30,
            maxCookMinutesWeekend = 120,
            weekendDays = setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY),
            favourNutrients = setOf(Nutrient.FIBRE, Nutrient.PROTEIN),
            goEasyNutrients = setOf(Nutrient.SODIUM),
            proteinThresholdGrams = 25,
            setupCompleted = true,
            rememberedCookNights = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
            appliedSeedVersion = 7,
        )
    }
}
