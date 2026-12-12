package com.asmahood.sous

import android.database.sqlite.SQLiteException
import com.asmahood.sous.data.setup.FakeSetupRepository
import com.asmahood.sous.data.setup.SetupRepository
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.navigation.Setup
import com.asmahood.sous.ui.navigation.TodayGraph
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Robolectric for a real SQLiteException (android.jar only has stubs).
@RunWith(SousTestRunner::class)
class StartViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    /** Where the app starts, once the work queued so far has run. */
    private val StartViewModel.destination get() = settle().let { startDestination.value }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    @Test
    fun `first launch starts on the welcome`() {
        val vm = StartViewModel(FakeSetupRepository(needsSetup = true))

        assertEquals(Setup, vm.destination)
    }

    @Test
    fun `once set up, starts on Today`() {
        val vm = StartViewModel(FakeSetupRepository(needsSetup = false))

        assertEquals(TodayGraph, vm.destination)
    }

    @Test
    fun `nothing is decided until setup has been checked`() {
        val answer = CompletableDeferred<Boolean>()
        val vm = StartViewModel(
            object : SetupRepository {
                override suspend fun needsSetup() = answer.await()
                override suspend fun completeSetup() = Unit
            },
        )
        assertNull(vm.destination)

        answer.complete(true)

        assertEquals(Setup, vm.destination)
    }

    @Test
    fun `a database error starts on Today`() {
        val vm = StartViewModel(
            object : SetupRepository {
                override suspend fun needsSetup(): Boolean = throw SQLiteException("disk I/O error")
                override suspend fun completeSetup() = Unit
            },
        )

        assertEquals(TodayGraph, vm.destination)
    }

    @Test
    fun `Today isn't ready until it says so`() {
        val vm = StartViewModel(FakeSetupRepository(needsSetup = false))
        assertFalse(vm.todayReady)

        vm.onTodayReady()

        assertTrue(vm.todayReady)
    }
}
