package com.asmahood.sous.data.backup

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.BuildConfig
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.testing.SousTestRunner
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.ZipFile
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(SousTestRunner::class)
class ExporterTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db: SousDatabase = inMemoryDatabase(dispatcher)
    private val exportedAt = Instant.parse("2026-12-19T20:00:00Z")
    private val clock = Clock.fixed(exportedAt, ZoneOffset.UTC)
    private val photosDir = File(context.filesDir, "photos")

    private val kitchen = BackupKitchen(photosDir)

    private fun TestScope.settingsStore(): DataStore<Preferences> = PreferenceDataStoreFactory.create(
        scope = backgroundScope,
        produceFile = { File(tmp.root, "settings.preferences_pb") },
    )

    private fun TestScope.exporter(settings: DataStore<Preferences> = settingsStore()) =
        RoomExporter(context, db, settings, clock, dispatcher)

    private fun target(): File = File(tmp.root, "sous-export.zip")

    private fun stagedFiles(): List<String> =
        context.cacheDir.listFiles().orEmpty().map { it.name }.filter { it.startsWith(RoomExporter.STAGING_PREFIX) }

    private fun ZipFile.text(entry: String): String = getInputStream(getEntry(entry)).use { it.readBytes().decodeToString() }

    @Before fun setUp() {
        photosDir.deleteRecursively()
    }

    @After fun tearDown() {
        db.close()
        photosDir.deleteRecursively()
    }

    @Test
    fun `a seeded kitchen exports every table, the settings, photos and Markdown`() = runTest(dispatcher) {
        kitchen.seed(db)
        val settings = settingsStore()
        settings.edit {
            it[intPreferencesKey("dinner_portions")] = 4
            it[stringSetPreferencesKey("weekend_days")] = setOf("SUNDAY", "SATURDAY")
        }
        val file = target()

        val result = exporter(settings).export(Uri.fromFile(file))

        assertEquals(ExportResult.Success(recipes = 5, photos = 1, bytes = file.length(), skippedPhotos = 0), result)
        ZipFile(file).use { zip ->
            assertEquals(
                setOf(
                    "data.json", "photos/3f2a.jpg", "recipes/chicken-curry.md", "recipes/dry-rub.md",
                    "recipes/roast-carrots.md", "recipes/honey-glaze.md", "recipes/lemon-vinaigrette.md",
                ),
                zip.entries().asSequence().map { it.name }.toSet(),
            )
            val document = ExportFormat.decode(zip.text(ExportFormat.DATA_JSON))
            assertEquals(
                ExportDocument(
                    appVersion = BuildConfig.VERSION_NAME,
                    databaseVersion = SousDatabase.VERSION,
                    exportedAt = exportedAt,
                    tables = kitchen.tables(),
                    settings = mapOf(
                        "dinner_portions" to ExportSetting.IntValue(4),
                        "weekend_days" to ExportSetting.StringSetValue(listOf("SATURDAY", "SUNDAY")),
                    ),
                ),
                document,
            )
            assertEquals(1, document.formatVersion)
            assertEquals("photos/3f2a.jpg", document.tables.recipe[0].photoPath)
            assertArrayEquals(kitchen.curryPhotoBytes, zip.getInputStream(zip.getEntry("photos/3f2a.jpg")).use { it.readBytes() })

            val curry = zip.text("recipes/chicken-curry.md")
            assertTrue(curry, curry.startsWith("# Chicken curry\n\n![Chicken curry](../photos/3f2a.jpg)\n"))
            assertTrue(curry, "- **Cuisines:** Indian" in curry)
            assertTrue(curry, "- **Tags:** Weeknight" in curry)
            assertTrue(curry, "- 500 g chicken thighs, diced" in curry)
            assertTrue(curry, "1. Brown the chicken." in curry)
            assertTrue(curry, "- **2026-11-30:** Less salt" in curry)
            assertTrue(zip.text("recipes/dry-rub.md").startsWith("# Dry rub\n"))
        }
        assertEquals(emptyList<String>(), stagedFiles())
    }

    @Test
    fun `only photos a recipe points at are exported`() = runTest(dispatcher) {
        kitchen.seed(db)
        File(photosDir, "left-behind.jpg").writeBytes(byteArrayOf(1, 2))
        val file = target()

        exporter().export(Uri.fromFile(file))

        ZipFile(file).use { zip ->
            assertEquals(
                listOf("photos/3f2a.jpg"),
                zip.entries().asSequence().map { it.name }.filter { it.startsWith("photos/") }.toList(),
            )
        }
    }

    @Test
    fun `an unreadable photo is skipped and counted, and its recipe exports without one`() = runTest(dispatcher) {
        kitchen.seed(db)
        val missing = File(photosDir, "gone.jpg")
        db.recipeDao().update(kitchen.recipes[1].copy(photoPath = missing.path))
        val file = target()

        val result = exporter().export(Uri.fromFile(file))

        assertEquals(ExportResult.Success(recipes = 5, photos = 1, bytes = file.length(), skippedPhotos = 1), result)
        ZipFile(file).use { zip ->
            assertNull(zip.getEntry("photos/gone.jpg"))
            assertTrue(zip.getEntry("photos/3f2a.jpg") != null)
            val rows = ExportFormat.decode(zip.text(ExportFormat.DATA_JSON)).tables.recipe
            assertEquals(listOf("photos/3f2a.jpg", null, null, null, null), rows.map { it.photoPath })
            assertFalse("../photos/" in zip.text("recipes/dry-rub.md"))
        }
    }

    @Test
    fun `exporting changes no data`() = runTest(dispatcher) {
        kitchen.seed(db)
        val before = kitchen.snapshot(db)
        val photosBefore = photosDir.listFiles().orEmpty().associate { it.name to it.readBytes().toList() }

        exporter().export(Uri.fromFile(target()))

        assertEquals(before, kitchen.snapshot(db))
        assertEquals(photosBefore, photosDir.listFiles().orEmpty().associate { it.name to it.readBytes().toList() })
    }

    @Test
    fun `an empty database exports empty tables`() = runTest(dispatcher) {
        val file = target()

        val result = exporter().export(Uri.fromFile(file))

        assertEquals(ExportResult.Success(recipes = 0, photos = 0, bytes = file.length(), skippedPhotos = 0), result)
        ZipFile(file).use { zip ->
            assertEquals(listOf("data.json"), zip.entries().asSequence().map { it.name }.toList())
            val document = ExportFormat.decode(zip.text(ExportFormat.DATA_JSON))
            assertTrue(document.tables.recipe.isEmpty())
            assertTrue(document.tables.category.isEmpty())
            assertEquals(emptyMap<String, ExportSetting>(), document.settings)
        }
    }

    @Test
    fun `a target that can't be opened fails and leaves no staged file`() = runTest(dispatcher) {
        kitchen.seed(db)
        val unreachable = File(tmp.root, "no/such/dir/sous-export.zip")

        val result = exporter().export(Uri.fromFile(unreachable))

        assertEquals(ExportResult.Failed(ExportResult.Reason.CantOpenTarget), result)
        assertFalse(unreachable.exists())
        assertEquals(emptyList<String>(), stagedFiles())
    }
}
