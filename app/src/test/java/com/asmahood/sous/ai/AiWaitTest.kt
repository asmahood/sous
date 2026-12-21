package com.asmahood.sous.ai

import com.asmahood.sous.testing.SousJUnitRunner
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The wait text an AI sheet shows while a request runs (#349), on virtual time. */
@RunWith(SousJUnitRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class AiWaitTest {

    private val nano = FakeAiProvider(name = "Gemini Nano", kind = AiProvider.Kind.ON_DEVICE)
    private val gemini = FakeAiProvider(name = "Gemini", kind = AiProvider.Kind.CLOUD)

    @Test
    fun `the hint follows the model answering, and turns slow at 30 seconds, not before`() = runTest {
        val seen = mutableListOf<AiWait>()
        val answer = CompletableDeferred<String>()
        val job = launch {
            trackWait(AiWait(model = "Gemini Nano", cloud = false), { seen += it }) {
                AiProgress.calling(nano)
                AiProgress.calling(gemini)
                answer.await()
            }
        }
        runCurrent()
        assertEquals(
            listOf(AiWaitHint.ON_DEVICE, AiWaitHint.ON_DEVICE, AiWaitHint.CLOUD),
            seen.map { it.hint },
        )
        assertEquals("Gemini", seen.last().model)

        advanceTimeBy(AiWait.SLOW_AFTER - 1.milliseconds)
        runCurrent()
        assertEquals(AiWaitHint.CLOUD, seen.last().hint)

        advanceTimeBy(1.milliseconds)
        runCurrent()
        assertEquals(AiWaitHint.SLOW, seen.last().hint)
        assertEquals("Gemini", seen.last().model)

        answer.complete("ok")
        job.join()
    }

    @Test
    fun `a retry says so, stays when the request turns slow, and a fallback clears it`() = runTest {
        val seen = mutableListOf<AiWait>()
        val retried = CompletableDeferred<Unit>()
        val fellBack = CompletableDeferred<Unit>()
        val job = launch {
            trackWait(AiWait(model = "Gemini", cloud = true), { seen += it }) {
                AiProgress.retrying()
                retried.await()
                AiProgress.calling(FakeAiProvider(name = "ChatGPT", kind = AiProvider.Kind.CLOUD))
                fellBack.await()
            }
        }
        runCurrent()
        assertEquals(AiWaitHint.RETRYING, seen.last().hint)

        advanceTimeBy(AiWait.SLOW_AFTER + 1.seconds)
        assertEquals(AiWaitHint.RETRYING, seen.last().hint)

        retried.complete(Unit)
        runCurrent()
        assertEquals(AiWait(model = "ChatGPT", cloud = true, slow = true, retrying = false), seen.last())
        assertEquals(AiWaitHint.SLOW, seen.last().hint)

        fellBack.complete(Unit)
        job.join()
    }

    @Test
    fun `nothing is reported once the request has answered`() = runTest {
        val seen = mutableListOf<AiWait>()
        val result = trackWait(AiWait(model = "Gemini", cloud = true), { seen += it }) { "ideas" }
        advanceUntilIdle()

        assertEquals("ideas", result)
        assertEquals(listOf(AiWaitHint.CLOUD), seen.map { it.hint })
    }

    @Test
    fun `nothing is reported once the request is cancelled`() = runTest {
        val seen = mutableListOf<AiWait>()
        val job = launch {
            trackWait(AiWait(model = "Gemini", cloud = true), { seen += it }) { CompletableDeferred<Unit>().await() }
        }
        advanceTimeBy(10.seconds)
        job.cancel()
        advanceUntilIdle()

        assertEquals(listOf(AiWaitHint.CLOUD), seen.map { it.hint })
    }

    @Test
    fun `without a tracker, progress reports do nothing`() = runTest {
        AiProgress.calling(gemini)
        AiProgress.retrying()
    }
}
