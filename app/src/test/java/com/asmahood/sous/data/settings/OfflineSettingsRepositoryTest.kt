package com.asmahood.sous.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.cash.turbine.test
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.testing.SousJUnitRunner
import java.io.File
import java.io.IOException
import java.time.DayOfWeek
import java.time.LocalTime
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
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
        assertEquals(emptyList<Long>(), settings.groceryCategoryOrder)
        assertEquals(true, settings.aiEnabled)
        assertNull(settings.chatGptModel)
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
        val repository = OfflineSettingsRepository(
            FlakyDataStore(store, Failure(IOException("read failed"))),
        )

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
            FlakyDataStore(store, Failure(IOException("read failed"), emitBeforeFailing = true)),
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
    fun `backoff starts again at the first delay after a good read`() = runTest {
        // In memory, so every read runs on the test scheduler and virtual time is exact.
        val store = FlakyDataStore(
            InMemoryDataStore(),
            Failure(IOException("first outage")),
            Failure(IOException("second outage"), emitBeforeFailing = true),
            now = { testScheduler.currentTime },
        )

        // Collected outside Turbine, on the test scheduler, so the retry delays run
        // in virtual time and advanceUntilIdle covers them.
        val collector = launch { OfflineSettingsRepository(store).settings.collect {} }
        advanceUntilIdle()
        collector.cancel()

        // Initial read, the retry that recovers, then the retry after the second outage.
        assertEquals(3, store.subscribedAt.size)
        val (initialRead, firstRetry, secondRetry) = store.subscribedAt
        assertEquals(readRetryDelay(0).inWholeMilliseconds, firstRetry - initialRead)
        // The good read in between resets the backoff: 1 s again, not 2 s.
        assertEquals(readRetryDelay(0).inWholeMilliseconds, secondRetry - firstRetry)
    }

    @Test
    fun `non-IO read errors still propagate`() = runTest {
        val repository = OfflineSettingsRepository(
            FlakyDataStore(newDataStore(), Failure(IllegalStateException("bug"))),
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
            it[stringPreferencesKey("grocery_category_order")] = "4, x,2,,4,9"
        }

        val settings = OfflineSettingsRepository(dataStore).settings.first()

        assertEquals(LocalTime.of(18, 0), settings.dinnerTime)
        assertEquals(DayOfWeek.SUNDAY, settings.weeklyNudgeDay)
        assertEquals(setOf(DayOfWeek.FRIDAY), settings.weekendDays)
        assertEquals(setOf(Nutrient.IRON), settings.favourNutrients)
        assertEquals(listOf(4L, 2L, 9L), settings.groceryCategoryOrder)
    }

    @Test
    fun `the grocery category order keeps its order, drops repeats and resets when empty`() = runTest {
        val repository = newRepository()

        repository.setGroceryCategoryOrder(listOf(5, 2, 5, 7))
        assertEquals(listOf(5L, 2L, 7L), repository.settings.first().groceryCategoryOrder)

        repository.setGroceryCategoryOrder(emptyList())
        assertEquals(emptyList<Long>(), repository.settings.first().groceryCategoryOrder)
    }

    @Test
    fun `the ChatGPT model is saved by slug and null goes back to Automatic`() = runTest {
        val repository = newRepository()

        repository.setChatGptModel("gpt-top")
        assertEquals("gpt-top", repository.settings.first().chatGptModel)

        repository.setChatGptModel(null)
        assertNull(repository.settings.first().chatGptModel)

        repository.setChatGptModel("  ")
        assertNull(repository.settings.first().chatGptModel)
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
        setGroceryCategoryOrder(CHANGED.groceryCategoryOrder)
        setAiEnabled(CHANGED.aiEnabled)
        setChatGptModel(CHANGED.chatGptModel)
    }

    /** One failing subscription to [FlakyDataStore.data]. */
    private class Failure(val error: Throwable, val emitBeforeFailing: Boolean = false)

    /**
     * Wraps [delegate] so each subscription to [data] uses up the next of
     * [failures]: it throws that error, after emitting the stored value first when
     * the failure says so. Once they're used up, subscriptions read [delegate]
     * normally. [subscribedAt] records [now] at each subscription.
     */
    private class FlakyDataStore(
        private val delegate: DataStore<Preferences>,
        vararg failures: Failure,
        private val now: () -> Long = { 0L },
    ) : DataStore<Preferences> {
        private val pending = ArrayDeque(failures.toList())
        val subscribedAt = mutableListOf<Long>()

        override val data: Flow<Preferences> = flow {
            subscribedAt += now()
            val failure = pending.removeFirstOrNull()
            if (failure == null) {
                emitAll(delegate.data)
            } else {
                if (failure.emitBeforeFailing) emit(delegate.data.first())
                throw failure.error
            }
        }

        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences,
        ): Preferences = delegate.updateData(transform)
    }

    private class InMemoryDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())

        override val data: Flow<Preferences> = state

        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences,
        ): Preferences = transform(state.value).also { state.value = it }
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
            groceryCategoryOrder = listOf(3, 1, 2),
            aiEnabled = false,
            chatGptModel = "gpt-top",
        )
    }
}
