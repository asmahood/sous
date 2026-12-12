package com.asmahood.sous.ui.grocery

import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.data.grocery.PutAwayDraft
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(SousTestRunner::class)
@Config(qualifiers = "en")
@OptIn(ExperimentalCoroutinesApi::class)
class PutAwayUndoViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val repository = FakePutAwayRepository(PutAwayDraft(TODAY, emptyList(), emptySet(), emptySet()))
    private val store = PutAwayUndoStore()
    private val viewModel = PutAwayUndoViewModel(store, repository)
    private val problems = mutableListOf<PutAwayUndoProblem>()
    private val pending = PendingPutAway("p1", FakePutAwayRepository.receipt(), stored = 3, cleared = 1)

    private fun run(block: suspend CoroutineScope.() -> Unit) = runTest {
        val collector = launch(mainDispatcherRule.dispatcher) { viewModel.problems.collect { problems += it } }
        block()
        collector.cancel()
    }

    @Test
    fun `undo takes back the receipt once`() = run {
        store.offer(pending)
        assertSame(pending, viewModel.pending.value)

        viewModel.onUndo("p1")
        viewModel.onUndo("p1")

        assertEquals(listOf(pending.receipt), repository.undone)
        assertNull(store.pending.value)
        assertTrue(problems.isEmpty())
    }

    @Test
    fun `an undo that changed nothing says why`() = run {
        repository.onUndo = { UndoResult.Superseded }
        store.offer(pending)
        viewModel.onUndo("p1")

        repository.onUndo = { UndoResult.NotFound }
        store.offer(pending.copy(id = "p2"))
        viewModel.onUndo("p2")

        repository.onUndo = { throw SQLiteException("disk full") }
        store.offer(pending.copy(id = "p3"))
        viewModel.onUndo("p3")

        assertEquals(
            listOf(PutAwayUndoProblem.SUPERSEDED, PutAwayUndoProblem.ALREADY_UNDONE, PutAwayUndoProblem.SAVE_FAILED),
            problems,
        )
    }

    @Test
    fun `a dismissed snackbar drops only its own put-away`() = run {
        store.offer(pending)
        viewModel.onDismissed("other")
        assertSame(pending, store.pending.value)

        viewModel.onDismissed("p1")
        assertNull(store.pending.value)
        viewModel.onUndo("p1")
        assertTrue(repository.undone.isEmpty())
    }

    @Test
    fun `the summary counts what was stored and cleared`() {
        val resources = ApplicationProvider.getApplicationContext<android.content.Context>().resources
        assertEquals("Put away 3 items, cleared 1 from the list", putAwaySummary(resources, 3, 1))
        assertEquals("Put away 1 item", putAwaySummary(resources, 1, 0))
        assertEquals("Cleared 2 items from the list", putAwaySummary(resources, 0, 2))
    }
}
