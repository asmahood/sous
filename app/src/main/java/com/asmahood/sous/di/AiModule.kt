package com.asmahood.sous.di

import com.asmahood.sous.ai.AiProvider
import com.asmahood.sous.ai.nano.GeminiNanoProvider
import com.asmahood.sous.ai.nano.MlKitNanoClient
import com.asmahood.sous.ai.nano.NanoClient
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dagger.multibindings.Multibinds
import kotlin.time.TimeSource

/**
 * The AI providers the router chooses from. Each provider adds itself with `@Binds @IntoSet`;
 * with none bound, every AI task is unavailable and the Settings AI section stays hidden.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class AiModule {

    @Multibinds
    abstract fun aiProviders(): Set<AiProvider>

    /** Gemini Nano on the phone (ML Kit GenAI Prompt API). */
    @Binds
    @IntoSet
    abstract fun geminiNano(provider: GeminiNanoProvider): AiProvider

    @Binds
    abstract fun nanoClient(client: MlKitNanoClient): NanoClient

    companion object {
        /** Measures provider waits such as a quota's retry delay. */
        @Provides
        fun timeSource(): TimeSource.WithComparableMarks = TimeSource.Monotonic
    }
}
