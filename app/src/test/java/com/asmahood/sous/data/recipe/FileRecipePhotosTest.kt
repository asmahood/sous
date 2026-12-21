package com.asmahood.sous.data.recipe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.testing.SousTestRunner
import java.io.File
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

@RunWith(SousTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalCoroutinesApi::class)
class FileRecipePhotosTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dispatcher = StandardTestDispatcher()
    private val photos = FileRecipePhotos(context, dispatcher)
    private val photosDir = File(context.filesDir, RecipePhotos.DIRECTORY)
    private val captureFile = File(File(context.cacheDir, FileRecipePhotos.CAPTURE_DIRECTORY), "capture.jpg")

    @After
    fun tearDown() {
        photosDir.deleteRecursively()
        captureFile.delete()
    }

    /** A PNG of [width] x [height] in the cache directory. */
    private fun image(width: Int, height: Int, name: String = "source.png"): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.RED)
        val file = File(context.cacheDir, name)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    private fun bounds(path: String): Pair<Int, Int> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        return options.outWidth to options.outHeight
    }

    private fun photoFiles(): List<File> = photosDir.listFiles()?.toList().orEmpty()

    @Test
    fun `import saves a JPEG in the photos directory`() = runTest(dispatcher) {
        val path = photos.import(Uri.fromFile(image(400, 300)))

        assertNotNull(path)
        val file = File(path!!)
        assertEquals(photosDir, file.parentFile)
        assertEquals("jpg", file.extension)
        assertEquals(400 to 300, bounds(path))
        val header = file.readBytes().take(2)
        assertEquals(listOf(0xFF.toByte(), 0xD8.toByte()), header)
    }

    @Test
    fun `import scales a large photo down to the longest edge allowed`() = runTest(dispatcher) {
        val path = photos.import(Uri.fromFile(image(3000, 1500)))!!

        assertEquals(RecipePhotos.MAX_EDGE_PX to RecipePhotos.MAX_EDGE_PX / 2, bounds(path))
    }

    @Test
    fun `import of something that isn't an image returns null and leaves nothing`() = runTest(dispatcher) {
        val notImage = File(context.cacheDir, "notes.txt").apply { writeText("not a photo") }

        assertNull(photos.import(Uri.fromFile(notImage)))
        assertTrue(photoFiles().isEmpty())
    }

    @Test
    fun `importing bytes saves a JPEG in the photos directory`() = runTest(dispatcher) {
        val path = photos.importBytes(image(300, 200).readBytes())

        assertNotNull(path)
        assertEquals(photosDir, File(path!!).parentFile)
        assertEquals(300 to 200, bounds(path))
    }

    @Test
    fun `importing bytes that aren't an image returns null and leaves nothing`() = runTest(dispatcher) {
        assertNull(photos.importBytes("not a photo".toByteArray()))
        assertTrue(photoFiles().isEmpty())
    }

    @Test
    fun `each import is a new file`() = runTest(dispatcher) {
        val source = Uri.fromFile(image(10, 10))

        val first = photos.import(source)
        val second = photos.import(source)

        assertFalse(first == second)
        assertEquals(2, photoFiles().size)
    }

    @Test
    fun `the capture uri is a content uri for the capture file`() {
        val uri = photos.captureUri()

        assertEquals("content", uri.scheme)
        assertEquals("${context.packageName}${FileRecipePhotos.AUTHORITY_SUFFIX}", uri.authority)
        assertTrue(captureFile.parentFile!!.isDirectory)
    }

    @Test
    fun `importing the capture imports it and deletes the capture file`() = runTest(dispatcher) {
        captureFile.parentFile!!.mkdirs()
        image(200, 100).copyTo(captureFile)

        val path = photos.importCapture()

        assertNotNull(path)
        assertEquals(200 to 100, bounds(path!!))
        assertFalse(captureFile.exists())
    }

    @Test
    fun `a capture that can't be read is deleted too`() = runTest(dispatcher) {
        captureFile.parentFile!!.mkdirs()
        captureFile.writeText("half a photo")

        assertNull(photos.importCapture())
        assertFalse(captureFile.exists())
        assertTrue(photoFiles().isEmpty())
    }

    @Test
    fun `importing when there's no capture returns null`() = runTest(dispatcher) {
        assertNull(photos.importCapture())
    }

    @Test
    fun `discarding the capture deletes it`() = runTest(dispatcher) {
        captureFile.parentFile!!.mkdirs()
        captureFile.writeText("cancelled")

        photos.discardCapture()

        assertFalse(captureFile.exists())
    }

    @Test
    fun `deleting a photo in the background deletes it once its work runs`() = runTest(dispatcher) {
        val path = photos.import(Uri.fromFile(image(10, 10)))!!

        photos.deleteInBackground(path)
        assertTrue(File(path).exists())
        advanceUntilIdle()

        assertFalse(File(path).exists())
    }

    @Test
    fun `deleting unreferenced photos keeps referenced and recent ones`() = runTest(dispatcher) {
        photosDir.mkdirs()
        val now = Instant.parse("2026-12-07T12:00:00Z")
        val old = now.minusSeconds(3 * 86_400).toEpochMilli()
        val referenced = File(photosDir, "saved.jpg").apply { writeText("x"); setLastModified(old) }
        val orphan = File(photosDir, "orphan.jpg").apply { writeText("x"); setLastModified(old) }
        val recent = File(photosDir, "recent.jpg").apply { writeText("x"); setLastModified(now.toEpochMilli()) }

        photos.deleteUnreferenced(setOf(referenced.path), olderThan = now.minusSeconds(86_400))

        assertTrue(referenced.exists())
        assertFalse(orphan.exists())
        assertTrue(recent.exists())
    }

    @Test
    fun `deleting unreferenced photos with no photos directory does nothing`() = runTest(dispatcher) {
        photos.deleteUnreferenced(emptySet(), olderThan = Instant.now())

        assertFalse(photosDir.exists())
    }

    @Test
    fun `a page is read as a JPEG scaled to the page edge, and nothing is saved`() = runTest(dispatcher) {
        val bytes = photos.readPage(Uri.fromFile(image(1000, 4000)))!!

        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        assertEquals(RecipePhotos.PAGE_MAX_EDGE_PX / 4 to RecipePhotos.PAGE_MAX_EDGE_PX, options.outWidth to options.outHeight)
        assertEquals(listOf(0xFF.toByte(), 0xD8.toByte()), bytes.take(2))
        assertTrue(photoFiles().isEmpty())
    }

    @Test
    fun `a page that isn't an image reads as null`() = runTest(dispatcher) {
        val file = File(context.cacheDir, "not-an-image.txt").apply { writeText("hello") }

        assertNull(photos.readPage(Uri.fromFile(file)))
    }

    @Test
    fun `a captured page is read and the capture deleted`() = runTest(dispatcher) {
        captureFile.parentFile?.mkdirs()
        image(800, 600).copyTo(captureFile, overwrite = true)

        assertNotNull(photos.readCapture())
        assertFalse(captureFile.exists())
        assertNull(photos.readCapture())
    }
}
