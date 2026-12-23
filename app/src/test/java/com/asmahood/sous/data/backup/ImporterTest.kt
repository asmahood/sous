package com.asmahood.sous.data.backup

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.CategoryEntity
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.seed.SeedDatabase
import com.asmahood.sous.data.seed.SeedMerger
import com.asmahood.sous.data.seed.TestSeed
import com.asmahood.sous.data.settings.OfflineSettingsRepository
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.notifications.digest.FakeDigestScheduler
import com.asmahood.sous.notifications.nudge.FakeNudgeScheduler
import com.asmahood.sous.notifications.timer.FakeCookTimerScheduler
import com.asmahood.sous.notifications.timer.FakeCookTimerStore
import com.asmahood.sous.testing.SousTestRunner
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(SousTestRunner::class)
class ImporterTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db: SousDatabase = inMemoryDatabase(dispatcher)
    private val exportedAt = Instant.parse("2026-12-19T20:00:00Z")
    private val clock = Clock.fixed(exportedAt, ZoneOffset.UTC)
    private val photosDir = File(context.filesDir, "photos")
    private val newPhotosDir = File(context.filesDir, "photos-new")
    private val oldPhotosDir = File(context.filesDir, "photos-old")
    private val swapMarker = File(context.filesDir, "photos-swap")
    private val kitchen = BackupKitchen(photosDir)

    private val digest = FakeDigestScheduler()
    private val nudge = FakeNudgeScheduler()
    private val timerStore = FakeCookTimerStore()
    private val timers = FakeCookTimerScheduler(timerStore, clock)

    private var settingsStore: DataStore<Preferences>? = null

    /** One per test: DataStore allows only one instance per file. */
    private fun TestScope.settings(): DataStore<Preferences> = settingsStore ?: PreferenceDataStoreFactory.create(
        scope = backgroundScope,
        produceFile = { File(tmp.root, "settings.preferences_pb") },
    ).also { settingsStore = it }

    private fun TestScope.importer(
        settings: DataStore<Preferences> = settings(),
        renamer: FileRenamer = FileRenamer { from, to -> from.renameTo(to) },
    ): RoomImporter {
        val seed = TestSeed(version = SEED_VERSION).cuisine("Thai").writeTo(File(tmp.root, "seed.db"))
        val merger = SeedMerger(db, SeedDatabase { seed }, OfflineSettingsRepository(settings()))
        return RoomImporter(context, db, settings, merger, digest, nudge, timerStore, timers, dispatcher, renamer)
    }

    /** The kitchen, its photo and some settings, as the user has them before an import. */
    private suspend fun TestScope.seedEverything() {
        kitchen.seed(db)
        settings().edit {
            it[intPreferencesKey("dinner_portions")] = 4
            it[stringSetPreferencesKey("weekend_days")] = setOf("SATURDAY", "SUNDAY")
            it[intPreferencesKey("applied_seed_version")] = SEED_VERSION
        }
    }

    /** An export of whatever is in the database, photos and settings now. */
    private suspend fun TestScope.export(): File {
        val file = File(tmp.root, "export-${System.nanoTime()}.zip")
        val result = RoomExporter(context, db, settings(), clock, dispatcher).export(Uri.fromFile(file))
        assertTrue(result.toString(), result is ExportResult.Success)
        return file
    }

    /** A different kitchen: what an import replaces. */
    private suspend fun TestScope.replaceWithOtherKitchen() {
        db.clearAllTables()
        db.categoryDao().insertAll(
            listOf(CategoryEntity(7, "Other", 0, TrackingMode.EXACT, BaseUnit.EACH, Location.PANTRY, null, null, null)),
        )
        photosDir.deleteRecursively()
        photosDir.mkdirs()
        File(photosDir, "other.jpg").writeBytes(byteArrayOf(9, 9))
        settings().edit {
            it.clear()
            it[intPreferencesKey("dinner_portions")] = 2
            it[stringPreferencesKey("only_here")] = "x"
        }
    }

    private class State(val tables: List<List<Any>>, val photos: Map<String, List<Byte>>, val settings: Map<*, *>)

    private suspend fun TestScope.state() = State(
        tables = kitchen.snapshot(db),
        photos = photos(),
        settings = settings().data.first().asMap(),
    )

    private fun photos(): Map<String, List<Byte>> =
        photosDir.listFiles().orEmpty().associate { it.name to it.readBytes().toList() }

    private fun assertSameState(expected: State, actual: State) {
        assertEquals(expected.tables, actual.tables)
        assertEquals(expected.photos, actual.photos)
        assertEquals(expected.settings, actual.settings)
    }

    private fun stagingDirs(): List<String> =
        context.cacheDir.listFiles().orEmpty().map { it.name }.filter { it.startsWith(RoomImporter.STAGING_PREFIX) }

    private fun assertNoLeftovers() {
        assertEquals(emptyList<String>(), stagingDirs())
        assertFalse(newPhotosDir.exists())
        assertFalse(oldPhotosDir.exists())
        assertFalse(swapMarker.exists())
    }

    private fun cleanFiles() {
        listOf(photosDir, newPhotosDir, oldPhotosDir, swapMarker).forEach { it.deleteRecursively() }
        context.cacheDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    @Before fun setUp() = cleanFiles()

    @After fun tearDown() {
        db.close()
        cleanFiles()
    }

    // -----------------------------------------------------------------------------------------
    // Round trip

    @Test
    fun `export then import gives back identical tables, photos and settings`() = runTest(dispatcher) {
        seedEverything()
        val original = state()
        val file = export()
        replaceWithOtherKitchen()
        timerStore.add("Rice", 600, exportedAt.plusSeconds(600))
        val importer = importer()

        val validation = importer.validate(Uri.fromFile(file))

        assertTrue(validation.toString(), validation is ImportValidation.Valid)
        validation as ImportValidation.Valid
        assertEquals(ImportSummary(recipes = 5, inventoryItems = 2, meals = 2, exportedAt = exportedAt), validation.summary)

        val result = importer.replaceAll(validation.import)

        assertEquals(ImportResult.Success(recipes = 5, photos = 1), result)
        assertSameState(original, state())
        assertArrayEquals(kitchen.curryPhotoBytes, kitchen.curryPhoto.readBytes())
        assertNoLeftovers()
    }

    @Test
    fun `snacks, desserts, their dishes and servings round-trip (#368)`() = runTest(dispatcher) {
        seedEverything()
        kitchen.seedSnacks(db)
        val original = state()
        val file = export()
        replaceWithOtherKitchen()
        val importer = importer()

        val validation = importer.validate(Uri.fromFile(file))

        assertTrue(validation.toString(), validation is ImportValidation.Valid)
        validation as ImportValidation.Valid
        assertEquals(ImportSummary(recipes = 7, inventoryItems = 3, meals = 3, exportedAt = exportedAt), validation.summary)
        assertEquals(ImportResult.Success(recipes = 7, photos = 1), importer.replaceAll(validation.import))
        assertSameState(original, state())
    }

    @Test
    fun `sauces, what a recipe comes with, trials and dish marinate times round-trip (#387)`() = runTest(dispatcher) {
        seedEverything()
        kitchen.seedSauces(db)
        val original = state()
        val file = export()
        replaceWithOtherKitchen()
        val importer = importer()

        val validation = importer.validate(Uri.fromFile(file)) as ImportValidation.Valid
        assertEquals(ImportResult.Success(recipes = 9, photos = 1), importer.replaceAll(validation.import))

        assertSameState(original, state())
        assertEquals(107L, db.recipeDao().getById(108)?.defaultSeasoningId)
        assertEquals(103L, db.recipeDao().getById(102)?.defaultSeasoningId)
        assertEquals(LibraryStatus.TRIAL, db.recipeDao().getById(109)?.libraryStatus)
        assertEquals(LibraryStatus.DISCARDED, db.recipeDao().getById(110)?.libraryStatus)
        assertEquals(2.0, db.recipeDao().getById(100)?.marinateMinHours)
    }

    @Test
    fun `a comes-with of the wrong type is dropped on import`() = runTest(dispatcher) {
        seedEverything()
        kitchen.seedSauces(db)
        val file = rewriteTables(export()) { t ->
            // The glazed carrots coming with a dressing, and the wings with a recipe not in the file.
            t.copy(
                recipe = t.recipe.map {
                    when (it.id) {
                        102L -> it.copy(defaultSeasoningId = 104)
                        108L -> it.copy(defaultSeasoningId = 999)
                        else -> it
                    }
                },
            )
        }
        val importer = importer()

        importer.replaceAll((importer.validate(Uri.fromFile(file)) as ImportValidation.Valid).import)

        assertNull(db.recipeDao().getById(102)?.defaultSeasoningId)
        assertNull(db.recipeDao().getById(108)?.defaultSeasoningId)
    }

    @Test
    fun `a file from before version 7 gets marinate times moved onto marinated mains`() = runTest(dispatcher) {
        seedEverything()
        val exported = rewriteTables(export()) { t ->
            // The curry has no time of its own; the only marinade suiting chicken has 3 to 8 hours.
            val marinade = t.recipe.single { it.id == 101L }.copy(
                id = 111, name = "Yogurt marinade", type = "MARINADE", marinateMinHours = 3.0, marinateMaxHours = 8.0,
            )
            t.copy(
                recipe = t.recipe.map { if (it.id == 100L) it.copy(marinateMinHours = null, marinateMaxHours = null) else it } + marinade,
                recipeSuits = t.recipeSuits + RecipeSuitsRow(111, "CHICKEN"),
            )
        }
        val old = rewrite(exported) {
            it.replaceFirst("\"databaseVersion\": ${SousDatabase.VERSION}", "\"databaseVersion\": 6")
        }
        val importer = importer()

        importer.replaceAll((importer.validate(Uri.fromFile(old)) as ImportValidation.Valid).import)

        assertEquals(3.0, db.recipeDao().getById(100)?.marinateMinHours)
        assertEquals(8.0, db.recipeDao().getById(100)?.marinateMaxHours)
        assertEquals(3.0, db.recipeDao().getById(111)?.marinateMinHours)
    }

    @Test
    fun `a current file's marinate times are imported as they are`() = runTest(dispatcher) {
        seedEverything()
        val file = rewriteTables(export()) { t ->
            val marinade = t.recipe.single { it.id == 101L }.copy(id = 111, name = "Yogurt marinade", type = "MARINADE", marinateMinHours = 3.0)
            t.copy(
                recipe = t.recipe.map { if (it.id == 100L) it.copy(marinateMinHours = null, marinateMaxHours = null) else it } + marinade,
                recipeSuits = t.recipeSuits + RecipeSuitsRow(111, "CHICKEN"),
            )
        }
        val importer = importer()

        importer.replaceAll((importer.validate(Uri.fromFile(file)) as ImportValidation.Valid).import)

        assertNull(db.recipeDao().getById(100)?.marinateMinHours)
    }

    @Test
    fun `an import rebuilds the search index, cancels timers and reschedules the digest and nudge`() = runTest(dispatcher) {
        seedEverything()
        val file = export()
        replaceWithOtherKitchen()
        val timer = timerStore.add("Rice", 600, exportedAt.plusSeconds(600))
        val importer = importer()
        val valid = importer.validate(Uri.fromFile(file)) as ImportValidation.Valid

        importer.replaceAll(valid.import)

        val search = db.ingredientSearchDao().row(10)
        assertNotNull(search)
        assertEquals("Chicken thigh", search!!.name)
        assertEquals("chicken thigh", search.aliases)
        assertEquals(listOf(timer.id), timers.cancelled)
        assertEquals(emptyList<Any>(), timerStore.all())
        assertEquals(1, digest.reschedules)
        assertEquals(1, nudge.reschedules)
    }

    @Test
    fun `a file from an older seed gets the bundled seed merged`() = runTest(dispatcher) {
        seedEverything()
        settings().edit { it.remove(intPreferencesKey("applied_seed_version")) }
        val file = export()
        val importer = importer()
        val valid = importer.validate(Uri.fromFile(file)) as ImportValidation.Valid

        importer.replaceAll(valid.import)

        assertTrue(db.backupDao().cuisine().any { it.name == "Thai" })
        assertEquals(SEED_VERSION, settings().data.first()[intPreferencesKey("applied_seed_version")])
    }

    @Test
    fun `discarding a valid import removes its staging and changes nothing`() = runTest(dispatcher) {
        seedEverything()
        val file = export()
        val before = state()
        val importer = importer()
        val valid = importer.validate(Uri.fromFile(file)) as ImportValidation.Valid
        assertEquals(1, stagingDirs().size)

        importer.discard(valid.import)

        assertSameState(before, state())
        assertNoLeftovers()
    }

    // -----------------------------------------------------------------------------------------
    // Rejections: each leaves the database, photos and settings untouched

    private suspend fun TestScope.assertRejected(
        expected: ImportValidation.Reason,
        file: (exported: File) -> File,
    ) {
        seedEverything()
        val candidate = file(export())
        val before = state()

        val validation = importer().validate(Uri.fromFile(candidate))

        assertTrue(validation.toString(), validation is ImportValidation.Invalid)
        assertEquals(expected, (validation as ImportValidation.Invalid).reason)
        assertSameState(before, state())
        assertNoLeftovers()
    }

    /** [exported] with its data.json changed by [edit] and its other entries filtered by [keep]. */
    private fun rewrite(exported: File, keep: (String) -> Boolean = { true }, edit: (String) -> String = { it }): File {
        val out = File(tmp.root, "rewritten-${System.nanoTime()}.zip")
        ZipFile(exported).use { zip ->
            ZipOutputStream(out.outputStream()).use { zipOut ->
                for (entry in zip.entries()) {
                    if (!keep(entry.name)) continue
                    var bytes = zip.getInputStream(entry).use { it.readBytes() }
                    if (entry.name == ExportFormat.DATA_JSON) bytes = edit(bytes.decodeToString()).toByteArray()
                    zipOut.putNextEntry(ZipEntry(entry.name))
                    zipOut.write(bytes)
                    zipOut.closeEntry()
                }
            }
        }
        return out
    }

    private fun rewriteTables(exported: File, change: (ExportTables) -> ExportTables): File = rewrite(exported) { text ->
        val document = ExportFormat.decode(text)
        ExportFormat.encode(document.copy(tables = change(document.tables)))
    }

    @Test
    fun `a file that isn't a zip is not an export`() = runTest(dispatcher) {
        assertRejected(ImportValidation.Reason.NotAnExport) {
            File(tmp.root, "notes.txt").apply { writeText("shopping list") }
        }
    }

    @Test
    fun `a zip without data json is not an export`() = runTest(dispatcher) {
        assertRejected(ImportValidation.Reason.NotAnExport) { exported ->
            rewrite(exported, keep = { it != ExportFormat.DATA_JSON })
        }
    }

    @Test
    fun `a truncated zip is corrupt`() = runTest(dispatcher) {
        assertRejected(ImportValidation.Reason.Corrupt) { exported ->
            val bytes = exported.readBytes()
            File(tmp.root, "truncated.zip").apply { writeBytes(bytes.copyOf(bytes.size / 2)) }
        }
    }

    @Test
    fun `unreadable json is corrupt`() = runTest(dispatcher) {
        assertRejected(ImportValidation.Reason.Corrupt) { exported -> rewrite(exported) { it.dropLast(20) } }
    }

    @Test
    fun `a newer format version is rejected as newer, even with tables this version can't read`() = runTest(dispatcher) {
        assertRejected(ImportValidation.Reason.NewerVersion) { exported ->
            rewrite(exported) {
                it.replaceFirst("\"formatVersion\": 1", "\"formatVersion\": 2")
                    .replaceFirst("\"tables\": {", "\"tables\": { \"future_table\": [],")
            }
        }
    }

    @Test
    fun `a newer database version is rejected as newer`() = runTest(dispatcher) {
        assertRejected(ImportValidation.Reason.NewerVersion) { exported ->
            rewrite(exported) {
                it.replaceFirst(
                    "\"databaseVersion\": ${SousDatabase.VERSION}",
                    "\"databaseVersion\": ${SousDatabase.VERSION + 1}",
                )
            }
        }
    }

    @Test
    fun `a dangling foreign key is corrupt`() = runTest(dispatcher) {
        assertRejected(ImportValidation.Reason.Corrupt) { exported ->
            rewriteTables(exported) { t ->
                t.copy(recipeIngredient = t.recipeIngredient.map { it.copy(ingredientId = 999) })
            }
        }
    }

    @Test
    fun `a nullable foreign key pointing at no row is corrupt`() = runTest(dispatcher) {
        assertRejected(ImportValidation.Reason.Corrupt) { exported ->
            rewriteTables(exported) { t -> t.copy(mealDish = t.mealDish.map { it.copy(recipeId = 999) }) }
        }
    }

    @Test
    fun `a seasoning dish going with no dish of its meal is corrupt`() = runTest(dispatcher) {
        assertRejected(ImportValidation.Reason.Corrupt) { exported ->
            rewriteTables(exported) { t -> t.copy(mealDish = t.mealDish.map { it.copy(forDishId = 999) }) }
        }
    }

    @Test
    fun `a repeated primary key is corrupt`() = runTest(dispatcher) {
        assertRejected(ImportValidation.Reason.Corrupt) { exported ->
            rewriteTables(exported) { t -> t.copy(tag = t.tag + t.tag[0].copy(name = "Other")) }
        }
    }

    @Test
    fun `a repeated unique name is corrupt`() = runTest(dispatcher) {
        assertRejected(ImportValidation.Reason.Corrupt) { exported ->
            rewriteTables(exported) { t -> t.copy(cuisine = t.cuisine + t.cuisine[0].copy(id = 50)) }
        }
    }

    @Test
    fun `an unknown enum name is corrupt`() = runTest(dispatcher) {
        assertRejected(ImportValidation.Reason.Corrupt) { exported ->
            rewriteTables(exported) { t -> t.copy(recipe = t.recipe.map { it.copy(type = "SOUFFLE") }) }
        }
    }

    @Test
    fun `a recipe photo missing from the file is corrupt`() = runTest(dispatcher) {
        assertRejected(ImportValidation.Reason.Corrupt) { exported ->
            rewrite(exported, keep = { !it.startsWith(ExportFormat.PHOTOS_DIR) })
        }
    }

    @Test
    fun `a photo entry outside the photos folder is corrupt`() = runTest(dispatcher) {
        assertRejected(ImportValidation.Reason.Corrupt) { exported ->
            val out = rewrite(exported)
            // Re-zip with an extra entry that would escape the photos directory.
            val withSlip = File(tmp.root, "slip.zip")
            ZipFile(out).use { zip ->
                ZipOutputStream(withSlip.outputStream()).use { zipOut ->
                    for (entry in zip.entries()) {
                        zipOut.putNextEntry(ZipEntry(entry.name))
                        zip.getInputStream(entry).use { it.copyTo(zipOut) }
                        zipOut.closeEntry()
                    }
                    zipOut.putNextEntry(ZipEntry("photos/../../escape.jpg"))
                    zipOut.write(byteArrayOf(1))
                    zipOut.closeEntry()
                }
            }
            withSlip
        }
        assertFalse(File(context.filesDir, "escape.jpg").exists())
    }

    @Test
    fun `a document that can't be opened is reported as such`() = runTest(dispatcher) {
        assertRejected(ImportValidation.Reason.CantOpen) { File(tmp.root, "no/such/export.zip") }
    }

    // -----------------------------------------------------------------------------------------
    // Failures while replacing

    @Test
    fun `a transaction that fails rolls back and keeps the old photos and settings`() = runTest(dispatcher) {
        seedEverything()
        val file = export()
        replaceWithOtherKitchen()
        val before = state()
        val importer = importer()
        val valid = importer.validate(Uri.fromFile(file)) as ImportValidation.Valid
        // Rows the checks would have refused, so the database's own foreign key check fails mid-insert.
        val document = ZipFile(file).use { zip ->
            ExportFormat.decode(zip.getInputStream(zip.getEntry(ExportFormat.DATA_JSON)).readBytes().decodeToString())
        }
        val broken = document.tables.copy(recipeStep = document.tables.recipeStep.map { it.copy(recipeId = 999) })
        val import = ValidatedImport(
            valid.import.staging,
            broken.toImportRows(photosDir),
            valid.import.settings,
            valid.import.photoNames,
        )

        val result = importer.replaceAll(import)

        assertTrue(result.toString(), result is ImportResult.Failed)
        assertEquals(ImportResult.Reason.WriteFailed, (result as ImportResult.Failed).reason)
        assertSameState(before, state())
        assertNoLeftovers()
        assertEquals(0, digest.reschedules)
    }

    @Test
    fun `settings that can't be written are reported, with the data imported`() = runTest(dispatcher) {
        seedEverything()
        val original = state()
        val file = export()
        replaceWithOtherKitchen()
        // So the seed merge after the import has nothing to add.
        settings().edit { it[intPreferencesKey("applied_seed_version")] = SEED_VERSION }
        val settingsBefore = settings().data.first().asMap()
        val failingSettings = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = settings().data
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                throw IOException("disk full")
        }
        val importer = importer(settings = failingSettings)
        val valid = importer.validate(Uri.fromFile(file)) as ImportValidation.Valid

        val result = importer.replaceAll(valid.import)

        assertEquals(ImportResult.Success(recipes = 5, photos = 1, settingsRestored = false), result)
        assertEquals(original.tables, kitchen.snapshot(db))
        assertEquals(original.photos, photos())
        assertEquals(settingsBefore, settings().data.first().asMap())
    }

    @Test
    fun `photos that can't be moved into place keep the old ones, and the next start finishes the swap`() =
        runTest(dispatcher) {
            seedEverything()
            val original = state()
            val file = export()
            replaceWithOtherKitchen()
            val oldPhotos = photos()
            val failing = importer(renamer = { from, to -> if (from == newPhotosDir) false else from.renameTo(to) })
            val valid = failing.validate(Uri.fromFile(file)) as ImportValidation.Valid

            val result = failing.replaceAll(valid.import)

            assertEquals(ImportResult.Success(recipes = 5, photos = 1, photosRestored = false), result)
            assertEquals(original.tables, kitchen.snapshot(db))
            assertEquals(original.settings, settings().data.first().asMap())
            assertEquals(oldPhotos, photos())
            assertTrue(newPhotosDir.exists())
            assertTrue(swapMarker.exists())

            importer().recover()

            assertEquals(original.photos, photos())
            assertNoLeftovers()
        }

    // -----------------------------------------------------------------------------------------
    // Recovery at start

    @Test
    fun `recovery after a crash before the commit keeps the photos and adds only missing ones`() = runTest(dispatcher) {
        photosDir.mkdirs()
        File(photosDir, "a.jpg").writeBytes(byteArrayOf(1))
        newPhotosDir.mkdirs()
        File(newPhotosDir, "a.jpg").writeBytes(byteArrayOf(2))
        File(newPhotosDir, "b.jpg").writeBytes(byteArrayOf(3))
        File(context.cacheDir, "${RoomImporter.STAGING_PREFIX}left").mkdirs()

        importer().recover()

        assertEquals(mapOf("a.jpg" to listOf<Byte>(1), "b.jpg" to listOf<Byte>(3)), photos())
        assertNoLeftovers()
    }

    @Test
    fun `recovery after a crash between the two renames finishes the swap`() = runTest(dispatcher) {
        oldPhotosDir.mkdirs()
        File(oldPhotosDir, "old.jpg").writeBytes(byteArrayOf(1))
        newPhotosDir.mkdirs()
        File(newPhotosDir, "new.jpg").writeBytes(byteArrayOf(2))
        swapMarker.createNewFile()

        importer().recover()

        assertEquals(mapOf("new.jpg" to listOf<Byte>(2)), photos())
        assertNoLeftovers()
    }

    @Test
    fun `recovery after a finished swap only removes the old photos`() = runTest(dispatcher) {
        photosDir.mkdirs()
        File(photosDir, "new.jpg").writeBytes(byteArrayOf(2))
        oldPhotosDir.mkdirs()
        File(oldPhotosDir, "old.jpg").writeBytes(byteArrayOf(1))
        swapMarker.createNewFile()

        importer().recover()

        assertEquals(mapOf("new.jpg" to listOf<Byte>(2)), photos())
        assertNoLeftovers()
    }

    private companion object {
        const val SEED_VERSION = 1
    }
}
