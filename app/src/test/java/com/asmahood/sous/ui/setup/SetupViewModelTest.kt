package com.asmahood.sous.ui.setup

import com.asmahood.sous.data.setup.FakeSetupRepository
import com.asmahood.sous.testing.MainDispatcherRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SetupViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val setup = FakeSetupRepository()

    @Test
    fun `starts ready`() {
        assertEquals(SetupUiState(), SetupViewModel(setup).state.value)
    }

    @Test
    fun `skip completes setup, then says it's skipped`() {
        val vm = SetupViewModel(setup)

        vm.skip()

        assertTrue(setup.completed)
        assertTrue(vm.state.value.isSkipped)
        assertFalse(vm.state.value.isSkipping)
    }
}
