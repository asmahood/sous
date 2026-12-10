package com.asmahood.sous.notifications.nudge

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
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

/** What the nudge remembers between runs: the last day it ran, so a day never gets two. */
interface NudgeStateStore {
    val lastRunDate: Flow<LocalDate?>

    suspend fun setLastRunDate(date: LocalDate)
}

/** [NudgeStateStore] in its own Preferences file (`nudge`); a read error reads as never run. */
@Singleton
class DataStoreNudgeStateStore @Inject constructor(
    @NudgeDataStore private val dataStore: DataStore<Preferences>,
) : NudgeStateStore {

    override val lastRunDate: Flow<LocalDate?> = dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { prefs -> prefs[LAST_RUN_DATE]?.let { runCatching { LocalDate.parse(it) }.getOrNull() } }
        .distinctUntilChanged()

    override suspend fun setLastRunDate(date: LocalDate) {
        dataStore.edit { it[LAST_RUN_DATE] = date.toString() }
    }

    private companion object {
        val LAST_RUN_DATE = stringPreferencesKey("last_run_date")
    }
}

/** The nudge's own DataStore, apart from the settings and digest ones. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class NudgeDataStore

@Module
@InstallIn(SingletonComponent::class)
abstract class NudgeModule {

    @Binds
    abstract fun bindNudgeScheduler(impl: AlarmNudgeScheduler): NudgeScheduler

    @Binds
    abstract fun bindNudgeStateStore(impl: DataStoreNudgeStateStore): NudgeStateStore

    @Binds
    abstract fun bindNudgeNotifications(impl: SystemNudgeNotifications): NudgeNotifications

    companion object {
        @Provides
        @Singleton
        @NudgeDataStore
        fun provideNudgeDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
            PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                produceFile = { context.preferencesDataStoreFile("nudge") },
            )
    }
}
