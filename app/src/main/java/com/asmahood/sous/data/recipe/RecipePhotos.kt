package com.asmahood.sous.data.recipe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.core.content.FileProvider
import com.asmahood.sous.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Recipe photo files, by the path a recipe stores.
 *
 * Photos live in [DIRECTORY] under the app's files directory, which the backup rules leave out
 * (res/xml/data_extraction_rules.xml and backup_rules.xml).
 */
interface RecipePhotos {
    /**
     * Imports the image at [uri] (a photo picker result or a file) as a new photo, returning its
     * path; null if it can't be read as an image. Nothing is left behind if it fails or the caller
     * is cancelled.
     */
    suspend fun import(uri: Uri): String?

    /**
     * Imports [bytes] (an image downloaded from a shared page) like [import]: its path, or null if
     * they aren't an image. Nothing is left behind if it fails or the caller is cancelled.
     */
    suspend fun importBytes(bytes: ByteArray): String?

    /**
     * The uri the camera app writes a capture to (TakePicture). It's always the same file, so a
     * capture still arrives if the app was stopped while the camera was open.
     */
    fun captureUri(): Uri

    /**
     * Imports the camera's capture like [import] and deletes the capture file, whether or not it
     * imports. Returns null if there's no capture or it can't be read.
     */
    suspend fun importCapture(): String?

    /** Deletes the camera's capture file, after a cancelled capture; nothing happens if there's none. */
    suspend fun discardCapture()

    /**
     * Reads the image at [uri] as a page to send to AI (#17): rotated upright, scaled down to
     * [PAGE_MAX_EDGE_PX] and encoded as a JPEG, in memory only. Null if it can't be read as an image.
     */
    suspend fun readPage(uri: Uri): ByteArray?

    /**
     * Reads the camera's capture like [readPage] and deletes the capture file, whether or not it
     * reads. Null if there's no capture or it can't be read.
     */
    suspend fun readCapture(): ByteArray?

    /** Copies the photo at [path] to a new file beside it; returns its path, or null if there's no file. */
    suspend fun copy(path: String): String?

    /** Deletes the photo at [path]; nothing happens if there's no file. */
    suspend fun delete(path: String)

    /** Deletes the photo at [path] without waiting, for callers that can't suspend (ViewModel.onCleared). */
    fun deleteInBackground(path: String)

    /**
     * Deletes photos not in [referenced] that were last written before [olderThan]: files left by a
     * form that never saved, for example when the app was stopped while it was open.
     */
    suspend fun deleteUnreferenced(referenced: Set<String>, olderThan: Instant)

    companion object {
        /** The photos directory under the app's files directory. */
        const val DIRECTORY = "photos"

        /** The longest edge, in pixels, an imported photo is scaled down to. */
        const val MAX_EDGE_PX = 2048

        /** JPEG quality imported photos are saved at, and pages are sent at. */
        const val JPEG_QUALITY = 85

        /**
         * The longest edge, in pixels, a page sent to AI is scaled down to: legible print at a few
         * hundred KB a page.
         */
        const val PAGE_MAX_EDGE_PX = 1600
    }
}

/** [RecipePhotos] on the local file system. */
@Singleton
class FileRecipePhotos @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : RecipePhotos {

    /** Runs [deleteInBackground]; it outlives any screen. */
    private val backgroundScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val photosDir: File get() = File(context.filesDir, RecipePhotos.DIRECTORY)

    private val captureFile: File get() = File(File(context.cacheDir, CAPTURE_DIRECTORY), CAPTURE_NAME)

    override suspend fun import(uri: Uri): String? = importFrom(sourceOf(uri))

    override suspend fun importBytes(bytes: ByteArray): String? =
        importFrom(ImageDecoder.createSource(ByteBuffer.wrap(bytes)))

    override fun captureUri(): Uri {
        val file = captureFile
        file.parentFile?.mkdirs()
        return FileProvider.getUriForFile(context, "${context.packageName}$AUTHORITY_SUFFIX", file)
    }

    override suspend fun importCapture(): String? {
        val file = captureFile
        return try {
            if (file.isFile && file.length() > 0) importFrom(ImageDecoder.createSource(file)) else null
        } finally {
            // Not suspending, so it runs even when the caller was cancelled as the import finished.
            file.delete()
        }
    }

