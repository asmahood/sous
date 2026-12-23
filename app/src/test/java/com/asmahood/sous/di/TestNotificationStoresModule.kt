package com.asmahood.sous.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.asmahood.sous.data.cook.CookSessionDataStore
import com.asmahood.sous.data.cook.CookSessionModule
import com.asmahood.sous.data.cook.CookSessionStore
import com.asmahood.sous.data.cook.DataStoreCookSessionStore
import com.asmahood.sous.notifications.digest.AlarmDigestScheduler
import com.asmahood.sous.notifications.digest.DataStoreDigestStateStore
import com.asmahood.sous.notifications.digest.DigestDataStore
import com.asmahood.sous.notifications.digest.DigestModule
import com.asmahood.sous.notifications.digest.DigestNotifications
import com.asmahood.sous.notifications.digest.DigestScheduler
import com.asmahood.sous.notifications.digest.DigestStateStore
import com.asmahood.sous.notifications.digest.SystemDigestNotifications
import com.asmahood.sous.notifications.nudge.AlarmNudgeScheduler
import com.asmahood.sous.notifications.nudge.DataStoreNudgeStateStore
import com.asmahood.sous.notifications.nudge.NudgeDataStore
import com.asmahood.sous.notifications.nudge.NudgeModule
import com.asmahood.sous.notifications.nudge.NudgeNotifications
import com.asmahood.sous.notifications.nudge.NudgeScheduler
import com.asmahood.sous.notifications.nudge.NudgeStateStore
import com.asmahood.sous.notifications.nudge.SystemNudgeNotifications
import com.asmahood.sous.notifications.timer.AlarmCookTimerScheduler
import com.asmahood.sous.notifications.timer.CookTimerDataStore
import com.asmahood.sous.notifications.timer.CookTimerModule
import com.asmahood.sous.notifications.timer.CookTimerNotifications
import com.asmahood.sous.notifications.timer.CookTimerScheduler
import com.asmahood.sous.notifications.timer.CookTimerStore
import com.asmahood.sous.notifications.timer.DataStoreCookTimerStore
import com.asmahood.sous.notifications.timer.SystemCookTimerNotifications
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope

/**
 * In every Hilt test, the digest's, the nudge's, the cook timers' and the cook sessions' own stores run on the application scope, and so
 * on the test's clock like the settings store (see [TestCoroutinesModule]). The other bindings are
 * the app's, unchanged.
 */
@Module
@TestInstallIn(
    components = [SingletonComponent::class],
    replaces = [DigestModule::class, NudgeModule::class, CookTimerModule::class, CookSessionModule::class],
)
abstract class TestNotificationStoresModule {

    @Binds
    abstract fun bindDigestScheduler(impl: AlarmDigestScheduler): DigestScheduler

    @Binds
    abstract fun bindDigestStateStore(impl: DataStoreDigestStateStore): DigestStateStore

    @Binds
    abstract fun bindDigestNotifications(impl: SystemDigestNotifications): DigestNotifications

    @Binds
    abstract fun bindNudgeScheduler(impl: AlarmNudgeScheduler): NudgeScheduler

    @Binds
    abstract fun bindNudgeStateStore(impl: DataStoreNudgeStateStore): NudgeStateStore

    @Binds
    abstract fun bindNudgeNotifications(impl: SystemNudgeNotifications): NudgeNotifications

    @Binds
    abstract fun bindCookTimerStore(impl: DataStoreCookTimerStore): CookTimerStore

    @Binds
    abstract fun bindCookTimerScheduler(impl: AlarmCookTimerScheduler): CookTimerScheduler

    @Binds
    abstract fun bindCookTimerNotifications(impl: SystemCookTimerNotifications): CookTimerNotifications

    @Binds
    abstract fun bindCookSessionStore(impl: DataStoreCookSessionStore): CookSessionStore

    companion object {
        @Provides
        @Singleton
        @DigestDataStore
        fun provideDigestDataStore(
            @ApplicationContext context: Context,
            @ApplicationScope scope: CoroutineScope,
        ): DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { context.preferencesDataStoreFile("digest") },
        )

        @Provides
        @Singleton
        @NudgeDataStore
        fun provideNudgeDataStore(
            @ApplicationContext context: Context,
            @ApplicationScope scope: CoroutineScope,
        ): DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { context.preferencesDataStoreFile("nudge") },
        )

        @Provides
        @Singleton
        @CookTimerDataStore
        fun provideCookTimerDataStore(
            @ApplicationContext context: Context,
            @ApplicationScope scope: CoroutineScope,
        ): DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { context.preferencesDataStoreFile(CookTimerModule.FILE_NAME) },
        )

        @Provides
        @Singleton
        @CookSessionDataStore
        fun provideCookSessionDataStore(
            @ApplicationContext context: Context,
            @ApplicationScope scope: CoroutineScope,
        ): DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { context.preferencesDataStoreFile(CookSessionModule.FILE_NAME) },
        )
    }
}
