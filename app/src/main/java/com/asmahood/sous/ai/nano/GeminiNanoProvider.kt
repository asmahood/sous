package com.asmahood.sous.ai.nano

import android.util.Log
import com.asmahood.sous.BuildConfig
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiDraftParser
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.AiProvider
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiSubstituteDraft
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.PhotoExtractRequest
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.ai.RubRequest
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.di.ApplicationScope
import com.asmahood.sous.engine.model.RecipeType
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.GenAiException.ErrorCode
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlin.time.toKotlinDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.timeout
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Gemini Nano on the phone, through ML Kit's GenAI Prompt API (AICore). Private and free, so the
 * router tries it first; it drafts substitutes and rubs only, since its window is about 4,000 tokens.
 *
 * - **Status:** checked each time [availability] is collected. AICore's "unavailable" (an
 *   unsupported phone, an unlocked bootloader, no AICore) is [AiAvailability.Reason.NotSupported].
 * - **Download:** runs in the app scope so leaving Settings doesn't drop its progress; a download
 *   started elsewhere (by the system) is followed too. One that reports nothing for [STALL_TIMEOUT] is
 *   dropped and the status checked again, so a stuck download offers Download again.
 * - **Errors:** busy is retried with backoff, then [AiFailure.Busy]; the per-app battery quota makes
 *   it [AiAvailability.Reason.Quota] until the model's retry delay passes; a prompt over the window
 *   is [AiFailure.TooLong] without running it. Background use is refused by AICore and should never
 *   happen (calls come from the foreground UI); it is [AiFailure.Error], so the router can fall back.
 */
