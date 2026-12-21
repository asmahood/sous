package com.asmahood.sous.ai.gemini

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import com.asmahood.sous.BuildConfig
import com.asmahood.sous.ai.ChatTurn
import com.asmahood.sous.ai.chatgpt.ChatGptPrompt
import com.asmahood.sous.di.IoDispatcher
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.ai.FirebaseAI
import com.google.firebase.ai.type.APINotConfiguredException
import com.google.firebase.ai.type.ContentBlockedException
import com.google.firebase.ai.type.FirebaseAIException
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.InvalidAPIKeyException
import com.google.firebase.ai.type.PromptBlockedException
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestOptions
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseStoppedException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.SerializationException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ServiceDisabledException
import com.google.firebase.ai.type.UnsupportedUserLocationException
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Gemini through Firebase AI Logic (Gemini Developer API, the no-cost tier).
 *
 * - **No bundled config:** Firebase is started here, at runtime, as a named app from the values set
 *   up on the phone. There's no google-services plugin and no default app (FirebaseInitProvider is
 *   removed from the manifest). The app's data collection is off, so requests carry no app id or
 *   version headers; firebase-ai sends no installation id and Sous adds no analytics.
 * - **App Check:** the debug provider, in every build, as a per-phone allowlist. Each install
 *   generates its own secret; App Check gives tokens only to secrets registered in the Firebase
 *   console, so someone else with the public APK can't use the project. Requests use limited-use
 *   tokens.
 * - **Requests:** the [GeminiModel] the provider picks, with a JSON response schema per [GeminiShape]; page photos go as inline
 *   JPEG; a chat's earlier turns go first, as user and model turns. Nothing but the task, the
 *   error class and its kind is logged.
 */
@Singleton
class FirebaseGeminiClient @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) : GeminiClient {

    private var app: FirebaseApp? = null
    private var appConfig: GeminiConfig? = null

