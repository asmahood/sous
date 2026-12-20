package com.asmahood.sous.di

import android.content.Context
import com.asmahood.sous.ai.AiProvider
import com.asmahood.sous.ai.chatgpt.AndroidSignInHost
import com.asmahood.sous.ai.chatgpt.ChatGptAccount
import com.asmahood.sous.ai.chatgpt.ChatGptAuth
import com.asmahood.sous.ai.chatgpt.ChatGptHttp
import com.asmahood.sous.ai.chatgpt.ChatGptProvider
import com.asmahood.sous.ai.chatgpt.ChatGptTokenStore
import com.asmahood.sous.ai.chatgpt.ConnectivityNetworkMonitor
import com.asmahood.sous.ai.chatgpt.HttpRequest
import com.asmahood.sous.ai.chatgpt.HttpsChatGptHttp
import com.asmahood.sous.ai.chatgpt.IdTokenVerifier
import com.asmahood.sous.ai.chatgpt.KeystoreCipher
import com.asmahood.sous.ai.chatgpt.LoopbackCallbackListener
import com.asmahood.sous.ai.chatgpt.NetworkMonitor
import com.asmahood.sous.ai.chatgpt.SignInHost
import com.asmahood.sous.ai.chatgpt.Siwc
import com.asmahood.sous.ai.gemini.FirebaseGeminiClient
import com.asmahood.sous.ai.gemini.GeminiAccount
import com.asmahood.sous.ai.gemini.GeminiClient
import com.asmahood.sous.ai.gemini.GeminiProvider
import com.asmahood.sous.ai.gemini.GeminiStore
import com.asmahood.sous.ai.nano.GeminiNanoProvider
import com.asmahood.sous.ai.nano.MlKitNanoClient
import com.asmahood.sous.ai.nano.NanoClient
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dagger.multibindings.Multibinds
import java.io.File
import java.io.IOException
import java.time.Clock
import javax.inject.Singleton
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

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

    /** Gemini through Firebase AI Logic, once set up on the phone and turned on (the default cloud AI). */
    @Binds
    @IntoSet
    abstract fun gemini(provider: GeminiProvider): AiProvider

    @Binds
    abstract fun geminiAccount(provider: GeminiProvider): GeminiAccount

    @Binds
    abstract fun geminiClient(client: FirebaseGeminiClient): GeminiClient

    /** ChatGPT through the user's plan, once they sign in (optional). */
    @Binds
    @IntoSet
    abstract fun chatGpt(provider: ChatGptProvider): AiProvider

    @Binds
    abstract fun chatGptAccount(provider: ChatGptProvider): ChatGptAccount

    @Binds
    abstract fun chatGptHttp(http: HttpsChatGptHttp): ChatGptHttp

    @Binds
    abstract fun networkMonitor(monitor: ConnectivityNetworkMonitor): NetworkMonitor

    @Binds
    abstract fun signInHost(host: AndroidSignInHost): SignInHost

    companion object {
        /** Measures provider waits such as a quota's retry delay. */
        @Provides
        fun timeSource(): TimeSource.WithComparableMarks = TimeSource.Monotonic

        /**
         * Gemini's setup (Firebase values and consent), in the no-backup directory, sealed with its
         * own Android Keystore key: never backed up, exported or readable off this phone.
         */
        @Provides
        @Singleton
        fun geminiStore(@ApplicationContext context: Context): GeminiStore =
            GeminiStore(File(context.noBackupFilesDir, "gemini"), KeystoreCipher(KeystoreCipher.GEMINI_ALIAS))

        /**
         * ChatGPT's sign-in and tokens. The tokens live in the no-backup directory, sealed with an
         * Android Keystore key, so they are never backed up, exported or readable off this phone.
         */
        @Provides
        @Singleton
        fun chatGptAuth(
            @ApplicationContext context: Context,
            http: ChatGptHttp,
            host: SignInHost,
            @ApplicationScope scope: CoroutineScope,
            @IoDispatcher io: CoroutineDispatcher,
            clock: Clock,
        ): ChatGptAuth = ChatGptAuth(
            store = ChatGptTokenStore(File(context.noBackupFilesDir, "chatgpt"), KeystoreCipher()),
            http = http,
            verifier = IdTokenVerifier {
                val response = http.send(HttpRequest("GET", Siwc.JWKS))
                if (response.status != 200) throw IOException("JWKS: HTTP ${response.status}")
                response.body
            },
            host = host,
            openListener = { LoopbackCallbackListener(io) },
            scope = scope,
            io = io,
            clock = clock,
        )
    }
}
