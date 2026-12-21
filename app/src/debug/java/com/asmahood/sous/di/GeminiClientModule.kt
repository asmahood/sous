package com.asmahood.sous.di

import com.asmahood.sous.ai.gemini.DelayingGeminiClient
import com.asmahood.sous.ai.gemini.GeminiClient
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Debug builds: Gemini through Firebase AI Logic, behind [DelayingGeminiClient]'s delay hook. */
@Module
@InstallIn(SingletonComponent::class)
abstract class GeminiClientModule {

    @Binds
    abstract fun geminiClient(client: DelayingGeminiClient): GeminiClient
}
