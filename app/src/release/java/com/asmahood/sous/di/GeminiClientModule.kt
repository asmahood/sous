package com.asmahood.sous.di

import com.asmahood.sous.ai.gemini.FirebaseGeminiClient
import com.asmahood.sous.ai.gemini.GeminiClient
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Release builds: Gemini through Firebase AI Logic, as it is. */
@Module
@InstallIn(SingletonComponent::class)
abstract class GeminiClientModule {

    @Binds
    abstract fun geminiClient(client: FirebaseGeminiClient): GeminiClient
}
