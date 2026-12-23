package com.asmahood.sous.notifications.timer

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A running cook timer (#47 AC4): [label] ends at [endsAt], [seconds] after it was started. [id] is
 * unique among stored timers; it is the timer's alarm request code and notification id. [target] is
 * the cook mode it was started from, which its notifications open; null opens the app as it was.
 */
data class CookTimer(
    val id: Int,
    val label: String,
    val endsAt: Instant,
    val seconds: Long,
    val target: CookTimerTarget? = null,
)

/**
 * The cook mode a timer was started from: a recipe ([recipeId], at [portions] with [substitutes],
 * [seasoningId], [sideRecipeIds] and [sideSeasoningIds]) or a planned meal ([mealId]), as cook
 * mode's route has them, with its eat time [eatAt] (epoch milliseconds; #394) when one was chosen.
 */
@Serializable
data class CookTimerTarget(
    val recipeId: Long? = null,
    val mealId: Long? = null,
    val portions: Int? = null,
    val substitutes: List<Long>? = null,
    val seasoningId: Long? = null,
    val sideRecipeIds: List<Long> = emptyList(),
    val sideSeasoningIds: List<Long> = emptyList(),
    val eatAt: Long? = null,
)

/** The running cook timers; a timer is removed when it is done or cancelled. */
interface CookTimerStore {

    /** The stored timers, soonest to end first. */
    val timers: Flow<List<CookTimer>>

    /** Stores a new timer with the next id; [endsAt] is kept to the millisecond. */
    suspend fun add(label: String, seconds: Long, endsAt: Instant, target: CookTimerTarget? = null): CookTimer

    /** Removes the timer [id] and returns it, or null if it wasn't stored. */
    suspend fun remove(id: Int): CookTimer?

    /** The stored timers now. */
    suspend fun all(): List<CookTimer> = timers.first()

    /** True once the "let timers go off on time" prompt was answered, either way; it's asked once. */
    val exactPromptAnswered: Flow<Boolean>

    /** Remembers that the exact-alarm prompt was answered. */
    suspend fun setExactPromptAnswered()
}

/**
 * [CookTimerStore] in its own Preferences file (`cook_timers`), as a JSON list. It isn't backed up
 * (the backup rules only include the settings): a timer is no use on another phone. A read or parse
 * error reads as no timers.
 */
@Singleton
class DataStoreCookTimerStore @Inject constructor(
    @CookTimerDataStore private val dataStore: DataStore<Preferences>,
) : CookTimerStore {

    override val timers: Flow<List<CookTimer>> = dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { prefs -> prefs.timers().map { it.toTimer() }.sortedWith(compareBy({ it.endsAt }, { it.id })) }
        .distinctUntilChanged()

    override val exactPromptAnswered: Flow<Boolean> = dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { it[EXACT_PROMPT_ANSWERED] == true }
        .distinctUntilChanged()

    override suspend fun setExactPromptAnswered() {
        dataStore.edit { it[EXACT_PROMPT_ANSWERED] = true }
    }

    override suspend fun add(label: String, seconds: Long, endsAt: Instant, target: CookTimerTarget?): CookTimer {
        lateinit var added: CookTimer
        dataStore.edit { prefs ->
            val stored = prefs.timers()
            // Ids only go up, and past any stored one, so a stored id is never reused.
            val id = maxOf(prefs[NEXT_ID] ?: 1, (stored.maxOfOrNull { it.id } ?: 0) + 1)
            // Stored to the millisecond, so the returned timer equals the one read back.
            added = CookTimer(id, label, endsAt.truncatedTo(ChronoUnit.MILLIS), seconds, target)
            prefs[TIMERS] = json.encodeToString(stored + StoredTimer.of(added))
            prefs[NEXT_ID] = if (id == Int.MAX_VALUE) 1 else id + 1
        }
        return added
    }

    override suspend fun remove(id: Int): CookTimer? {
        var removed: CookTimer? = null
        dataStore.edit { prefs ->
            val stored = prefs.timers()
            val match = stored.firstOrNull { it.id == id } ?: return@edit
            removed = match.toTimer()
            prefs[TIMERS] = json.encodeToString(stored - match)
        }
        return removed
    }

    /** How a timer is written: the end as epoch millis. One stored before targets reads back with none. */
    @Serializable
    private data class StoredTimer(
        val id: Int,
        val label: String,
        val endsAtMillis: Long,
        val seconds: Long,
        val target: CookTimerTarget? = null,
    ) {
        fun toTimer() = CookTimer(id, label, Instant.ofEpochMilli(endsAtMillis), seconds, target)

        companion object {
            fun of(timer: CookTimer) = StoredTimer(timer.id, timer.label, timer.endsAt.toEpochMilli(), timer.seconds, timer.target)
        }
    }

    private companion object {
        val TIMERS = stringPreferencesKey("timers")
        val NEXT_ID = intPreferencesKey("next_id")
        val EXACT_PROMPT_ANSWERED = booleanPreferencesKey("exact_prompt_answered")
        val json = Json { ignoreUnknownKeys = true }

        fun Preferences.timers(): List<StoredTimer> =
            this[TIMERS]?.let { runCatching { json.decodeFromString<List<StoredTimer>>(it) }.getOrNull() }.orEmpty()
    }
}

/** The cook timers' own DataStore, apart from the settings one. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class CookTimerDataStore

@Module
@InstallIn(SingletonComponent::class)
abstract class CookTimerModule {

    @Binds
    abstract fun bindCookTimerStore(impl: DataStoreCookTimerStore): CookTimerStore

    @Binds
    abstract fun bindCookTimerScheduler(impl: AlarmCookTimerScheduler): CookTimerScheduler

    @Binds
    abstract fun bindCookTimerNotifications(impl: SystemCookTimerNotifications): CookTimerNotifications

    companion object {
        @Provides
        @Singleton
        @CookTimerDataStore
        fun provideCookTimerDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
            PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                produceFile = { context.preferencesDataStoreFile(FILE_NAME) },
            )

        /** The Preferences file's name; the backup rules leave it out. */
        const val FILE_NAME = "cook_timers"
    }
}
