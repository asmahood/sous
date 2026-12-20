package com.asmahood.sous.di

import com.asmahood.sous.ai.AiProvider
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds

/**
 * The AI providers the router chooses from. Each provider adds itself with `@Binds @IntoSet`;
 * with none bound, every AI task is unavailable and the Settings AI section stays hidden.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class AiModule {

    @Multibinds
    abstract fun aiProviders(): Set<AiProvider>
}
