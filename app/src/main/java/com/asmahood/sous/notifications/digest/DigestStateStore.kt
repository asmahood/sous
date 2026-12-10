package com.asmahood.sous.notifications.digest

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** What the digest remembers between runs; not user settings. */
data class DigestState(
    /** The notification permission prompt was answered (either way), so it isn't shown again. */
    val promptAnswered: Boolean = false,
    /** The last day the digest ran, so a day never gets two. */
    val lastRunDate: LocalDate? = null,
    /** The day the Today digest card was dismissed; it stays hidden for that day. */
    val cardDismissedDate: LocalDate? = null,
)

/** Reads and writes [DigestState]. */
interface DigestStateStore {
    val state: Flow<DigestState>

    suspend fun setPromptAnswered()

    suspend fun setLastRunDate(date: LocalDate)

    suspend fun setCardDismissedDate(date: LocalDate)
}

/**
 * [DigestStateStore] in its own Preferences file (`digest`), apart from the settings. It isn't
 * backed up: a restored install doesn't have the notification permission either, so it asks again.
 * A read error reads as the defaults.
 */
@Singleton
class DataStoreDigestStateStore @Inject constructor(
    @DigestDataStore private val dataStore: DataStore<Preferences>,
) : DigestStateStore {

    override val state: Flow<DigestState> = dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { prefs ->
            DigestState(
                promptAnswered = prefs[PROMPT_ANSWERED] ?: false,
                lastRunDate = prefs[LAST_RUN_DATE]?.toDateOrNull(),
                cardDismissedDate = prefs[CARD_DISMISSED_DATE]?.toDateOrNull(),
            )
        }
        .distinctUntilChanged()

    override suspend fun setPromptAnswered() {
        dataStore.edit { it[PROMPT_ANSWERED] = true }
    }

    override suspend fun setLastRunDate(date: LocalDate) {
        dataStore.edit { it[LAST_RUN_DATE] = date.toString() }
    }

    override suspend fun setCardDismissedDate(date: LocalDate) {
        dataStore.edit { it[CARD_DISMISSED_DATE] = date.toString() }
    }

    private companion object {
        val PROMPT_ANSWERED = booleanPreferencesKey("prompt_answered")
        val LAST_RUN_DATE = stringPreferencesKey("last_run_date")
        val CARD_DISMISSED_DATE = stringPreferencesKey("card_dismissed_date")

        fun String.toDateOrNull(): LocalDate? = runCatching { LocalDate.parse(this) }.getOrNull()
    }
}

/** The digest's own DataStore, apart from the settings one. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class DigestDataStore

@Module
@InstallIn(SingletonComponent::class)
abstract class DigestModule {

    @Binds
    abstract fun bindDigestScheduler(impl: AlarmDigestScheduler): DigestScheduler

    @Binds
    abstract fun bindDigestStateStore(impl: DataStoreDigestStateStore): DigestStateStore

    @Binds
    abstract fun bindDigestNotifications(impl: SystemDigestNotifications): DigestNotifications

    companion object {
        @Provides
        @Singleton
        @DigestDataStore
        fun provideDigestDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
            PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                produceFile = { context.preferencesDataStoreFile("digest") },
            )
    }
}
