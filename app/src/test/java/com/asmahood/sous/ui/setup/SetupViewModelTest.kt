package com.asmahood.sous.ui.setup

import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.data.setup.FakeSetupRepository
import com.asmahood.sous.notifications.digest.DigestState
import com.asmahood.sous.notifications.digest.FakeDigestNotifications
import com.asmahood.sous.notifications.digest.FakeDigestStateStore
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import java.time.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SetupViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val setup = FakeSetupRepository()
    private val base = FakeSettingsRepository()

    /** Records which settings were written, so untouched ones can be shown untouched. */
    private val written = mutableListOf<String>()

    private val settings = object : SettingsRepository by base {
        override suspend fun setDinnerPortions(portions: Int) {
            written += "portions"
            base.setDinnerPortions(portions)
        }

        override suspend fun setDigestEnabled(enabled: Boolean) {
            written += "digestEnabled"
            base.settings.update { it.copy(digestEnabled = enabled) }
        }

        override suspend fun setDigestTime(time: LocalTime) {
            written += "digestTime"
            base.settings.update { it.copy(digestTime = time) }
        }
    }
    private val digestState = FakeDigestStateStore()
    private val notifications = FakeDigestNotifications(allowed = false)

    private fun viewModel() = SetupViewModel(setup, settings, digestState, notifications)

    private fun saved(): Settings = base.settings.value

    /** How many times the view model asked for the notification permission. */
    private var asksSeen = 0

    private val collectors = CoroutineScope(mainDispatcherRule.dispatcher)

    private fun SetupViewModel.collectAsks() {
        collectors.launch { askNotifications.collect { asksSeen++ } }
    }

    @After
    fun tearDown() = collectors.cancel()

    private fun onDigestStep(): SetupViewModel = viewModel().also {
        it.collectAsks()
        it.next()
        assertEquals(SetupStep.DIGEST, it.state.value.step)
    }

    @Test
    fun `starts on portions with the current settings`() {
        base.settings.value = Settings(dinnerPortions = 4, digestTime = LocalTime.of(16, 30))

        val state = viewModel().state.value

        assertEquals(SetupStep.PORTIONS, state.step)
        assertFalse(state.isLoading)
        assertEquals(4, state.portions)
        assertTrue(state.digestEnabled)
        assertEquals(LocalTime.of(16, 30), state.digestTime)
    }

    @Test
    fun `portions step within 1 to 20`() {
        val vm = viewModel()

        vm.stepPortions(-1)
        vm.stepPortions(-1)
        assertEquals(1, vm.state.value.portions)

        repeat(30) { vm.stepPortions(1) }
        assertEquals(20, vm.state.value.portions)
    }

    @Test
    fun `next saves the portions and goes to the digest`() {
        val vm = viewModel()
        vm.stepPortions(1)

        vm.next()

        assertEquals(SetupStep.DIGEST, vm.state.value.step)
        assertEquals(3, saved().dinnerPortions)
        assertFalse(setup.completed)
    }

    @Test
    fun `next with untouched portions writes nothing`() {
        val vm = viewModel()

        vm.next()

        assertEquals(SetupStep.DIGEST, vm.state.value.step)
        assertEquals(emptyList<String>(), written)
    }

    @Test
    fun `digest next asks for notifications when they can't be posted`() {
        val vm = onDigestStep()

        vm.next()

        assertEquals(1, asksSeen)
        // Still on the digest step until it's answered, and a second tap doesn't ask twice.
        assertEquals(SetupStep.DIGEST, vm.state.value.step)
        vm.next()
        assertEquals(1, asksSeen)
    }

    @Test
    fun `allowing notifications marks the prompt answered and goes to the kitchen`() = runTest {
        val vm = onDigestStep()
        vm.next()
        notifications.allowed = true

        vm.onNotificationsAnswered(granted = true)

        assertEquals(SetupStep.KITCHEN, vm.state.value.step)
        assertTrue(digestState.state.first().promptAnswered)
        assertTrue(saved().digestEnabled)
    }

    @Test
    fun `declining keeps the digest on, explains the card, and the next tap moves on without asking`() = runTest {
        val vm = onDigestStep()
        vm.next()

        vm.onNotificationsAnswered(granted = false)

        assertEquals(SetupStep.DIGEST, vm.state.value.step)
        assertTrue(vm.state.value.notificationsDeclined)
        assertTrue(digestState.state.first().promptAnswered)

        vm.next()

        assertEquals(1, asksSeen)
        assertEquals(SetupStep.KITCHEN, vm.state.value.step)
        assertTrue(saved().digestEnabled)
    }

    @Test
    fun `declining then turning the digest off saves it off`() {
        val vm = onDigestStep()
        vm.next()
        vm.onNotificationsAnswered(granted = false)

        vm.setDigestEnabled(false)
        vm.next()

        assertEquals(SetupStep.KITCHEN, vm.state.value.step)
        assertFalse(saved().digestEnabled)
    }

    @Test
    fun `with the digest off, next doesn't ask and doesn't mark the prompt answered`() = runTest {
        val vm = onDigestStep()
        vm.setDigestEnabled(false)

        vm.next()

        assertEquals(0, asksSeen)
        assertEquals(SetupStep.KITCHEN, vm.state.value.step)
        assertFalse(saved().digestEnabled)
        assertFalse(digestState.state.first().promptAnswered)
    }

    @Test
    fun `when notifications can already be posted, next doesn't ask`() = runTest {
        notifications.allowed = true
        val vm = onDigestStep()

        vm.next()

        assertEquals(0, asksSeen)
        assertEquals(SetupStep.KITCHEN, vm.state.value.step)
        assertFalse(digestState.state.first().promptAnswered)
    }

    @Test
    fun `when notifications were already asked for, next explains the card instead of asking again`() {
        digestState.state.value = DigestState(promptAnswered = true)
        val vm = onDigestStep()

        vm.next()

        assertEquals(0, asksSeen)
        assertTrue(vm.state.value.notificationsDeclined)
        vm.next()
        assertEquals(SetupStep.KITCHEN, vm.state.value.step)
    }

    @Test
    fun `the digest time is saved`() {
        notifications.allowed = true
        val vm = onDigestStep()

        vm.setDigestTime(LocalTime.of(16, 0))
        vm.next()

        assertEquals(LocalTime.of(16, 0), saved().digestTime)
        assertEquals(listOf("digestTime"), written)
    }

    @Test
    fun `back goes to the previous step, and not past the first`() {
        notifications.allowed = true
        val vm = onDigestStep()
        vm.next()
        assertEquals(SetupStep.KITCHEN, vm.state.value.step)

        assertTrue(vm.back())
        assertEquals(SetupStep.DIGEST, vm.state.value.step)
        assertTrue(vm.back())
        assertEquals(SetupStep.PORTIONS, vm.state.value.step)
        assertFalse(vm.back())
        assertEquals(SetupStep.PORTIONS, vm.state.value.step)
    }

    @Test
    fun `skip on the first step keeps the defaults and completes setup`() {
        val vm = viewModel()

        vm.skip()

        assertTrue(setup.completed)
        assertTrue(vm.state.value.isSkipped)
        assertFalse(vm.state.value.isSkipping)
        assertEquals(emptyList<String>(), written)
        assertEquals(Settings(), saved())
    }

    @Test
    fun `skip keeps the edits already made on the step`() {
        val vm = viewModel()
        vm.stepPortions(2)

        vm.skip()

        assertTrue(setup.completed)
        assertEquals(4, saved().dinnerPortions)
    }

    @Test
    fun `skip on the digest step keeps its edits and doesn't ask for notifications`() = runTest {
        val vm = onDigestStep()
        vm.setDigestTime(LocalTime.of(18, 30))

        vm.skip()

        assertEquals(0, asksSeen)
        assertTrue(setup.completed)
        assertEquals(LocalTime.of(18, 30), saved().digestTime)
        assertTrue(saved().digestEnabled)
        assertFalse(digestState.state.first().promptAnswered)
    }

    @Test
    fun `skip on the kitchen step completes setup`() {
        notifications.allowed = true
        val vm = onDigestStep()
        vm.next()

        vm.skip()

        assertTrue(setup.completed)
        assertTrue(vm.state.value.isSkipped)
    }
}
