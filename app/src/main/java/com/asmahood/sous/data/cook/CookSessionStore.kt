package com.asmahood.sous.data.cook

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.asmahood.sous.notifications.timer.CookTimerTarget
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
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
 * A meal of several dishes being cooked (#395), kept apart from cook mode's screen so it outlives
 * it: closing cook mode keeps it and its reminders, and reopening the meal or tapping a reminder
 * restores it. Stop cooking, Done and marking the meal cooked clear it; one older than
 * [CookSessionStore.MAX_AGE] is dropped.
 *
 * The start times are planned from [eatAtMillis] at [plannedAtMillis] (not at the current time), so
 * reopening it later gives the same starts.
 */
@Serializable
data class CookSessionRecord(
    /** [CookTimerTarget.sessionKey] of [target]. */
    val key: String,
    /** The cook mode it reopens, with the seasonings chosen there. */
    val target: CookTimerTarget,
    /** When it started, in epoch milliseconds; it expires [CookSessionStore.MAX_AGE] later. */
    val startedAtMillis: Long,
    /** The eat time cook mode's route came with; a route with another one starts a new session. */
    val routeEatAt: Long?,
    /** The eat time asked for, in epoch milliseconds; changed in the Start times strip. */
    val eatAtMillis: Long,
    /**
     * The planner's "now", in epoch milliseconds: when it started, or the eat time was last
     * changed. Minutes changed in between re-plan from it, so dishes already started don't move.
     */
    val plannedAtMillis: Long = startedAtMillis,
    /** Minutes entered in the strip for this meal only, by dish (its tab's recipe id). */
    val minutes: Map<Long, Int> = emptyMap(),
    /** The reminders not yet fired, earliest first. */
    val reminders: List<CookReminder> = emptyList(),
    /** The ids of the reminders fired, whose notifications may still be showing. */
    val shown: List<Int> = emptyList(),
    /** The dish (tab recipe id) a reminder's tap asked cook mode to show; cook mode consumes it. */
    val openTab: Long? = null,
    /**
     * The AI cooking plan the strip shows in place of the simple start times (#396), with its
     * reminders; null for the simple ones. It goes with the session.
     */
    val aiPlan: CookAiPlan? = null,
) {
    val startedAt: Instant get() = Instant.ofEpochMilli(startedAtMillis)
    val plannedAt: Instant get() = Instant.ofEpochMilli(plannedAtMillis)
    val eatAt: Instant get() = Instant.ofEpochMilli(eatAtMillis)
}

/**
 * An AI cooking plan (#396): [lines] earliest first, each [CookAiPlanLine.minutesBefore] the
 * session's eat time. Like the simple start times, it is timed from the eat time as planned at
 * [plannedAtMillis] (when it was made, or the eat time last changed): when its first line falls
 * before then, the whole plan moves later.
 */
@Serializable
data class CookAiPlan(
    val plannedAtMillis: Long,
    val lines: List<CookAiPlanLine>,
) {
    val plannedAt: Instant get() = Instant.ofEpochMilli(plannedAtMillis)
}

/** A line of a [CookAiPlan]: [text], [minutesBefore] the eat time, about dish [recipeId] (a tab's) or none. */
@Serializable
data class CookAiPlanLine(
    val minutesBefore: Int,
    val text: String,
    val recipeId: Long? = null,
)

/**
 * A reminder of a cook session (#395): at [atMillis], "Time to start [dishes]", or [text] when set
 * (an AI plan's line, #396). Tapping it opens the session's cook mode on [recipeId]'s tab, if any.
 * [id] is unique among stored reminders; it is the alarm's request code and the notification's id.
 */
@Serializable
data class CookReminder(
    val id: Int,
    val atMillis: Long,
    val recipeId: Long? = null,
    val dishes: List<String> = emptyList(),
    val text: String? = null,
) {
    val at: Instant get() = Instant.ofEpochMilli(atMillis)
}

/** The cook sessions in progress, by [CookSessionRecord.key]. */
interface CookSessionStore {

    /** The session [key], or null when there is none or it is older than [MAX_AGE]. */
    fun session(key: String): Flow<CookSessionRecord?>

    /**
     * Replaces the session [key] with what [transform] makes of it (null when there is none, or it
     * expired); a null result removes it. Expired sessions are pruned at the same time. Returns
     * the new session.
     */
    suspend fun update(key: String, transform: (CookSessionRecord?) -> CookSessionRecord?): CookSessionRecord?

    /** Removes the session [key] and returns it, expired or not; null if it wasn't stored. */
    suspend fun remove(key: String): CookSessionRecord?

    /** Every stored session, expired ones included, so their alarms can be cancelled. */
    suspend fun all(): List<CookSessionRecord>

    /** [count] reminder ids not used by any stored reminder. */
    suspend fun nextReminderIds(count: Int): List<Int>

    companion object {
        /** A session older than this is dropped. */
        val MAX_AGE: Duration = Duration.ofHours(12)

        fun isExpired(session: CookSessionRecord, now: Instant): Boolean = session.startedAt.plus(MAX_AGE) <= now
    }
}

/**
 * Where a cook mode's session is kept (#395): a planned meal by its id, else by its main and
 * sides. Portions, seasonings and the eat time aren't part of it.
 */
fun CookTimerTarget.sessionKey(): String = when {
    mealId != null -> "meal:$mealId"
    else -> "cook:$recipeId:${sideRecipeIds.distinct().sorted().joinToString(",")}"
}

/**
 * [CookSessionStore] in its own Preferences file (`cook_sessions`), as a JSON list. It isn't backed
 * up: a session is no use on another phone. A read or parse error reads as no sessions.
 */
@Singleton
class DataStoreCookSessionStore @Inject constructor(
    @CookSessionDataStore private val dataStore: DataStore<Preferences>,
    private val clock: Clock,
) : CookSessionStore {

    private val sessions: Flow<List<CookSessionRecord>> = dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { it.sessions() }

    override fun session(key: String): Flow<CookSessionRecord?> = sessions
        .map { all -> all.firstOrNull { it.key == key }?.takeUnless { CookSessionStore.isExpired(it, clock.instant()) } }
        .distinctUntilChanged()

    override suspend fun update(key: String, transform: (CookSessionRecord?) -> CookSessionRecord?): CookSessionRecord? {
        var result: CookSessionRecord? = null
        dataStore.edit { prefs ->
            val now = clock.instant()
            val live = prefs.sessions().filterNot { CookSessionStore.isExpired(it, now) }
            result = transform(live.firstOrNull { it.key == key })?.copy(key = key)
            prefs[SESSIONS] = json.encodeToString(live.filter { it.key != key } + listOfNotNull(result))
        }
        return result
    }

    override suspend fun remove(key: String): CookSessionRecord? {
        var removed: CookSessionRecord? = null
        dataStore.edit { prefs ->
            val stored = prefs.sessions()
            removed = stored.firstOrNull { it.key == key } ?: return@edit
            prefs[SESSIONS] = json.encodeToString(stored.filter { it.key != key })
        }
        return removed
    }

    override suspend fun all(): List<CookSessionRecord> = sessions.first()

    override suspend fun nextReminderIds(count: Int): List<Int> {
        val ids = mutableListOf<Int>()
        dataStore.edit { prefs ->
            val used = prefs.sessions().flatMap { s -> s.reminders.map { it.id } }.toSet()
            var next = prefs[NEXT_ID] ?: 1
            while (ids.size < count) {
                if (next !in used) ids += next
                next = if (next == Int.MAX_VALUE) 1 else next + 1
            }
            prefs[NEXT_ID] = next
        }
        return ids
    }

    private companion object {
        val SESSIONS = stringPreferencesKey("sessions")
        val NEXT_ID = intPreferencesKey("next_reminder_id")
        val json = Json { ignoreUnknownKeys = true }

        fun Preferences.sessions(): List<CookSessionRecord> =
            this[SESSIONS]?.let { runCatching { json.decodeFromString<List<CookSessionRecord>>(it) }.getOrNull() }.orEmpty()
    }
}

/** The cook sessions' own DataStore, apart from the settings one. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class CookSessionDataStore

@Module
@InstallIn(SingletonComponent::class)
abstract class CookSessionModule {

    @Binds
    abstract fun bindCookSessionStore(impl: DataStoreCookSessionStore): CookSessionStore

    companion object {
        @Provides
        @Singleton
        @CookSessionDataStore
        fun provideCookSessionDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
            PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                produceFile = { context.preferencesDataStoreFile(FILE_NAME) },
            )

        /** The Preferences file's name; the backup rules leave it out. */
        const val FILE_NAME = "cook_sessions"
    }
}
