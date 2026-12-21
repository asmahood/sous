package com.asmahood.sous.ui.recipes

import android.net.Uri
import com.asmahood.sous.data.recipe.RecipePhotos
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred

/**
 * A [RecipePhotos] a test drives by hand: imports answer with [nextImport] (null fails), and every
 * deleted path is recorded in [deleted], whichever way it was deleted.
 */
class FakeRecipePhotos : RecipePhotos {

    /** The path the next import returns; null makes it fail. */
    var nextImport: () -> String? = { "photo-${++imports}.jpg" }

    private var imports = 0

    /** When set, imports wait for it before answering, so a test can look mid-import. */
    var importGate: CompletableDeferred<Unit>? = null

    /** The uris passed to [import], in order. */
    val imported = mutableListOf<Uri>()

    /** Every path deleted, in order. */
    val deleted = mutableListOf<String>()

    /** The byte arrays passed to [importBytes], in order. */
    val importedBytes = mutableListOf<ByteArray>()

    var captureImports = 0
    var captureDiscards = 0

    override suspend fun import(uri: Uri): String? {
        imported += uri
        importGate?.await()
        return nextImport()
    }

    override suspend fun importBytes(bytes: ByteArray): String? {
        importedBytes += bytes
        importGate?.await()
        return nextImport()
    }

    override fun captureUri(): Uri = Uri.parse("content://test.photos/camera/capture.jpg")

    override suspend fun importCapture(): String? {
        captureImports++
        importGate?.await()
        return nextImport()
    }

    override suspend fun discardCapture() {
        captureDiscards++
    }

    /** The bytes the next [readPage] or [readCapture] returns; null makes it fail. */
    var nextPage: () -> ByteArray? = { byteArrayOf((++pages).toByte()) }

    private var pages = 0

    /** The uris passed to [readPage], in order. */
    val readPages = mutableListOf<Uri>()

    var captureReads = 0

    override suspend fun readPage(uri: Uri): ByteArray? {
        readPages += uri
        return nextPage()
    }

    override suspend fun readCapture(): ByteArray? {
        captureReads++
        return nextPage()
    }

    override suspend fun copy(path: String): String? = error("not used by these tests")

    override suspend fun delete(path: String) {
        deleted += path
    }

    override fun deleteInBackground(path: String) {
        deleted += path
    }

    override suspend fun deleteUnreferenced(referenced: Set<String>, olderThan: Instant) =
        error("not used by these tests")
}
