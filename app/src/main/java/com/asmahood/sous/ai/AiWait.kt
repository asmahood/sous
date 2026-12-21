package com.asmahood.sous.ai

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The line under "Asking …" in an AI sheet: how long to expect, or what's happening now. */
enum class AiWaitHint {
    /** The on-device model is answering: "This can take up to half a minute." */
    ON_DEVICE,

    /** A cloud model is answering: "This can take up to a minute." */
    CLOUD,

    /** Waiting longer than [AiWait.SLOW_AFTER]: "Taking longer than usual. Still trying…" */
    SLOW,

    /** The cloud provider got no answer and is trying again: "No answer yet. Trying again…" */
    RETRYING,
}

/**
 * Where a running AI request stands, for its sheet: the model answering now ([model], null until
 * known) and the [hint] to show. [slow] and [retrying] only ever turn on, except that a fallback to
 * another provider clears [retrying] (that provider hasn't retried yet).
 */
data class AiWait(
    val model: String?,
    val cloud: Boolean,
    val slow: Boolean = false,
    val retrying: Boolean = false,
) {
    val hint: AiWaitHint
        get() = when {
            retrying -> AiWaitHint.RETRYING
            slow -> AiWaitHint.SLOW
            cloud -> AiWaitHint.CLOUD
            else -> AiWaitHint.ON_DEVICE
        }

    companion object {
        /** How long a request runs before its sheet says it's taking longer than usual. */
        val SLOW_AFTER = 30.seconds
    }
}

/**
 * Reports a running request's progress to whoever started it, through the coroutine context, so
 * the [AiProvider] calls keep their signatures. [AiRouter] reports each provider it calls; a
 * provider reports a retry. Both are no-ops when the caller didn't ask (no element in the context).
 * The callbacks may come from any thread.
 */
class AiProgress(
    private val onCalling: (AiProvider) -> Unit,
    private val onRetrying: () -> Unit,
) : AbstractCoroutineContextElement(Key) {

    companion object Key : CoroutineContext.Key<AiProgress> {
        /** [AiRouter] is about to call [provider]. */
        suspend fun calling(provider: AiProvider) {
            currentCoroutineContext()[Key]?.onCalling?.invoke(provider)
        }

        /** The provider answering got no answer and is about to try again. */
        suspend fun retrying() {
            currentCoroutineContext()[Key]?.onRetrying?.invoke()
        }
    }
}

/**
 * Runs an AI request ([block]) and reports its [AiWait] through [onWait]: [start] straight away,
 * then each provider the router calls, slow once [AiWait.SLOW_AFTER] has passed, and a provider's
 * retry. Nothing is reported after [block] returns or is cancelled.
 */
suspend fun <T> trackWait(start: AiWait, onWait: (AiWait) -> Unit, block: suspend () -> T): T = coroutineScope {
    val wait = MutableStateFlow(start)
    val report = { change: (AiWait) -> AiWait -> onWait(wait.updateAndGet(change)) }
    onWait(start)
    val timer = launch {
        delay(AiWait.SLOW_AFTER)
        report { it.copy(slow = true) }
    }
    val progress = AiProgress(
        onCalling = { provider ->
            report { it.copy(model = provider.name, cloud = provider.kind == AiProvider.Kind.CLOUD, retrying = false) }
        },
        onRetrying = { report { it.copy(retrying = true) } },
    )
    try {
        withContext(progress) { block() }
    } finally {
        timer.cancel()
    }
}
