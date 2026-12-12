package com.asmahood.sous.ui.setup

import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.data.setup.FakeSetupRepository
import com.asmahood.sous.notifications.digest.DigestState
import com.asmahood.sous.notifications.digest.FakeDigestNotifications
import com.asmahood.sous.notifications.digest.FakeDigestStateStore
import com.asmahood.sous.notifications.nudge.FakeNudgeNotifications
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class SetupViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val fakeSetup = FakeSetupRepository()
    private val base = FakeSettingsRepository()

    /** Records which settings were written, so untouched ones can be shown untouched. */
    private val writes = mutableListOf<String>()

    private val settings = object : SettingsRepository by base {
        override suspend fun setDinnerPortions(portions: Int) {
            writes += "portions"
            base.setDinnerPortions(portions)
        }

        override suspend fun setDigestEnabled(enabled: Boolean) {
            writes += "digestEnabled"
            base.settings.update { it.copy(digestEnabled = enabled) }
        }

        override suspend fun setDigestTime(time: LocalTime) {
            writes += "digestTime"
            base.settings.update { it.copy(digestTime = time) }
        }

        override suspend fun setWeeklyNudgeEnabled(enabled: Boolean) {
            writes += "nudgeEnabled"
            base.setWeeklyNudgeEnabled(enabled)
        }

        override suspend fun setWeeklyNudgeDay(day: DayOfWeek) {
            writes += "nudgeDay"
            base.setWeeklyNudgeDay(day)
        }

        override suspend fun setWeeklyNudgeTime(time: LocalTime) {
            writes += "nudgeTime"
            base.setWeeklyNudgeTime(time)
        }
    }
    private val fakeDigestState = FakeDigestStateStore()
    private val notifications = FakeDigestNotifications(allowed = false)

    private val nudgeNotifications = FakeNudgeNotifications(allowed = false)

    private lateinit var subject: SetupViewModel

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val vm get() = settle().let { subject }

    /** The fakes and records, likewise: what was saved after the work queued so far. */
    private val setup get() = settle().let { fakeSetup }
    private val digestState get() = settle().let { fakeDigestState }
    private val written get() = settle().let { writes }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private fun viewModel(): SetupViewModel {
        subject = SetupViewModel(fakeSetup, settings, fakeDigestState, notifications, nudgeNotifications)
        return vm
    }

    private fun saved(): Settings = settle().let { base.settings.value }

    /** How many times the view model asked for the notification permission. */
    private var asks = 0
    private val asksSeen get() = settle().let { asks }

    /** A new ViewModel on the digest step, its permission asks counted until the test ends. */
    private fun TestScope.onDigestStep(): SetupViewModel {
        viewModel()
        backgroundScope.launch { subject.askNotifications.collect { asks++ } }
        vm.next()
        assertEquals(SetupStep.DIGEST, vm.state.value.step)
        return vm
    }

    @Test
    fun `starts on portions with the current settings`() = runTest(mainDispatcherRule.dispatcher) {
        base.settings.value = Settings(dinnerPortions = 4, digestTime = LocalTime.of(16, 30))

        val state = viewModel().state.value

        assertEquals(SetupStep.PORTIONS, state.step)
        assertFalse(state.isLoading)
        assertEquals(4, state.portions)
        assertTrue(state.digestEnabled)
        assertEquals(LocalTime.of(16, 30), state.digestTime)
    }

    @Test
    fun `portions step within 1 to 20`() = runTest(mainDispatcherRule.dispatcher) {
        viewModel()

        vm.stepPortions(-1)
        vm.stepPortions(-1)
        assertEquals(1, vm.state.value.portions)

        repeat(30) { vm.stepPortions(1) }
        assertEquals(20, vm.state.value.portions)
    }

    @Test
    fun `next saves the portions and goes to the digest`() = runTest(mainDispatcherRule.dispatcher) {
        viewModel()
        vm.stepPortions(1)

        vm.next()

        assertEquals(SetupStep.DIGEST, vm.state.value.step)
        assertEquals(3, saved().dinnerPortions)
        assertFalse(setup.completed)
    }

    @Test
    fun `next with untouched portions writes nothing`() = runTest(mainDispatcherRule.dispatcher) {
        viewModel()

        vm.next()

        assertEquals(SetupStep.DIGEST, vm.state.value.step)
        assertEquals(emptyList<String>(), written)
    }

    @Test
    fun `digest next asks for notifications when they can't be posted`() = runTest(mainDispatcherRule.dispatcher) {
        onDigestStep()

        vm.next()

        assertEquals(1, asksSeen)
        // Still on the digest step until it's answered, and a second tap doesn't ask twice.
        assertEquals(SetupStep.DIGEST, vm.state.value.step)
        vm.next()
        assertEquals(1, asksSeen)
    }

    @Test
    fun `allowing notifications marks the prompt answered and goes to the kitchen`() = runTest(mainDispatcherRule.dispatcher) {
        onDigestStep()
        vm.next()
        notifications.allowed = true

        vm.onNotificationsAnswered(granted = true)

        assertEquals(SetupStep.KITCHEN, vm.state.value.step)
        assertTrue(digestState.state.first().promptAnswered)
        assertTrue(saved().digestEnabled)
    }

    @Test
    fun `declining keeps the digest on, explains the card, and the next tap moves on without asking`() = runTest(mainDispatcherRule.dispatcher) {
        onDigestStep()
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
    fun `declining then turning the digest off saves it off`() = runTest(mainDispatcherRule.dispatcher) {
        onDigestStep()
        vm.next()
        vm.onNotificationsAnswered(granted = false)

        vm.setDigestEnabled(false)
        vm.next()

        assertEquals(SetupStep.KITCHEN, vm.state.value.step)
        assertFalse(saved().digestEnabled)
    }

    @Test
    fun `with the digest off, next doesn't ask and doesn't mark the prompt answered`() = runTest(mainDispatcherRule.dispatcher) {
        onDigestStep()
        vm.setDigestEnabled(false)

        vm.next()

        assertEquals(0, asksSeen)
        assertEquals(SetupStep.KITCHEN, vm.state.value.step)
        assertFalse(saved().digestEnabled)
        assertFalse(digestState.state.first().promptAnswered)
    }

    @Test
    fun `when notifications can already be posted, next doesn't ask`() = runTest(mainDispatcherRule.dispatcher) {
        notifications.allowed = true
        onDigestStep()

        vm.next()

        assertEquals(0, asksSeen)
        assertEquals(SetupStep.KITCHEN, vm.state.value.step)
        assertFalse(digestState.state.first().promptAnswered)
    }

    @Test
    fun `when notifications were already asked for, next explains the card instead of asking again`() = runTest(mainDispatcherRule.dispatcher) {
        digestState.state.value = DigestState(promptAnswered = true)
        onDigestStep()

        vm.next()

        assertEquals(0, asksSeen)
        assertTrue(vm.state.value.notificationsDeclined)
        vm.next()
        assertEquals(SetupStep.KITCHEN, vm.state.value.step)
    }

    @Test
    fun `the digest time is saved`() = runTest(mainDispatcherRule.dispatcher) {
        notifications.allowed = true
        onDigestStep()

        vm.setDigestTime(LocalTime.of(16, 0))
        vm.next()

        assertEquals(LocalTime.of(16, 0), saved().digestTime)
        assertEquals(listOf("digestTime"), written)
    }

    @Test
    fun `back goes to the previous step, and not past the first`() = runTest(mainDispatcherRule.dispatcher) {
        notifications.allowed = true
        onDigestStep()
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
    fun `skip on the first step keeps the defaults and completes setup`() = runTest(mainDispatcherRule.dispatcher) {
        viewModel()

        vm.skip()

        assertTrue(setup.completed)
        assertTrue(vm.state.value.isSkipped)
        assertFalse(vm.state.value.isSkipping)
        assertEquals(emptyList<String>(), written)
        assertEquals(Settings(), saved())
    }

    @Test
    fun `skip keeps the edits already made on the step`() = runTest(mainDispatcherRule.dispatcher) {
        viewModel()
        vm.stepPortions(2)

        vm.skip()

        assertTrue(setup.completed)
        assertEquals(4, saved().dinnerPortions)
    }

    @Test
    fun `skip on the digest step keeps its edits and doesn't ask for notifications`() = runTest(mainDispatcherRule.dispatcher) {
        onDigestStep()
        vm.setDigestTime(LocalTime.of(18, 30))

        vm.skip()

        assertEquals(0, asksSeen)
        assertTrue(setup.completed)
        assertEquals(LocalTime.of(18, 30), saved().digestTime)
        assertTrue(saved().digestEnabled)
        assertFalse(digestState.state.first().promptAnswered)
    }

    @Test
    fun `skip on the kitchen step completes setup`() = runTest(mainDispatcherRule.dispatcher) {
        notifications.allowed = true
        onDigestStep()
        vm.next()

        vm.skip()

        assertTrue(setup.completed)
        assertTrue(vm.state.value.isSkipped)
    }

    // ---- Weekly nudge (#53 AC4) ----

    @Test
    fun `the nudge is offered off, on Sunday at 10`() = runTest(mainDispatcherRule.dispatcher) {
        val state = onDigestStep().state.value

        assertFalse(state.nudgeEnabled)
        assertEquals(DayOfWeek.SUNDAY, state.nudgeDay)
        assertEquals(LocalTime.of(10, 0), state.nudgeTime)
    }

    @Test
    fun `starts from a nudge already saved`() = runTest(mainDispatcherRule.dispatcher) {
        base.settings.value = Settings(weeklyNudgeEnabled = true, weeklyNudgeDay = DayOfWeek.FRIDAY, weeklyNudgeTime = LocalTime.of(8, 0))

        val state = viewModel().state.value

        assertTrue(state.nudgeEnabled)
        assertEquals(DayOfWeek.FRIDAY, state.nudgeDay)
        assertEquals(LocalTime.of(8, 0), state.nudgeTime)
    }

    @Test
    fun `turning the nudge on saves it with its day and time on next`() = runTest(mainDispatcherRule.dispatcher) {
        notifications.allowed = true
        nudgeNotifications.allowed = true
        onDigestStep()

        vm.setNudgeEnabled(true)
        vm.setNudgeDay(DayOfWeek.SATURDAY)
        vm.setNudgeTime(LocalTime.of(9, 0))
        vm.next()

        assertEquals(SetupStep.KITCHEN, vm.state.value.step)
        assertTrue(saved().weeklyNudgeEnabled)
        assertEquals(DayOfWeek.SATURDAY, saved().weeklyNudgeDay)
        assertEquals(LocalTime.of(9, 0), saved().weeklyNudgeTime)
        assertEquals(listOf("nudgeEnabled", "nudgeDay", "nudgeTime"), written)
    }

    @Test
    fun `leaving the nudge off writes nothing for it`() = runTest(mainDispatcherRule.dispatcher) {
        notifications.allowed = true
        onDigestStep()

        vm.next()

        assertEquals(SetupStep.KITCHEN, vm.state.value.step)
        assertFalse(saved().weeklyNudgeEnabled)
        assertEquals(emptyList<String>(), written)
    }

    @Test
    fun `with only the nudge on, next asks for notifications`() = runTest(mainDispatcherRule.dispatcher) {
        onDigestStep()
        vm.setDigestEnabled(false)
        vm.setNudgeEnabled(true)

        vm.next()

        assertEquals(1, asksSeen)
        assertEquals(SetupStep.DIGEST, vm.state.value.step)
    }

    @Test
    fun `with the digest able to notify but not the nudge, next still asks`() = runTest(mainDispatcherRule.dispatcher) {
        notifications.allowed = true
        onDigestStep()
        vm.setNudgeEnabled(true)

        vm.next()

        assertEquals(1, asksSeen)
    }

    @Test
    fun `with both on, one prompt covers both and a grant moves on`() = runTest(mainDispatcherRule.dispatcher) {
        onDigestStep()
        vm.setNudgeEnabled(true)
        vm.next()
        vm.next()
        assertEquals(1, asksSeen)

        notifications.allowed = true
        nudgeNotifications.allowed = true
        vm.onNotificationsAnswered(granted = true)

        assertEquals(SetupStep.KITCHEN, vm.state.value.step)
        assertTrue(saved().digestEnabled)
        assertTrue(saved().weeklyNudgeEnabled)
        assertTrue(digestState.state.first().promptAnswered)
    }

    @Test
    fun `declining with only the nudge on explains it and the next tap moves on with it on`() = runTest(mainDispatcherRule.dispatcher) {
        onDigestStep()
        vm.setDigestEnabled(false)
        vm.setNudgeEnabled(true)
        vm.next()

        vm.onNotificationsAnswered(granted = false)

        assertTrue(vm.state.value.notificationsDeclined)
        assertEquals(SetupStep.DIGEST, vm.state.value.step)
        vm.next()
        assertEquals(SetupStep.KITCHEN, vm.state.value.step)
        assertTrue(saved().weeklyNudgeEnabled)
        assertEquals(1, asksSeen)
    }

    @Test
    fun `skip on the digest step keeps the nudge edits`() = runTest(mainDispatcherRule.dispatcher) {
        onDigestStep()
        vm.setNudgeEnabled(true)
        vm.setNudgeDay(DayOfWeek.MONDAY)

        vm.skip()

        assertEquals(0, asksSeen)
        assertTrue(setup.completed)
        assertTrue(saved().weeklyNudgeEnabled)
        assertEquals(DayOfWeek.MONDAY, saved().weeklyNudgeDay)
    }
}