@Singleton
class GeminiNanoProvider @Inject constructor(
    private val client: NanoClient,
    @ApplicationScope private val scope: CoroutineScope,
    private val timeSource: TimeSource.WithComparableMarks,
) : AiProvider {

    override val name: String = "Gemini Nano"

    override val kind: AiProvider.Kind = AiProvider.Kind.ON_DEVICE

    override val tasks: Set<AiTask> = setOf(AiTask.SUBSTITUTES, AiTask.RUBS)

    /** What the provider itself knows beyond AICore's status: a download it follows, or a quota wait. */
    private sealed interface Phase {
        data object Idle : Phase
        data class Downloading(val progress: Float?) : Phase
        data class Quota(val until: ComparableTimeMark) : Phase
    }

    private val phase = MutableStateFlow<Phase>(Phase.Idle)

    private val downloading = AtomicBoolean(false)

    @Volatile
    private var tokenLimit: Int? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun availability(): Flow<AiAvailability> = phase.transformLatest { current ->
        when (current) {
            Phase.Idle -> emit(check())
            is Phase.Downloading -> emit(AiAvailability.Downloading(current.progress))
            is Phase.Quota -> {
                val left = current.until - timeSource.markNow()
                if (left.isPositive()) {
                    emit(QUOTA)
                    delay(left)
                }
                // Over: back to Idle, which checks the model again.
                phase.compareAndSet(current, Phase.Idle)
            }
        }
    }.distinctUntilChanged()

    override suspend fun download() {
        if (availability().first() == AiAvailability.NeedsDownload) startDownload()
    }

    override suspend fun suggestSubstitutes(request: SubstituteRequest): AiResult<List<AiSubstituteDraft>> =
        run(NanoPrompts.substitutes(request), AiDraftParser::parseSubstitutes)

    override suspend fun suggestRubs(request: RubRequest): AiResult<List<AiRecipeDraft>> =
        when (val result = run(NanoPrompts.rubs(request), AiDraftParser::parseRecipes)) {
            is AiResult.Success -> AiResult.Success(rubsOnly(result.value, request))
            else -> result
        }

    override suspend fun generateRecipes(request: RecipeIdeasRequest): AiResult<List<AiRecipeDraft>> =
        AiResult.Unavailable(NOT_SUPPORTED)

    override suspend fun extractRecipeFromPhotos(request: PhotoExtractRequest): AiResult<AiRecipeDraft> =
        AiResult.Unavailable(NOT_SUPPORTED)

    private suspend fun check(): AiAvailability {
        val status = try {
            client.status()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Status check failed", e)
            return NOT_SUPPORTED
        }
        return when (status) {
            FeatureStatus.AVAILABLE -> AiAvailability.Available
            FeatureStatus.DOWNLOADABLE -> AiAvailability.NeedsDownload
            FeatureStatus.DOWNLOADING -> {
                startDownload()
                AiAvailability.Downloading(null)
            }
            else -> NOT_SUPPORTED
        }
    }

    /** Starts the download, or attaches to one in progress, unless already following one. */
    @OptIn(FlowPreview::class)
    private fun startDownload() {
        if (!downloading.compareAndSet(false, true)) return
        phase.value = Phase.Downloading(null)
        scope.launch {
            try {
                var total = 0L
                client.download().timeout(STALL_TIMEOUT).collect { status ->
                    if (status is DownloadStatus.DownloadStarted) {
                        total = status.bytesToDownload
                        Log.i(TAG, "Model download started: $total bytes")
                    } else if (status is DownloadStatus.DownloadProgress) {
                        val progress = if (total > 0) (status.totalBytesDownloaded.toFloat() / total).coerceIn(0f, 1f) else null
                        phase.value = Phase.Downloading(progress)
                    } else if (status is DownloadStatus.DownloadFailed) {
                        Log.w(TAG, "Model download failed: error ${status.e.errorCode}", status.e)
                    } else if (status == DownloadStatus.DownloadCompleted) {
                        Log.i(TAG, "Model download completed")
                    }
                }
            } catch (e: TimeoutCancellationException) {
                // No word from AICore for a while: stop waiting; Idle shows what the model really is.
                Log.w(TAG, "Model download stalled: no progress for $STALL_TIMEOUT")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Model download failed", e)
            } finally {
                downloading.set(false)
                // Back to Idle, which checks the model again: Ready, or Download offered again.
                phase.update { if (it is Phase.Downloading) Phase.Idle else it }
            }
        }
    }

    private suspend fun <T> run(prompt: NanoPrompt, parse: (String) -> AiResult<T>): AiResult<T> {
        var retries = 0
        while (true) {
            try {
                return attempt(prompt, parse)
            } catch (e: CancellationException) {
                throw e
            } catch (e: GenAiException) {
                if (e.errorCode == ErrorCode.BUSY && retries < BUSY_BACKOFF.size) {
                    val asked = e.retryDelay.toKotlinDuration().coerceAtMost(MAX_BUSY_DELAY)
                    delay(maxOf(BUSY_BACKOFF[retries], asked))
                    retries++
                } else {
                    return failure(e)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Request failed", e)
                return AiResult.Failed(AiFailure.Error)
            }
        }
    }

    private suspend fun <T> attempt(prompt: NanoPrompt, parse: (String) -> AiResult<T>): AiResult<T> {
        if (client.countTokens(prompt.text) + prompt.maxOutputTokens > limit()) return AiResult.Failed(AiFailure.TooLong)
        val answer = client.generate(prompt.text, prompt.temperature, prompt.maxOutputTokens)
        if (BuildConfig.DEBUG) Log.d(TAG, "Answer: $answer")
        if (answer.isNullOrBlank()) return AiResult.Failed(AiFailure.BadOutput)
        return parse(answer)
    }

    /** The model's token limit, read once; the documented window when it can't be read. */
    private suspend fun limit(): Int = tokenLimit ?: try {
        client.tokenLimit().takeIf { it > 0 }?.also { tokenLimit = it } ?: DEFAULT_TOKEN_LIMIT
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        DEFAULT_TOKEN_LIMIT
    }

    private fun failure(e: GenAiException): AiResult<Nothing> {
        Log.w(TAG, "Request failed: error ${e.errorCode}", e)
        return when (e.errorCode) {
            ErrorCode.BUSY -> AiResult.Failed(AiFailure.Busy)
            ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> {
                val wait = e.retryDelay.toKotlinDuration().takeIf { it.isPositive() } ?: DEFAULT_QUOTA_WAIT
                phase.value = Phase.Quota(timeSource.markNow() + wait)
                AiResult.Unavailable(QUOTA)
            }
            ErrorCode.REQUEST_TOO_LARGE -> AiResult.Failed(AiFailure.TooLong)
            ErrorCode.NOT_AVAILABLE,
            ErrorCode.NOT_SUPPORTED,
            ErrorCode.FEATURE_NOT_FOUND,
            ErrorCode.AICORE_INCOMPATIBLE,
            ErrorCode.NEEDS_SYSTEM_UPDATE,
            -> AiResult.Unavailable(NOT_SUPPORTED)
            else -> AiResult.Failed(AiFailure.Error)
        }
    }

    /** The kind asked for only (untyped counts as it), without the ones the user already has. */
    private fun rubsOnly(drafts: List<AiRecipeDraft>, request: RubRequest): List<AiRecipeDraft> {
        val avoid = request.avoidNames.map { it.trim().lowercase() }.toSet()
        return drafts
            .map { if (it.type == null) it.copy(type = request.type) else it }
            .filter { it.type == request.type }
            .filterNot { it.name.trim().lowercase() in avoid }
    }

    internal companion object {
        const val TAG = "GeminiNano"

        /** The window when the model doesn't report one. */
        const val DEFAULT_TOKEN_LIMIT = 4000

        /** Waits before each retry of a busy model. */
        val BUSY_BACKOFF = listOf(500.milliseconds, 1.seconds, 2.seconds)

        /** The longest a busy model's own retry delay is honoured. */
        val MAX_BUSY_DELAY = 5.seconds

        /** How long a download may report nothing before it's dropped and the status checked again. */
        val STALL_TIMEOUT = 3.minutes

        /** The quota wait when the model doesn't give one. */
        val DEFAULT_QUOTA_WAIT = 1.minutes

        private val QUOTA = AiAvailability.Unavailable(AiAvailability.Reason.Quota)
        private val NOT_SUPPORTED = AiAvailability.Unavailable(AiAvailability.Reason.NotSupported)
    }
}
