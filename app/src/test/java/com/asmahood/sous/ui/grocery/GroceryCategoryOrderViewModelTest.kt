package com.asmahood.sous.ui.grocery

import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class GroceryCategoryOrderViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val fakeGrocery = FakeGroceryRepository().apply {
        categories.value = listOf(category(1, "Produce"), category(2, "Meat"), category(3, "Dairy"), category(4, "Other"))
    }
    private val subject by lazy { GroceryCategoryOrderViewModel(fakeGrocery) }

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val viewModel get() = subject.also { settle() }

    /** The fake, likewise: what it recorded after the work queued so far. */
    private val grocery get() = settle().let { fakeGrocery }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private val state get() = viewModel.uiState.value
    private val names get() = state.rows.map { it.name }

    private fun runWithState(block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `loading until the categories arrive`() = runTest(mainDispatcherRule.dispatcher) {
        grocery.categories.value = null
        val collector = launch { subject.uiState.collect {} }
        try {
            assertFalse(state.isLoaded)
            grocery.categories.value = listOf(category(1, "Produce"))
            assertTrue(state.isLoaded)
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `shows the saved order, then the categories it doesn't name`() = runWithState {
        grocery.savedOrder.value = listOf(3, 1)
        assertEquals(listOf("Dairy", "Produce", "Meat", "Other"), names)
        assertFalse(state.isDefault)
    }

    @Test
    fun `the catalog's order is the default`() = runWithState {
        assertEquals(listOf("Produce", "Meat", "Dairy", "Other"), names)
        assertTrue(state.isDefault)
    }

    @Test
    fun `a drag moves rows without saving, then saves once on drop`() = runWithState {
        viewModel.onDragMove(1, 1)
        viewModel.onDragMove(1, 1)
        assertEquals(listOf("Meat", "Dairy", "Produce", "Other"), names)
        assertTrue(grocery.calls.isEmpty())
        viewModel.onDragEnd()
        assertEquals(listOf("setOrder([2, 3, 1, 4])"), grocery.calls)
        assertEquals(listOf("Meat", "Dairy", "Produce", "Other"), names)
        assertFalse(state.isDefault)
    }

    @Test
    fun `the dragged order stays on screen until the save comes back`() = runWithState {
        grocery.holdSaves = true
        viewModel.onDragMove(4, -1)
        viewModel.onDragEnd()
        assertEquals(listOf("Produce", "Meat", "Other", "Dairy"), names)
        grocery.savedOrder.value = listOf(1, 2, 4, 3)
        assertEquals(listOf("Produce", "Meat", "Other", "Dairy"), names)
        // The draft is gone: a later change to the saved order shows.
        grocery.savedOrder.value = listOf(4)
        assertEquals(listOf("Other", "Produce", "Meat", "Dairy"), names)
    }

    @Test
    fun `a drag back to where it started saves nothing`() = runWithState {
        viewModel.onDragMove(2, 1)
        viewModel.onDragMove(2, -1)
        viewModel.onDragEnd()
        assertTrue(grocery.calls.isEmpty())
        grocery.savedOrder.value = listOf(3)
        assertEquals(listOf("Dairy", "Produce", "Meat", "Other"), names)
    }

    @Test
    fun `a drag past either end stays put`() = runWithState {
        viewModel.onDragMove(1, -1)
        viewModel.onDragMove(4, 1)
        viewModel.onDragEnd()
        assertEquals(listOf("Produce", "Meat", "Dairy", "Other"), names)
        assertTrue(grocery.calls.isEmpty())
    }

    @Test
    fun `move up and move down save straight away`() = runWithState {
        viewModel.onMoveUp(3)
        assertEquals(listOf("setOrder([1, 3, 2, 4])"), grocery.calls)
        viewModel.onMoveDown(1)
        assertEquals(listOf("setOrder([1, 3, 2, 4])", "setOrder([3, 1, 2, 4])"), grocery.calls)
        assertEquals(listOf("Dairy", "Produce", "Meat", "Other"), names)
    }

    @Test
    fun `move up at the top and move down at the bottom do nothing`() = runWithState {
        viewModel.onMoveUp(1)
        viewModel.onMoveDown(4)
        assertTrue(grocery.calls.isEmpty())
    }

    @Test
    fun `reset goes back to the catalog's order`() = runWithState {
        grocery.savedOrder.value = listOf(4, 3, 2, 1)
        viewModel.onReset()
        assertEquals(listOf("resetOrder"), grocery.calls)
        assertEquals(listOf("Produce", "Meat", "Dairy", "Other"), names)
        assertTrue(state.isDefault)
    }

    @Test
    fun `moved finds the new place or says nothing changed`() {
        assertEquals(listOf(2L, 1L, 3L), listOf(1L, 2L, 3L).moved(1, 1))
        assertEquals(listOf(3L, 1L, 2L), listOf(1L, 2L, 3L).moved(3, 0))
        assertNull(listOf(1L, 2L, 3L).moved(1, 0))
        assertNull(listOf(1L, 2L, 3L).moved(1, 3))
        assertNull(listOf(1L, 2L, 3L).moved(1, -1))
        assertNull(listOf(1L, 2L, 3L).moved(9, 0))
    }
}
