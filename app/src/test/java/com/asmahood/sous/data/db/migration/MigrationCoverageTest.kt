package com.asmahood.sous.data.db.migration

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.asmahood.sous.data.db.SousDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Guards the rule in `SousDatabase`'s "Changing the schema": every version from 1 to the current
 * one has an exported schema and a migration step, and a version with no migration path fails
 * loudly instead of wiping data.
 */
@RunWith(RobolectricTestRunner::class)
class MigrationCoverageTest {

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), SousDatabase::class.java)

    private val context: Context = ApplicationProvider.getApplicationContext()

    /** The `@Database` version, as the app's builder opens it. */
    private var current = 0

    @Before
    fun readCurrentVersion() {
        val db = SousDatabase.build(context, PROBE_DB)
        try {
            current = db.openHelper.readableDatabase.version
        } finally {
            db.close()
            context.deleteDatabase(PROBE_DB)
        }
    }

    @Test
    fun `a schema is exported for every version`() {
        val exported = InstrumentationRegistry.getInstrumentation().context.assets
            .list(SousDatabase::class.java.name).orEmpty()
            .mapNotNull { it.removeSuffix(".json").toIntOrNull() }
            .toSet()

        val missing = (1..current).filterNot { it in exported }
        assertTrue("no exported schema for version(s) $missing; commit app/schemas", missing.isEmpty())
    }

    @Test
    fun `there is exactly one migration step for every version`() {
        val steps = ALL_MIGRATIONS.map { it.startVersion to it.endVersion }

        assertEquals(
            "ALL_MIGRATIONS must hold one step N to N+1 for every version, oldest first",
            (1 until current).map { it to it + 1 },
            steps,
        )
    }

    @Test
    fun `every version migrates to the current schema`() {
        for (version in 1 until current) {
            val name = "coverage-from-$version.db"
            helper.createDatabase(name, version).close()

            // Fails if a step is missing or its result doesn't match the exported current schema.
            helper.runMigrationsAndValidate(name, current, true, *ALL_MIGRATIONS).close()
        }
    }

    @Test
    fun `an upgrade without a migration fails and keeps the data`() {
        helper.createDatabase(TEST_DB, 1).use { it.insertCategory() }

        val db = SousDatabase.build(context, TEST_DB, migrations = emptyArray())
        helper.closeWhenFinished(db)
        assertThrows(IllegalStateException::class.java) { db.openHelper.writableDatabase }

        assertFileHasCategory(version = 1)
    }

    @Test
    fun `a downgrade fails and keeps the data`() {
        helper.createDatabase(TEST_DB, current).use { db ->
            db.insertCategory()
            // As a newer build would have left it.
            db.execSQL("PRAGMA user_version = ${current + 1}")
        }

        val db = SousDatabase.build(context, TEST_DB)
        helper.closeWhenFinished(db)
        assertThrows(IllegalStateException::class.java) { db.openHelper.writableDatabase }

        assertFileHasCategory(version = current + 1)
    }

    private fun SupportSQLiteDatabase.insertCategory() {
        execSQL(
            "INSERT INTO category (id, name, sort_order, default_tracking_mode, default_base_unit, default_location) " +
                "VALUES (1, 'Produce', 1, 'EXACT', 'GRAM', 'FRIDGE')",
        )
    }

    /** The file was left alone: still at [version], with the category inserted before opening. */
    private fun assertFileHasCategory(version: Int) {
        SQLiteDatabase.openDatabase(context.getDatabasePath(TEST_DB).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            assertEquals(version, db.version)
            db.rawQuery("SELECT name FROM category WHERE id = 1", null).use { cursor ->
                assertTrue("the category row was lost", cursor.moveToFirst())
                assertEquals("Produce", cursor.getString(0))
            }
        }
    }

    private companion object {
        const val TEST_DB = "coverage-test.db"
        const val PROBE_DB = "coverage-version-probe.db"
    }
}
