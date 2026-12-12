package com.asmahood.sous.ui.cook

import com.asmahood.sous.data.cook.CookUndoStore
import com.asmahood.sous.data.cook.PendingCookUndo
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class CookUndoViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val store = CookUndoStore()
    private val cooks = FakeCookRepository()
    private val viewModel = CookUndoViewModel(store, cooks)

    @Test
    fun `undo undoes the pending cook once`() = runTest(mainDispatcherRule.dispatcher) {
        val cooked = CookFixtures.cooked("a")
        store.offer(PendingCookUndo("Stew", cooked))
        assertEquals("Stew", viewModel.pending.value?.title)

        viewModel.onUndo("a")
        viewModel.onUndo("a")

        assertEquals(listOf(cooked), cooks.undone)
        assertNull(viewModel.pending.value)
    }

    @Test
    fun `undo of a cook no longer pending does nothing`() = runTest(mainDispatcherRule.dispatcher) {
        store.offer(PendingCookUndo("Stew", CookFixtures.cooked("b")))
        viewModel.onUndo("a")
        assertTrue(cooks.undone.isEmpty())
    }

    @Test
    fun `a failed undo says why`() = runTest(mainDispatcherRule.dispatcher) {
        val problems = mutableListOf<CookUndoProblem>()
        backgroundScope.launch { viewModel.problems.collect { problems += it } }
        cooks.undoResult = UndoResult.Superseded
        store.offer(PendingCookUndo("Stew", CookFixtures.cooked("a")))
        viewModel.onUndo("a")
        cooks.undoResult = UndoResult.NotFound
        store.offer(PendingCookUndo("Stew", CookFixtures.cooked("b")))
        viewModel.onUndo("b")
        assertEquals(listOf(CookUndoProblem.SUPERSEDED, CookUndoProblem.ALREADY_UNDONE), problems)
    }

    @Test
    fun `dismissing drops only that cook's undo`() {
        store.offer(PendingCookUndo("Stew", CookFixtures.cooked("a")))
        store.offer(PendingCookUndo("Rub", CookFixtures.cooked("b")))
        viewModel.onDismissed("a")
        assertEquals("Rub", viewModel.pending.value?.title)
        viewModel.onDismissed("b")
        assertNull(viewModel.pending.value)
    }
}
