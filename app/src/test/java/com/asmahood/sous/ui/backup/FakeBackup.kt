package com.asmahood.sous.ui.backup

import android.net.Uri
import com.asmahood.sous.data.backup.ExportResult
import com.asmahood.sous.data.backup.ExportTables
import com.asmahood.sous.data.backup.Exporter
import com.asmahood.sous.data.backup.ImportResult
import com.asmahood.sous.data.backup.ImportValidation
import com.asmahood.sous.data.backup.Importer
import com.asmahood.sous.data.backup.ValidatedImport
import com.asmahood.sous.data.backup.toImportRows
import java.io.File
import kotlinx.coroutines.CompletableDeferred

/** An [Exporter] that records its targets and returns [result], after [gate] when set. */
class FakeExporter(var result: ExportResult = ExportResult.Success(recipes = 3, photos = 2, bytes = 100, skippedPhotos = 0)) : Exporter {
    val targets = mutableListOf<Uri>()
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun export(target: Uri): ExportResult {
        targets += target
        gate?.await()
        return result
    }
}

/** An [Importer] that records calls and returns [validation] and [replaceResult]. */
class FakeImporter(
    var validation: ImportValidation = ImportValidation.Invalid(ImportValidation.Reason.NotAnExport),
    var replaceResult: ImportResult = ImportResult.Success(recipes = 3, photos = 2),
) : Importer {
    val validated = mutableListOf<Uri>()
    val replaced = mutableListOf<ValidatedImport>()
    val discarded = mutableListOf<ValidatedImport>()
    var replaceGate: CompletableDeferred<Unit>? = null

    override suspend fun validate(source: Uri): ImportValidation {
        validated += source
        return validation
    }

    override suspend fun replaceAll(import: ValidatedImport): ImportResult {
        replaced += import
        replaceGate?.await()
        return replaceResult
    }

    override suspend fun discard(import: ValidatedImport) {
        discarded += import
    }

    override suspend fun recover() = Unit
}

/** A [ValidatedImport] with no rows, for fakes that never read it. */
fun emptyValidatedImport(): ValidatedImport {
    val dir = File("unused")
    val tables = ExportTables(
        emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
        emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
        emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
    )
    return ValidatedImport(dir, tables.toImportRows(dir), emptyMap(), emptySet())
}
