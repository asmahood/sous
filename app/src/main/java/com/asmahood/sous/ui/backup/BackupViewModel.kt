package com.asmahood.sous.ui.backup

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.backup.ExportResult
import com.asmahood.sous.data.backup.Exporter
import com.asmahood.sous.data.backup.ImportResult
import com.asmahood.sous.data.backup.ImportSummary
import com.asmahood.sous.data.backup.ImportValidation
import com.asmahood.sous.data.backup.Importer
import com.asmahood.sous.data.backup.ValidatedImport
import com.asmahood.sous.di.ApplicationScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** Where an export or import stands, for Settings' Your data section and its dialogs. */
sealed interface BackupUiState {
    /** Nothing running and no dialog. */
    data object Idle : BackupUiState

    data object Exporting : BackupUiState

    /** The export was saved; [skippedPhotos] recipe photos couldn't be read and were left out. */
    data class Exported(val recipes: Int, val photos: Int, val skippedPhotos: Int) : BackupUiState

    data class ExportFailed(val reason: ExportResult.Reason) : BackupUiState

    /** The picked file is being read and checked; nothing has changed. */
    data object Checking : BackupUiState

    /** The file is a valid export: asking whether to replace all data with it (#56 AC3). */
    data class Confirming(val summary: ImportSummary) : BackupUiState

    /** The file was rejected and nothing changed (#56 AC4). */
    data class Invalid(val reason: ImportValidation.Reason) : BackupUiState

    data object Importing : BackupUiState

    /** Replacing failed and was rolled back: nothing changed. */
    data object ImportFailed : BackupUiState

    /**
     * The data was replaced; the app restarts once this is acknowledged. [photosRestored] and
     * [settingsRestored] are false for the parts that didn't come across.
     */
    data class Imported(
        val recipes: Int,
        val photos: Int,
        val photosRestored: Boolean,
        val settingsRestored: Boolean,
    ) : BackupUiState
}

/**
 * Export and import from Settings (#56 AC1, AC3, AC4). Export writes everything to a file the
 * user picked. Import checks the picked file first, asks before replacing anything, then replaces
 * all data and asks the screen to restart the app so every screen reloads.
 *
 * Replacing and discarding run in the application scope: leaving the screen can't stop an import
 * half way, and an unconfirmed import is still cleaned up.
 */
@HiltViewModel
class BackupViewModel @Inject constructor(
    private val exporter: Exporter,
    private val importer: Importer,
    private val clock: Clock,
    @param:ApplicationScope private val appScope: CoroutineScope,
) : ViewModel() {

    private val _state = MutableStateFlow<BackupUiState>(BackupUiState.Idle)
    val state: StateFlow<BackupUiState> = _state.asStateFlow()

    private val restartEvents = Channel<Unit>(Channel.CONFLATED)

    /** Fires once the user acknowledges a finished import: restart the app into Today. */
    val restart: Flow<Unit> = restartEvents.receiveAsFlow()

    /** The file checked and waiting for the user's answer, while [BackupUiState.Confirming]. */
    private var pending: ValidatedImport? = null

    init {
        addCloseable {
            pending?.let { import -> appScope.launch { importer.discard(import) } }
            pending = null
        }
    }

    /** The name the save picker suggests: sous-export-2026-12-19.zip. */
    fun exportFileName(): String = "sous-export-${LocalDate.now(clock)}.zip"

    /** Writes the export to [target], a document the user picked. Ignored while busy. */
    fun onExport(target: Uri) {
        if (!startFrom(BackupUiState.Exporting)) return
        viewModelScope.launch {
            _state.value = when (val result = exporter.export(target)) {
                is ExportResult.Success -> BackupUiState.Exported(result.recipes, result.photos, result.skippedPhotos)
                is ExportResult.Failed -> BackupUiState.ExportFailed(result.reason)
            }
        }
    }

    /** Checks [source], a file the user picked, then asks to replace everything with it. Ignored while busy. */
    fun onImport(source: Uri) {
        if (!startFrom(BackupUiState.Checking)) return
        viewModelScope.launch {
            _state.value = when (val result = importer.validate(source)) {
                is ImportValidation.Valid -> {
                    pending = result.import
                    BackupUiState.Confirming(result.summary)
                }
                is ImportValidation.Invalid -> BackupUiState.Invalid(result.reason)
            }
        }
    }

    /** Replace on the confirmation: replaces all data with the checked file. */
    fun onConfirmImport() {
        val import = pending ?: return
        if (_state.value !is BackupUiState.Confirming) return
        pending = null
        _state.value = BackupUiState.Importing
        val replacing = appScope.async { importer.replaceAll(import) }
        viewModelScope.launch {
            _state.value = when (val result = replacing.await()) {
                is ImportResult.Success -> BackupUiState.Imported(
                    recipes = result.recipes,
                    photos = result.photos,
                    photosRestored = result.photosRestored,
                    settingsRestored = result.settingsRestored,
                )
                is ImportResult.Failed -> BackupUiState.ImportFailed
            }
        }
    }

    /** Cancel on the confirmation: drops the checked file; nothing changes. */
    fun onCancelImport() {
        val import = pending ?: return
        pending = null
        _state.value = BackupUiState.Idle
        appScope.launch { importer.discard(import) }
    }

    /** Closes a result or error dialog. */
    fun onDismiss() {
        when (_state.value) {
            is BackupUiState.Exported, is BackupUiState.ExportFailed,
            is BackupUiState.Invalid, BackupUiState.ImportFailed,
            -> _state.value = BackupUiState.Idle
            else -> Unit
        }
    }

    /** OK on Import finished: the app restarts into Today. */
    fun onRestart() {
        if (_state.value is BackupUiState.Imported) restartEvents.trySend(Unit)
    }

    /** Moves to [busy] when nothing else is running or asking; false (and nothing changes) otherwise. */
    private fun startFrom(busy: BackupUiState): Boolean {
        val current = _state.value
        val free = current !is BackupUiState.Exporting && current !is BackupUiState.Checking &&
            current !is BackupUiState.Confirming && current !is BackupUiState.Importing &&
            current !is BackupUiState.Imported
        if (free) _state.value = busy
        return free
    }
}
