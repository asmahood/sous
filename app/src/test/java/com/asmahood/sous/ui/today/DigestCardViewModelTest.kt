package com.asmahood.sous.ui.today

import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.kitchen.MutableClock
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.notifications.digest.DIGEST_TODAY
import com.asmahood.sous.notifications.digest.DigestLine
import com.asmahood.sous.notifications.digest.DigestState
import com.asmahood.sous.notifications.digest.FakeDigestNotifications
import com.asmahood.sous.notifications.digest.FakeDigestStateStore
import com.asmahood.sous.notifications.digest.digestKitchen
import com.asmahood.sous.notifications.digest.emptyDigestKitchen
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The digest's prompt and fallback card on Today (#52 AC7). */
@RunWith(SousJUnitRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class DigestCardViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val settings = FakeSettingsRepository(Settings(setupCompleted = true))
    private val store = FakeDigestStateStore()
    private val notifications = FakeDigestNotifications(allowed = false)
    private val kitchen = FakeKitchenStateRepository().apply { state.value = digestKitchen() }
    private val clock = MutableClock(at(18, 0), ZoneOffset.UTC)

    private val viewModel by lazy {
        DigestCardViewModel(settings, store, notifications, kitchen, DayTicker { MutableStateFlow(DIGEST_TODAY) }, clock, mainDispatcherRule.dispatcher)
    }

    private fun at(hour: Int, minute: Int): Instant = DIGEST_TODAY.atTime(hour, minute).toInstant(ZoneOffset.UTC)

    private val digestCard = TodayDigest.Card(
        listOf(
            DigestLine.Tonight(listOf("Tray bake chicken", "Rice"), leftovers = false),
            DigestLine.UseSoon(listOf("Spinach"), more = 0),
        ),
    )

    private fun runSubscribed(block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        val job = launch { viewModel.state.collect {} }
        runCurrent()
        block()
        job.cancel()
    }

    @Test
    fun `asks once, explaining the digest at its time, when notifications aren't allowed`() = runSubscribed {
        assertEquals(TodayDigest.Prompt(LocalTime.of(17, 0)), viewModel.state.value)
    }

    @Test
    fun `allowing hides the prompt for good`() = runSubscribed {
        notifications.allowed = true
        viewModel.onPromptAnswered(granted = true)
        runCurrent()

        assertEquals(TodayDigest.Hidden, viewModel.state.value)
        assertTrue(store.state.value.promptAnswered)
    }

    @Test
    fun `declining shows the digest as a card instead, and never asks again`() = runSubscribed {
        viewModel.onPromptAnswered(granted = false)
        runCurrent()

        assertTrue(store.state.value.promptAnswered)
        assertEquals(digestCard, viewModel.state.value)
    }

    @Test
    fun `Not now counts as declining`() = runSubscribed {
        viewModel.onPromptAnswered(granted = false)
        runCurrent()

        assertEquals(digestCard, viewModel.state.value)
    }

    @Test
    fun `the card waits for the digest time, then shows until the day ends`() {
        clock.now = at(12, 0)
        store.state.value = DigestState(promptAnswered = true)
        runSubscribed {
            assertEquals(TodayDigest.Hidden, viewModel.state.value)

            clock.now = at(17, 0)
            advanceTimeBy(5.hours)
            runCurrent()

            assertEquals(digestCard, viewModel.state.value)
        }
    }

    @Test
    fun `dismissing the card hides it for today`() {
        store.state.value = DigestState(promptAnswered = true)
        runSubscribed {
            assertEquals(digestCard, viewModel.state.value)

            viewModel.onDismissCard()
            runCurrent()

            assertEquals(DIGEST_TODAY, store.state.value.cardDismissedDate)
            assertEquals(TodayDigest.Hidden, viewModel.state.value)
        }
    }

    @Test
    fun `a card dismissed yesterday shows today`() {
        store.state.value = DigestState(promptAnswered = true, cardDismissedDate = DIGEST_TODAY.minusDays(1))
        runSubscribed { assertEquals(digestCard, viewModel.state.value) }
    }

    @Test
    fun `the card isn't known until the kitchen state is, so Today can wait for it`() {
        store.state.value = DigestState(promptAnswered = true)
        kitchen.state.value = null
        runSubscribed {
            assertEquals(null, viewModel.state.value)

            kitchen.state.value = digestKitchen()
            runCurrent()

            assertEquals(digestCard, viewModel.state.value)
        }
    }

    @Test
    fun `nothing to report shows no card`() {
        store.state.value = DigestState(promptAnswered = true)
        kitchen.state.value = emptyDigestKitchen()
        runSubscribed { assertEquals(TodayDigest.Hidden, viewModel.state.value) }
    }

    @Test
    fun `notifications turned on in system settings hide the card on resume`() {
        store.state.value = DigestState(promptAnswered = true)
        runSubscribed {
            assertEquals(digestCard, viewModel.state.value)

            notifications.allowed = true
            viewModel.onResume()
            runCurrent()

            assertEquals(TodayDigest.Hidden, viewModel.state.value)
        }
    }

    @Test
    fun `notifications turned off after allowing them bring the card, not the prompt`() {
        store.state.value = DigestState(promptAnswered = true)
        notifications.allowed = true
        runSubscribed {
            assertEquals(TodayDigest.Hidden, viewModel.state.value)

            notifications.allowed = false
            viewModel.onResume()
            runCurrent()

            assertEquals(digestCard, viewModel.state.value)
        }
    }

    @Test
    fun `nothing while the digest is off or before setup is done`() {
        settings.settings.value = Settings(setupCompleted = true, digestEnabled = false)
        runSubscribed {
            assertEquals(TodayDigest.Hidden, viewModel.state.value)

            settings.settings.value = Settings(setupCompleted = false)
            runCurrent()
            assertEquals(TodayDigest.Hidden, viewModel.state.value)
        }
    }
}
