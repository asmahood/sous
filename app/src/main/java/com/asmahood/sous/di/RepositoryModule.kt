package com.asmahood.sous.di

import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Binds each `XRepository` interface to its `OfflineXRepository` implementation. */
@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule
