package com.asmahood.sous.ui.backup

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import app.cash.turbine.test
import com.asmahood.sous.data.backup.ExportResult
import com.asmahood.sous.data.backup.ImportResult
import com.asmahood.sous.data.backup.ImportSummary
import com.asmahood.sous.data.backup.ImportValidation
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(SousTestRunner::class)
class BackupViewModelTest {

    @get:Rule
    val main = MainDispatcherRule(StandardTestDispatcher())

    private val exporter = FakeExporter()
    private val importer = FakeImporter()
    private val appScope = CoroutineScope(SupervisorJob() + main.dispatcher)

    // 23:30 on the 19th in UTC is already the 20th in Auckland: the name follows the clock's zone.
    private val clock = Clock.fixed(Instant.parse("2026-12-19T23:30:00Z"), ZoneId.of("Pacific/Auckland"))

    private val file: Uri = Uri.parse("content://docs/document/sous-export.zip")
    private val summary = ImportSummary(recipes = 42, inventoryItems = 18, meals = 9, exportedAt = Instant.parse("2026-12-12T18:00:00Z"))
    private val import = emptyValidatedImport()

    @After
    fun tearDown() = appScope.cancel()

    private fun subject() = BackupViewModel(exporter, importer, clock, appScope)

    private fun validFile() {
        importer.validation = ImportValidation.Valid(import, summary)
    }

    @Test
    fun `the export file is named for today in the device zone`() {
        assertEquals("sous-export-2026-12-20.zip", subject().exportFileName())
    }

    @Test
    fun `an export shows progress, then what was saved`() = runTest(main.dispatcher) {
        exporter.result = ExportResult.Success(recipes = 42, photos = 30, bytes = 1000, skippedPhotos = 3)
        val gate = CompletableDeferred<Unit>().also { exporter.gate = it }
        val vm = subject()

        vm.onExport(file)
        runCurrent()
        assertEquals(BackupUiState.Exporting, vm.state.value)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(file), exporter.targets)
        assertEquals(BackupUiState.Exported(recipes = 42, photos = 30, skippedPhotos = 3), vm.state.value)