    override suspend fun generate(config: GeminiConfig, model: GeminiModel, prompt: ChatGptPrompt, shape: GeminiShape): String = withContext(io) {
        val app = app(config)
        if (BuildConfig.DEBUG) logTokenExchange(app)
        val generative = FirebaseAI.getInstance(app, GenerativeBackend.googleAI(), useLimitedUseAppCheckTokens = true)
            .generativeModel(
                modelName = model.id,
                generationConfig = generationConfig {
                    responseMimeType = "application/json"
                    responseSchema = GeminiSchemas.of(shape)
                },
                systemInstruction = content { text(prompt.instructions) },
                requestOptions = RequestOptions(timeoutInMillis = TIMEOUT_MILLIS),
            )
        val history = prompt.history.map { turn ->
            content(role = if (turn.role == ChatTurn.Role.USER) "user" else "model") { text(turn.text) }
        }
        val request = content {
            prompt.images.forEach { inlineData(it, "image/jpeg") }
            text(prompt.text)
        }
        val started = SystemClock.elapsedRealtime()
        try {
            val reply = generative.generateContent(history + request)
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "$shape on ${model.id}: answered in ${SystemClock.elapsedRealtime() - started} ms")
                // The raw chat reply, to see what the model sent before parsing (debug builds only).
                if (shape == GeminiShape.CHAT) Log.d(TAG, "CHAT reply: ${reply.text}")
            }
            reply.text?.takeIf { it.isNotBlank() } ?: throw GeminiException(GeminiException.Kind.BAD_REPLY)
        } catch (e: CancellationException) {
            if (BuildConfig.DEBUG) Log.d(TAG, "$shape on ${model.id}: stopped after ${SystemClock.elapsedRealtime() - started} ms")
            throw e
        } catch (e: GeminiException) {
            throw e
        } catch (e: Exception) {
            val kind = kindOf(e)
            Log.w(TAG, "$shape on ${model.id}: ${e.javaClass.simpleName} -> $kind")
            throw GeminiException(kind, e)
        }
    }

    override suspend fun appCheckSecret(config: GeminiConfig): String? = withContext(io) {
        debugStore(app(config)).getString(DEBUG_SECRET, null)
    }

    @Synchronized
    override fun reset() {
        app?.delete()
        app = null
        appConfig = null
        tokenTimed = null
    }

    /** The app whose App Check token exchange was timed (debug builds); once per Firebase app. */
    private var tokenTimed: FirebaseApp? = null

    /**
     * Debug builds only (#349): times one limited-use App Check token exchange on [app]'s first
     * request and logs how long it took, to see whether a slow first request is the exchange. The
     * token itself is never logged. This costs one extra exchange per app start, in debug builds.
     */
    private suspend fun logTokenExchange(app: FirebaseApp) {
        synchronized(this) {
            if (tokenTimed === app) return
            tokenTimed = app
        }
        val started = SystemClock.elapsedRealtime()
        val outcome = try {
            FirebaseAppCheck.getInstance(app).limitedUseAppCheckToken.awaitResult()
            "took"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "failed (${e.javaClass.simpleName}) after"
        }
        Log.d(TAG, "App Check token exchange $outcome ${SystemClock.elapsedRealtime() - started} ms")
    }

    /** The named Firebase app for [config], built once and rebuilt when the values change. */
    @Synchronized
    private fun app(config: GeminiConfig): FirebaseApp {
        app?.takeIf { appConfig == config }?.let { return it }
        app?.delete()
        FirebaseApp.getApps(context).firstOrNull { it.name == APP_NAME }?.delete()
        val options = FirebaseOptions.Builder()
            .setApiKey(config.apiKey)
            .setApplicationId(config.appId)
            .setProjectId(config.projectId)
            .build()
        val built = FirebaseApp.initializeApp(context, options, APP_NAME)
        // The nullable overload: the primitive one is deprecated.
        val collect: Boolean? = false
        built.setDataCollectionDefaultEnabled(collect)
        // The debug provider uses a secret already in its store and only makes one when there is
        // none. Making it here means Settings can show it before any request, with nothing sent.
        val store = debugStore(built)
        if (store.getString(DEBUG_SECRET, null) == null) store.edit { putString(DEBUG_SECRET, UUID.randomUUID().toString()) }
        FirebaseAppCheck.getInstance(built).installAppCheckProviderFactory(DebugAppCheckProviderFactory.getInstance())
        app = built
        appConfig = config
        return built
    }

    /** firebase-appcheck-debug's store for [app] (its StorageHelper), in shared_prefs: never backed up or exported. */
    private fun debugStore(app: FirebaseApp) = context.getSharedPreferences(DEBUG_STORE.format(app.persistenceKey), Context.MODE_PRIVATE)

    internal companion object {
        const val TAG = "Gemini"

        private const val APP_NAME = "sous-gemini"
        /** The SDK's request timeout: the same as the provider's per-attempt limit. */
        private val TIMEOUT_MILLIS = GeminiProvider.ATTEMPT_TIMEOUT.inWholeMilliseconds

        /** Where firebase-appcheck-debug keeps this install's secret (its StorageHelper). */
        private const val DEBUG_STORE = "com.google.firebase.appcheck.debug.store.%s"
        private const val DEBUG_SECRET = "com.google.firebase.appcheck.debug.DEBUG_SECRET"

        /** What a Firebase AI Logic failure means for Sous. */
        fun kindOf(e: Throwable): GeminiException.Kind = when (e) {
            is QuotaExceededException -> if (isDaily(e.message)) GeminiException.Kind.QUOTA_DAILY else GeminiException.Kind.QUOTA
            is InvalidAPIKeyException -> GeminiException.Kind.KEY_REFUSED
            is ServiceDisabledException, is APINotConfiguredException -> GeminiException.Kind.NOT_ENABLED
            is UnsupportedUserLocationException -> GeminiException.Kind.LOCATION
            is PromptBlockedException, is ContentBlockedException, is ResponseStoppedException, is SerializationException ->
                GeminiException.Kind.BAD_REPLY
            is RequestTimeoutException -> GeminiException.Kind.BUSY
            is ServerException -> kindOfServerMessage(e.message.orEmpty())
            is IOException -> GeminiException.Kind.OFFLINE
            is FirebaseAIException -> if (e.cause.isNetwork()) GeminiException.Kind.OFFLINE else GeminiException.Kind.OTHER
            else -> if (e.isNetwork()) GeminiException.Kind.OFFLINE else GeminiException.Kind.OTHER
        }

        /** A server error's kind from its message (the SDK only passes the text on). */
        fun kindOfServerMessage(message: String): GeminiException.Kind {
            val text = message.lowercase()
            return when {
                "app check" in text || "appcheck" in text -> GeminiException.Kind.APP_CHECK_REFUSED
                "are blocked" in text || "api_key" in text || "api key" in text || "permission_denied" in text ||
                    "permission denied" in text -> GeminiException.Kind.KEY_REFUSED
                "token count" in text || "too long" in text || "maximum number of tokens" in text -> GeminiException.Kind.TOO_LONG
                else -> GeminiException.Kind.BUSY
            }
        }

        fun isDaily(message: String?): Boolean {
            val text = message.orEmpty().lowercase()
            return "per day" in text || "perday" in text || "daily" in text
        }

        private fun Throwable?.isNetwork(): Boolean {
            var cause = this
            while (cause != null) {
                if (cause is IOException) return true
                cause = cause.cause
            }
            return false
        }
    }
}

/** Waits for [this] Play services task; throws its exception if it failed. */
private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener { task ->
        val error = task.exception
        when {
            error != null -> cont.resumeWith(Result.failure(error))
            task.isCanceled -> cont.resumeWith(Result.failure(IllegalStateException("cancelled")))
            else -> cont.resumeWith(Result.success(task.result))
        }
    }
}