    override suspend fun discardCapture() {
        withContext(ioDispatcher) { captureFile.delete() }
    }

    override suspend fun readPage(uri: Uri): ByteArray? = readFrom(sourceOf(uri))

    override suspend fun readCapture(): ByteArray? {
        val file = captureFile
        return try {
            if (file.isFile && file.length() > 0) readFrom(ImageDecoder.createSource(file)) else null
        } finally {
            file.delete()
        }
    }

    private fun sourceOf(uri: Uri): ImageDecoder.Source = if (uri.scheme == "file") {
        ImageDecoder.createSource(File(requireNotNull(uri.path)))
    } else {
        ImageDecoder.createSource(context.contentResolver, uri)
    }

    /** Decodes [source] like [importFrom], scaled to [RecipePhotos.PAGE_MAX_EDGE_PX], into JPEG bytes. */
    private suspend fun readFrom(source: ImageDecoder.Source): ByteArray? = try {
        withContext(ioDispatcher) {
            val out = ByteArrayOutputStream()
            encodeScaled(source, RecipePhotos.PAGE_MAX_EDGE_PX, out)
            out.toByteArray()
        }
    } catch (e: IOException) {
        null
    } catch (e: SecurityException) {
        null
    }

    /**
     * Decodes [source] (applying its EXIF rotation), scales it down to [maxEdge] and writes it to
     * [out] as a JPEG, which also drops its metadata. Throws [IOException] if it can't.
     */
    private fun encodeScaled(source: ImageDecoder.Source, maxEdge: Int, out: OutputStream) {
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val width = info.size.width
            val height = info.size.height
            val longest = max(width, height)
            if (longest > maxEdge) {
                val scale = maxEdge.toDouble() / longest
                decoder.setTargetSize(
                    (width * scale).roundToInt().coerceAtLeast(1),
                    (height * scale).roundToInt().coerceAtLeast(1),
                )
            }
        }
        try {
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, RecipePhotos.JPEG_QUALITY, out)) {
                throw IOException("Couldn't encode the photo")
            }
        } finally {
            bitmap.recycle()
        }
    }

    /** Saves [source] scaled to [RecipePhotos.MAX_EDGE_PX] as a new photo file (see [encodeScaled]). */
    private suspend fun importFrom(source: ImageDecoder.Source): String? {
        val target = File(photosDir, "${UUID.randomUUID()}.jpg")
        var imported = false
        try {
            withContext(ioDispatcher) {
                target.parentFile?.mkdirs()
                target.outputStream().use { out -> encodeScaled(source, RecipePhotos.MAX_EDGE_PX, out) }
            }
            imported = true
            return target.path
        } catch (e: IOException) {
            // Not an image, or unreadable: ImageDecoder.DecodeException is an IOException.
            return null
        } catch (e: SecurityException) {
            // The picker's read grant is gone.
            return null
        } finally {
            if (!imported) withContext(NonCancellable + ioDispatcher) { target.delete() }
        }
    }

    override suspend fun copy(path: String): String? = withContext(ioDispatcher) {
        val source = File(path)
        if (!source.isFile) return@withContext null
        val name = UUID.randomUUID().toString() + source.extension.takeIf { it.isNotEmpty() }?.let { ".$it" }.orEmpty()
        source.copyTo(File(source.parentFile, name)).path
    }

    override suspend fun delete(path: String) {
        withContext(ioDispatcher) { File(path).delete() }
    }

    override fun deleteInBackground(path: String) {
        backgroundScope.launch { File(path).delete() }
    }

    override suspend fun deleteUnreferenced(referenced: Set<String>, olderThan: Instant) {
        withContext(ioDispatcher) {
            val keep = referenced.mapTo(mutableSetOf()) { File(it).absolutePath }
            photosDir.listFiles()?.forEach { file ->
                if (file.isFile && file.absolutePath !in keep && file.lastModified() < olderThan.toEpochMilli()) {
                    file.delete()
                }
            }
        }
    }

    companion object {
        /** The FileProvider authority is the package name plus this; see AndroidManifest.xml. */
        const val AUTHORITY_SUFFIX = ".photos"

        /** The camera capture's directory under the cache directory; see res/xml/photo_paths.xml. */
        const val CAPTURE_DIRECTORY = "camera"

        private const val CAPTURE_NAME = "capture.jpg"
    }
}
