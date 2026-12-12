package com.asmahood.sous.ui.recipes

import androidx.lifecycle.SavedStateHandle
import android.database.sqlite.SQLiteException
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.asmahood.sous.data.recipe.SaveRecipeResult
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.tags.FakeTagRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The recipe form's photo: picking, taking, replacing and removing it, and its file's cleanup. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(SousTestRunner::class)
class RecipeFormPhotoTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val repository = FakeRecipeRepository()
    private val catalog = FakeCatalogRepository()
    private val tags = FakeTagRepository()
    private val photos = FakeRecipePhotos()

    /** Holds the ViewModel so a test can clear it, as closing the screen does. */
    private val store = ViewModelStore()

    private fun viewModel(): RecipeFormViewModel {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                RecipeFormViewModel(SavedStateHandle(), repository, catalog, tags, photos) as T
        }
        return ViewModelProvider(store, factory)[RecipeFormViewModel::class.java]
    }

    private val picked = Uri.parse("content://media/picker/0/images/1")

    private fun RecipeFormViewModel.fillRequired() {
        onNameChange("Chili")
        onServingsChange("4")
        onAddLine()
        onLineChange(uiState.form.lines.last().id, "garlic")
    }

    @Test
    fun `opening the form sweeps up orphaned photos`() {
        viewModel()

        assertEquals(1, repository.orphanSweeps)
    }

    @Test
    fun `a picked photo is imported, shown and makes the form dirty`() {
        val vm = viewModel()

        vm.onPhotoPicked(picked)

        assertEquals(listOf(picked), photos.imported)
        assertEquals("photo-1.jpg", vm.uiState.form.photoPath)
        assertFalse(vm.uiState.photoImporting)
        assertTrue(vm.uiState.isDirty)
    }

    @Test
    fun `backing out of the picker changes nothing`() {
        val vm = viewModel()

        vm.onPhotoPicked(null)

        assertTrue(photos.imported.isEmpty())
        assertNull(vm.uiState.form.photoPath)
        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `shows the import in progress`() = runTest {
        val vm = viewModel()
        photos.importGate = CompletableDeferred()

        vm.onPhotoPicked(picked)
        assertTrue(vm.uiState.photoImporting)

        photos.importGate!!.complete(Unit)
        advanceUntilIdle()
        assertFalse(vm.uiState.photoImporting)
        assertEquals("photo-1.jpg", vm.uiState.form.photoPath)
    }

    @Test
    fun `a taken photo is imported from the capture, and a cancelled one discards it`() {
        val vm = viewModel()

        vm.onPhotoTaken(false)
        assertEquals(1, photos.captureDiscards)
        assertNull(vm.uiState.form.photoPath)

        vm.onPhotoTaken(true)
        assertEquals(1, photos.captureImports)
        assertEquals("photo-1.jpg", vm.uiState.form.photoPath)
    }

    @Test
    fun `a photo that can't be read is reported and the current one stays`() = runTest {
        val vm = viewModel()
        vm.onPhotoPicked(picked)
        val failure = CompletableDeferred<Unit>()
        backgroundScope.launch { failure.complete(vm.photoFailures.first()) }
        photos.nextImport = { null }

        vm.onPhotoPicked(picked)
        advanceUntilIdle()

        assertTrue(failure.isCompleted)
        assertEquals("photo-1.jpg", vm.uiState.form.photoPath)
        assertFalse(vm.uiState.photoImporting)
        assertTrue(photos.deleted.isEmpty())
    }

    @Test
    fun `replacing or removing an unsaved photo deletes its file`() {
        val vm = viewModel()
        vm.onPhotoPicked(picked)

        vm.onPhotoTaken(true)
        assertEquals("photo-2.jpg", vm.uiState.form.photoPath)
        assertEquals(listOf("photo-1.jpg"), photos.deleted)

        vm.onRemovePhoto()
        assertNull(vm.uiState.form.photoPath)
        assertEquals(listOf("photo-1.jpg", "photo-2.jpg"), photos.deleted)
        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `closing without saving deletes the unsaved photo`() {
        val vm = viewModel()
        vm.onPhotoPicked(picked)

        store.clear()

        assertEquals(listOf("photo-1.jpg"), photos.deleted)
    }

    @Test
    fun `closing after a save keeps the photo, which the draft carries`() = runTest {
        val vm = viewModel()
        vm.fillRequired()
        vm.onPhotoPicked(picked)

        vm.save()
        advanceUntilIdle()
        store.clear()

        assertEquals("photo-1.jpg", repository.createdDrafts.single().photoPath)
        assertTrue(photos.deleted.isEmpty())
    }

    @Test
    fun `a failed save leaves the photo the form's, so closing deletes it`() = runTest {
        val vm = viewModel()
        vm.fillRequired()
        vm.onPhotoPicked(picked)
        repository.nextSaveResult = { throw SQLiteException("disk I/O error") }

        vm.save()
        advanceUntilIdle()
        store.clear()

        assertEquals(listOf("photo-1.jpg"), photos.deleted)
    }

    @Test
    fun `after a save whose tags failed, the saved photo is left to the repository`() = runTest {
        val vm = viewModel()
        repository.nextSaveResult = { SaveRecipeResult.Saved(42) }
        vm.fillRequired()
        vm.onPhotoPicked(picked)
        vm.onAddTag("spicy")
        tags.nextRecipeWriteError = SQLiteException("disk full")
        vm.save()
        advanceUntilIdle()
        assertNull(vm.uiState.savedId)

        // The saved recipe stores photo-1, so replacing it here doesn't delete it...
        vm.onPhotoPicked(picked)
        assertEquals("photo-2.jpg", vm.uiState.form.photoPath)
        assertTrue(photos.deleted.isEmpty())

        // ...and closing now deletes only the unsaved replacement.
        store.clear()
        assertEquals(listOf("photo-2.jpg"), photos.deleted)
    }

    @Test
    fun `saving again after the tags failed sends the replacement to the saved recipe`() = runTest {
        val vm = viewModel()
        repository.nextSaveResult = { SaveRecipeResult.Saved(42) }
        vm.fillRequired()
        vm.onPhotoPicked(picked)
        tags.nextRecipeWriteError = SQLiteException("disk full")
        vm.onAddTag("spicy")
        vm.save()
        advanceUntilIdle()
        tags.nextRecipeWriteError = null

        vm.onPhotoPicked(picked)
        vm.save()
        advanceUntilIdle()
        store.clear()

        assertEquals(42L, vm.uiState.savedId)
        assertEquals("photo-2.jpg", repository.updatedDrafts.single().second.photoPath)
        assertTrue(photos.deleted.isEmpty())
    }

    @Test
    fun `replacing the photo while it's being saved deletes it only if the save didn't store it`() = runTest {
        val vm = viewModel()
        vm.fillRequired()
        vm.onPhotoPicked(picked)
        repository.saveGate = CompletableDeferred()
        repository.nextSaveResult = { throw SQLiteException("disk I/O error") }

        vm.save()
        vm.onPhotoPicked(picked)
        assertTrue(photos.deleted.isEmpty())

        repository.saveGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("photo-1.jpg"), photos.deleted)
        assertEquals("photo-2.jpg", vm.uiState.form.photoPath)
    }
}
