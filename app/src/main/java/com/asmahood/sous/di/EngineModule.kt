package com.asmahood.sous.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

/**
 * Provides inputs for the pure `:engine` functions. The [Clock] is the app's only
 * source of "now" and always reports the current device zone; tests replace this
 * module to pin time.
 */
@Module
@InstallIn(SingletonComponent::class)
object EngineModule {

    @Provides
    @Singleton
    fun provideClock(): Clock = DeviceClock
}
