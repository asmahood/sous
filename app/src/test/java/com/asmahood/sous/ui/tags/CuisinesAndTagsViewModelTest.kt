package com.asmahood.sous.ui.tags

import com.asmahood.sous.data.tag.DeleteResult
import com.asmahood.sous.data.tag.MergeResult
import com.asmahood.sous.data.tag.RenameResult
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.Tag
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class CuisinesAndTagsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val repository = FakeTagRepository()
    private lateinit var viewModel: CuisinesAndTagsViewModel
    private val messages = mutableListOf<TagMessage>()

    private val filipino = NameRow(20, "Filipino")
    private val texMex = NameRow(21, "Tex-Mex")
    private val weeknight = NameRow(1, "weeknight")
    private val batch = NameRow(2, "batch cook")

    @Before
    fun setUp() {
        viewModel = CuisinesAndTagsViewModel(repository)
    }

    /** Runs [block] with the state and messages subscribed, and both lists loaded. */
    private fun runWithState(block: suspend CoroutineScope.() -> Unit) = runTest {
        val collector = launch(mainDispatcherRule.dispatcher) { viewModel.uiState.collect {} }
        val messageCollector = launch(mainDispatcherRule.dispatcher) { viewModel.messages.toList(messages) }
        repository.cuisines.emit(
            listOf(
                Cuisine(1, "American", isSeeded = true),
                Cuisine(20, "Filipino"),
                Cuisine(5, "Italian", isSeeded = true),
                Cuisine(21, "Tex-Mex"),
            ),
        )
        repository.tags.emit(listOf(Tag(2, "batch cook"), Tag(1, "weeknight")))
        block()
        collector.cancel()
        messageCollector.cancel()
    }

    private val state get() = viewModel.uiState.value
    private val dialog get() = state.dialog

    @Test
    fun `not loaded until the repository emits`() = runTest {
        val collector = launch(mainDispatcherRule.dispatcher) { viewModel.uiState.collect {} }
        assertFalse(state.isLoaded)
        repository.cuisines.emit(emptyList())
        assertFalse(state.isLoaded)
        repository.tags.emit(emptyList())
        assertTrue(state.isLoaded)
        collector.cancel()
    }

    @Test
    fun `lists custom cuisines only, and tags, in the repository's order`() = runWithState {
        assertTrue(state.isLoaded)
        assertEquals(listOf(filipino, texMex), state.cuisines)
        assertEquals(listOf(batch, weeknight), state.tags)
        assertNull(dialog)
    }

    @Test
    fun `rename starts with the current name, which can't be saved unchanged`() = runWithState {
        viewModel.startRename(TagKind.TAG, weeknight)

        val rename = dialog as TagDialog.Rename
        assertEquals("weeknight", rename.text)
        assertFalse(rename.canSave)

        viewModel.saveRename()
        assertEquals(emptyList<String>(), repository.calls)
    }

    @Test
    fun `blank or whitespace-only names can't be saved`() = runWithState {
        viewModel.startRename(TagKind.TAG, weeknight)
        listOf("", "   ", " weeknight ", "\tweeknight").forEach { text ->
            viewModel.onRenameTextChange(text)
            assertFalse(text, (dialog as TagDialog.Rename).canSave)
            viewModel.saveRename()
        }
        assertEquals(emptyList<String>(), repository.calls)
    }

    @Test
    fun `a change of case alone saves`() = runWithState {
        viewModel.startRename(TagKind.TAG, weeknight)
        viewModel.onRenameTextChange("Weeknight")
        viewModel.saveRename()

        assertEquals(listOf("renameTag(1, Weeknight)"), repository.calls)
        assertNull(dialog)
    }

    @Test
    fun `renaming sends the tidied name and closes the dialog`() = runWithState {
        viewModel.startRename(TagKind.CUISINE, filipino)
        viewModel.onRenameTextChange("  Pinoy   food ")
        viewModel.saveRename()

        assertEquals(listOf("renameCuisine(20, Pinoy food)"), repository.calls)
        assertNull(dialog)
        assertEquals(emptyList<TagMessage>(), messages)
    }

    @Test
    fun `renaming a tag onto a taken name asks to merge, and merging calls merge`() = runWithState {
        repository.nextTagRename = { RenameResult.NameTaken(Tag(2, "batch cook")) }
        viewModel.startRename(TagKind.TAG, weeknight)
        viewModel.onRenameTextChange("Batch cook")
        viewModel.saveRename()

        assertEquals(TagDialog.ConfirmMerge(TagKind.TAG, weeknight, batch, "Batch cook"), dialog)

        viewModel.confirmMerge()
        assertEquals(listOf("renameTag(1, Batch cook)", "mergeTag(1, 2)"), repository.calls)
        assertNull(dialog)
    }

    @Test
    fun `renaming a cuisine onto a seeded one merges into the seeded one`() = runWithState {
        repository.nextCuisineRename = { RenameResult.NameTaken(Cuisine(5, "Italian", isSeeded = true)) }
        viewModel.startRename(TagKind.CUISINE, texMex)
        viewModel.onRenameTextChange("italian")
        viewModel.saveRename()

        assertEquals(TagDialog.ConfirmMerge(TagKind.CUISINE, texMex, NameRow(5, "Italian"), "italian"), dialog)

        viewModel.confirmMerge()
        assertEquals(listOf("renameCuisine(21, italian)", "mergeCuisine(21, 5)"), repository.calls)
        assertNull(dialog)
    }

    @Test
    fun `cancelling the merge goes back to renaming with the typed text`() = runWithState {
        repository.nextTagRename = { RenameResult.NameTaken(Tag(2, "batch cook")) }
        viewModel.startRename(TagKind.TAG, weeknight)
        viewModel.onRenameTextChange("Batch cook")
        viewModel.saveRename()

        viewModel.cancelMerge()

        assertEquals(TagDialog.Rename(TagKind.TAG, weeknight, "Batch cook"), dialog)
        assertEquals(listOf("renameTag(1, Batch cook)"), repository.calls)
    }

    @Test
    fun `a rename the repository refuses closes the dialog with a message`() = runWithState {
        listOf(RenameResult.NotFound, RenameResult.Seeded).forEach { refusal ->
            messages.clear()
            repository.nextCuisineRename = { refusal }
            viewModel.startRename(TagKind.CUISINE, filipino)
            viewModel.onRenameTextChange("Pinoy")
            viewModel.saveRename()

            assertNull(dialog)
            assertEquals(listOf(TagMessage.RenameFailed("Filipino")), messages)
        }
    }

    @Test
    fun `a merge that fails closes the dialog with a message`() = runWithState {
        repository.nextTagRename = { RenameResult.NameTaken(Tag(2, "batch cook")) }
        repository.nextMerge = { MergeResult.NotFound }
        viewModel.startRename(TagKind.TAG, weeknight)
        viewModel.onRenameTextChange("batch cook")
        viewModel.saveRename()
        viewModel.confirmMerge()

        assertNull(dialog)
        assertEquals(listOf(TagMessage.RenameFailed("weeknight")), messages)
    }

    @Test
    fun `a database error while renaming closes the dialog with a message`() = runWithState {
        repository.nextTagRename = { throw IllegalStateException("disk full") }
        viewModel.startRename(TagKind.TAG, weeknight)
        viewModel.onRenameTextChange("weeknights")
        viewModel.saveRename()

        assertNull(dialog)
        assertEquals(listOf(TagMessage.RenameFailed("weeknight")), messages)
    }

    @Test
    fun `a second save while the first is running is ignored`() = runWithState {
        val gate = CompletableDeferred<Unit>()
        repository.renameGate = gate
        viewModel.startRename(TagKind.TAG, weeknight)
        viewModel.onRenameTextChange("weeknights")
        viewModel.saveRename()
        viewModel.saveRename()

        gate.complete(Unit)

        assertEquals(listOf("renameTag(1, weeknights)"), repository.calls)
        assertNull(dialog)
    }

    @Test
    fun `a rename that finishes after the dialog was closed leaves it closed`() = runWithState {
        val gate = CompletableDeferred<Unit>()
        repository.renameGate = gate
        repository.nextTagRename = { RenameResult.NameTaken(Tag(2, "batch cook")) }
        viewModel.startRename(TagKind.TAG, weeknight)
        viewModel.onRenameTextChange("batch cook")
        viewModel.saveRename()
        viewModel.dismissDialog()

        gate.complete(Unit)

        assertNull(dialog)
    }

    @Test
    fun `delete loads the recipe count, and confirming deletes`() = runWithState {
        repository.recipeCounts[1] = 3
        viewModel.startDelete(TagKind.TAG, weeknight)

        assertEquals(TagDialog.Delete(TagKind.TAG, weeknight, recipeCount = 3), dialog)

        viewModel.confirmDelete()
        assertEquals(listOf("deleteTag(1)"), repository.calls)
        assertNull(dialog)
    }

    @Test
    fun `deleting a cuisine uses the cuisine calls`() = runWithState {
        repository.recipeCounts[20] = 0
        viewModel.startDelete(TagKind.CUISINE, filipino)

        assertEquals(TagDialog.Delete(TagKind.CUISINE, filipino, recipeCount = 0), dialog)

        viewModel.confirmDelete()
        assertEquals(listOf("deleteCuisine(20)"), repository.calls)
        assertNull(dialog)
    }

    @Test
    fun `delete can't be confirmed before the count loads`() = runWithState {
        val gate = CompletableDeferred<Unit>()
        repository.countGate = gate
        repository.recipeCounts[1] = 3
        viewModel.startDelete(TagKind.TAG, weeknight)

        assertEquals(TagDialog.Delete(TagKind.TAG, weeknight, recipeCount = null), dialog)
        viewModel.confirmDelete()
        assertEquals(emptyList<String>(), repository.calls)

        gate.complete(Unit)
        assertEquals(TagDialog.Delete(TagKind.TAG, weeknight, recipeCount = 3), dialog)
    }

    @Test
    fun `a count that fails to load closes the dialog with a message`() = runWithState {
        // No count for the id, so loading it throws.
        viewModel.startDelete(TagKind.TAG, weeknight)

        assertNull(dialog)
        assertEquals(listOf(TagMessage.DeleteFailed("weeknight")), messages)
    }

    @Test
    fun `a delete the repository refuses closes the dialog with a message`() = runWithState {
        repository.recipeCounts[21] = 2
        repository.nextDelete = { DeleteResult.Seeded }
        viewModel.startDelete(TagKind.CUISINE, texMex)
        viewModel.confirmDelete()

        assertNull(dialog)
        assertEquals(listOf(TagMessage.DeleteFailed("Tex-Mex")), messages)
    }

    @Test
    fun `dismissing closes the dialog without writing`() = runWithState {
        repository.recipeCounts[1] = 1
        viewModel.startDelete(TagKind.TAG, weeknight)
        viewModel.dismissDialog()

        assertNull(dialog)
        assertEquals(emptyList<String>(), repository.calls)
    }
}