        vm.onDismiss()
        assertEquals(BackupUiState.Idle, vm.state.value)
    }

    @Test
    fun `a failed export says why`() = runTest(main.dispatcher) {
        for (reason in ExportResult.Reason.entries) {
            exporter.result = ExportResult.Failed(reason)
            val vm = subject()
            vm.onExport(file)
            advanceUntilIdle()
            assertEquals(BackupUiState.ExportFailed(reason), vm.state.value)
        }
    }

    @Test
    fun `a second export while one is running is ignored`() = runTest(main.dispatcher) {
        exporter.gate = CompletableDeferred()
        val vm = subject()

        vm.onExport(file)
        vm.onExport(file)
        vm.onImport(file)
        runCurrent()

        assertEquals(1, exporter.targets.size)
        assertTrue(importer.validated.isEmpty())
        assertEquals(BackupUiState.Exporting, vm.state.value)
    }

    @Test
    fun `an invalid file is rejected with its reason and nothing replaced`() = runTest(main.dispatcher) {
        for (reason in ImportValidation.Reason.entries) {
            importer.validation = ImportValidation.Invalid(reason)
            val vm = subject()
            vm.onImport(file)
            advanceUntilIdle()
            assertEquals(BackupUiState.Invalid(reason), vm.state.value)
            vm.onConfirmImport()
            advanceUntilIdle()
            assertTrue(importer.replaced.isEmpty())
            vm.onDismiss()
            assertEquals(BackupUiState.Idle, vm.state.value)
        }
    }

    @Test
    fun `a valid file asks to replace everything with its summary`() = runTest(main.dispatcher) {
        validFile()
        val vm = subject()

        vm.onImport(file)
        advanceUntilIdle()

        assertEquals(listOf(file), importer.validated)
        assertEquals(BackupUiState.Confirming(summary), vm.state.value)
        assertTrue(importer.replaced.isEmpty())
    }

    @Test
    fun `cancel discards the file and changes nothing`() = runTest(main.dispatcher) {
        validFile()
        val vm = subject()
        vm.onImport(file)
        advanceUntilIdle()

        vm.onCancelImport()
        advanceUntilIdle()

        assertEquals(BackupUiState.Idle, vm.state.value)
        assertEquals(1, importer.discarded.size)
        assertSame(import, importer.discarded.single())
        assertTrue(importer.replaced.isEmpty())
        // A late Replace has nothing to replace with.
        vm.onConfirmImport()
        advanceUntilIdle()
        assertTrue(importer.replaced.isEmpty())
    }

    @Test
    fun `replace imports the checked file, then restarts once acknowledged`() = runTest(main.dispatcher) {
        validFile()
        importer.replaceResult = ImportResult.Success(recipes = 42, photos = 30)
        val gate = CompletableDeferred<Unit>().also { importer.replaceGate = it }
        val vm = subject()
        vm.onImport(file)
        advanceUntilIdle()

        vm.restart.test {
            vm.onConfirmImport()
            runCurrent()
            assertEquals(BackupUiState.Importing, vm.state.value)
            vm.onConfirmImport()

            gate.complete(Unit)
            advanceUntilIdle()
            assertSame(import, importer.replaced.single())
            assertTrue(importer.discarded.isEmpty())
            assertEquals(BackupUiState.Imported(42, 30, photosRestored = true, settingsRestored = true), vm.state.value)
            expectNoEvents()

            vm.onDismiss()
            assertEquals("Import finished closes only by restarting", BackupUiState.Imported(42, 30, true, true), vm.state.value)
            vm.onRestart()
            awaitItem()
        }
    }

    @Test
    fun `a partial import says what didn't come across`() = runTest(main.dispatcher) {
        validFile()
        importer.replaceResult = ImportResult.Success(recipes = 42, photos = 30, photosRestored = false, settingsRestored = false)
        val vm = subject()
        vm.onImport(file)
        advanceUntilIdle()

        vm.onConfirmImport()
        advanceUntilIdle()

        assertEquals(BackupUiState.Imported(42, 30, photosRestored = false, settingsRestored = false), vm.state.value)
    }

    @Test
    fun `a failed import changes nothing and can be dismissed`() = runTest(main.dispatcher) {
        validFile()
        importer.replaceResult = ImportResult.Failed(ImportResult.Reason.WriteFailed)
        val vm = subject()
        vm.onImport(file)
        advanceUntilIdle()

        vm.restart.test {
            vm.onConfirmImport()
            advanceUntilIdle()
            assertEquals(BackupUiState.ImportFailed, vm.state.value)
            vm.onRestart()
            expectNoEvents()
        }
        vm.onDismiss()
        assertEquals(BackupUiState.Idle, vm.state.value)
    }

    @Test
    fun `an import keeps going when the screen goes away`() = runTest(main.dispatcher) {
        validFile()
        val gate = CompletableDeferred<Unit>().also { importer.replaceGate = it }
        val store = ViewModelStore()
        val vm = provide(store)
        vm.onImport(file)
        advanceUntilIdle()
        vm.onConfirmImport()
        runCurrent()

        store.clear()
        gate.complete(Unit)
        advanceUntilIdle()

        assertSame(import, importer.replaced.single())
        assertTrue(importer.discarded.isEmpty())
    }

    @Test
    fun `leaving with an unanswered confirmation discards the file`() = runTest(main.dispatcher) {
        validFile()
        val store = ViewModelStore()
        val vm = provide(store)
        vm.onImport(file)
        advanceUntilIdle()

        store.clear()
        advanceUntilIdle()

        assertSame(import, importer.discarded.single())
        assertTrue(importer.replaced.isEmpty())
    }

    private fun provide(store: ViewModelStore): BackupViewModel {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = subject() as T
        }
        return ViewModelProvider(store, factory)[BackupViewModel::class.java]
    }
}
