package com.asmahood.sous.di

import com.asmahood.sous.data.settings.OfflineSettingsRepository
import com.asmahood.sous.data.settings.SettingsRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Binds each `XRepository` interface to its `OfflineXRepository` implementation. */
@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    abstract fun bindSettingsRepository(impl: OfflineSettingsRepository): SettingsRepository
}
