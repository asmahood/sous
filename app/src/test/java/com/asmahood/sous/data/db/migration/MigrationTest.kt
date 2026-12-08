package com.asmahood.sous.data.db.migration

import android.content.Context
import android.database.Cursor
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.asmahood.sous.data.db.Converters
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Migrating a version 1 database: nothing is lost, and events no longer lose their item when it is deleted. */
@RunWith(RobolectricTestRunner::class)
class MigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), SousDatabase::class.java)

    private val context: Context = ApplicationProvider.getApplicationContext()

    /** A batch deleted before the migration; its DISCARD event lost its item id but has the snapshot. */
    private val deletedSnapshot = InventoryItem(
        id = 4,
        kind = InventoryKind.INGREDIENT,
        ingredientId = 1,
        location = Location.FRIDGE,
        amount = 250.0,
        useBy = LocalDate.of(2026, 12, 1),
        addedAt = Instant.parse("2026-11-20T10:00:00Z"),
    )

    /** Creates the version 1 database and returns its inventory items and events, as [rows] reads them. */
    private fun createVersion1(): Pair<List<Map<String, Any?>>, List<Map<String, Any?>>> =
        helper.createDatabase(TEST_DB, 1).use { db ->
            db.execSQL(
                "INSERT INTO category (id, name, sort_order, default_tracking_mode, default_base_unit, default_location) " +
                    "VALUES (1, 'Produce', 1, 'EXACT', 'GRAM', 'FRIDGE')",
            )
            db.execSQL(
                "INSERT INTO ingredient (id, name, category_id, tracking_mode, base_unit, usual_location, never_expires, " +
                    "shelf_life_source, user_modified) VALUES (1, 'Chicken thigh', 1, 'EXACT', 'GRAM', 'FRIDGE', 0, 'FOODKEEPER', 0)",
            )
            db.execSQL("INSERT INTO meal (id, status, portions, rating_dismissed, created_at) VALUES (1, 'COOKED', 4, 0, 0)")
            db.execSQL(
                "INSERT INTO inventory_item (id, kind, ingredient_id, location, amount, use_by, use_by_user_set, added_at, " +
                    "frozen_at) VALUES (1, 'INGREDIENT', 1, 'FREEZER', 500.0, 20700, 1, 1000, 2000)",
            )
            db.execSQL(
                "INSERT INTO inventory_item (id, kind, ingredient_id, location, level, use_by_user_set, added_at, opened_at) " +
                    "VALUES (2, 'INGREDIENT', 1, 'PANTRY', 'LOW', 0, 1000, 3000)",
            )
            db.execSQL(
                "INSERT INTO inventory_item (id, kind, meal_id, name, location, amount, use_by, use_by_user_set, added_at) " +
                    "VALUES (3, 'LEFTOVER', 1, 'Chili', 'FRIDGE', 2.0, 20600, 0, 1000)",
            )
            event(db, id = 1, type = EventType.ADD, itemId = 1, extra = "amount_delta = 500.0, location_to = 'FRIDGE'")
            event(db, id = 2, type = EventType.ADD, itemId = 2, extra = "level_after = 'LOW', location_to = 'PANTRY'")
            event(db, id = 3, type = EventType.MOVE, itemId = 1, extra = "location_from = 'FRIDGE', location_to = 'FREEZER'")
            db.execSQL(
                "INSERT INTO inventory_event (id, occurred_at, type, inventory_item_id, ingredient_id, amount_delta, " +
                    "discard_reason, was_use_soon, item_snapshot, action_id) VALUES (4, 5000, 'DISCARD', NULL, 1, -250.0, " +
                    "'SPOILED', 1, ?, 'action-4')",
                arrayOf<Any?>(Converters().inventoryItemToJson(deletedSnapshot)),
            )
            event(db, id = 5, type = EventType.ADJUST, itemId = 3, extra = "amount_delta = -1.0")
            // The id sequence runs ahead of the rows: event 6 existed once.
            event(db, id = 6, type = EventType.USE, itemId = 3, extra = "amount_delta = -1.0")
            db.execSQL("DELETE FROM inventory_event WHERE id = 6")
            db.rows("inventory_item") to db.rows("inventory_event")
        }

    private fun event(db: SupportSQLiteDatabase, id: Long, type: EventType, itemId: Long, extra: String) {
        db.execSQL(
            "INSERT INTO inventory_event (id, occurred_at, type, inventory_item_id, ingredient_id, was_use_soon, action_id) " +
                "VALUES ($id, ${id * 1000}, '${type.name}', $itemId, ${if (itemId == 3L) "NULL" else "1"}, 0, 'action-$id')",
        )
        db.execSQL("UPDATE inventory_event SET $extra WHERE id = $id")
    }

    /** Every row of [table] by id, as column name to value. */
    private fun SupportSQLiteDatabase.rows(table: String): List<Map<String, Any?>> =
        query("SELECT * FROM $table ORDER BY id").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        (0 until cursor.columnCount).associate { i ->
                            cursor.getColumnName(i) to when (cursor.getType(i)) {
                                Cursor.FIELD_TYPE_NULL -> null
                                Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                                Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                                else -> cursor.getString(i)
                            }
                        },
                    )
                }
            }
        }

    private fun SupportSQLiteDatabase.long(sql: String): Long = query(sql).use { it.moveToFirst(); it.getLong(0) }

    @Test
    fun `every inventory item and event survives the migration unchanged`() {
        val (itemsBefore, eventsBefore) = createVersion1()

        helper.runMigrationsAndValidate(TEST_DB, 2, true, MIGRATION_1_2).use { db ->
            assertEquals(3L, db.long("SELECT COUNT(*) FROM inventory_item"))
            assertEquals(5L, db.long("SELECT COUNT(*) FROM inventory_event"))
            assertEquals(itemsBefore, db.rows("inventory_item"))
            assertEquals(eventsBefore, db.rows("inventory_event"))

            val items = db.rows("inventory_item")
            assertEquals(500.0, items[0]["amount"])
            assertEquals("FREEZER", items[0]["location"])
            assertEquals(2000L, items[0]["frozen_at"])
            assertEquals("LOW", items[1]["level"])
            assertEquals(1L, items[2]["meal_id"])
            assertEquals("Chili", items[2]["name"])

            val events = db.rows("inventory_event")
            assertEquals(listOf(1L, 2L, 3L, 4L, 5L), events.map { it["id"] })
            assertEquals("FRIDGE", events[2]["location_from"])
            assertEquals("FREEZER", events[2]["location_to"])
            assertNull(events[3]["inventory_item_id"])
            assertEquals("SPOILED", events[3]["discard_reason"])
            assertEquals(1L, events[3]["was_use_soon"])
            assertEquals(deletedSnapshot, Converters().jsonToInventoryItem(events[3]["item_snapshot"] as String))
            assertEquals("action-5", events[4]["action_id"])
        }
    }

    @Test
    fun `after the migration deleting an item keeps its events' item id and event ids keep increasing`() {
        createVersion1()

        helper.runMigrationsAndValidate(TEST_DB, 2, true, MIGRATION_1_2).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            assertFalse(
                db.query("PRAGMA foreign_key_list(inventory_event)").use { cursor ->
                    generateSequence { if (cursor.moveToNext()) cursor.getString(cursor.getColumnIndexOrThrow("table")) else null }
                        .toList()
                }.contains("inventory_item"),
            )

            db.execSQL("DELETE FROM inventory_item WHERE id = 1")

            assertEquals(2L, db.long("SELECT COUNT(*) FROM inventory_event WHERE inventory_item_id = 1"))
            db.execSQL(
                "INSERT INTO inventory_event (occurred_at, type, was_use_soon, action_id) VALUES (9000, 'ADD', 0, 'action-new')",
            )
            assertEquals(7L, db.long("SELECT id FROM inventory_event WHERE action_id = 'action-new'"))
        }
    }

    @Test
    fun `the app opens a migrated database`() = runTest {
        createVersion1()

        val db = Room.databaseBuilder(context, SousDatabase::class.java, TEST_DB)
            .addMigrations(*ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        helper.closeWhenFinished(db)

        assertEquals(500.0, db.inventoryItemDao().getById(1)?.amount)
        assertEquals(Level.LOW, db.inventoryItemDao().getById(2)?.level)
        val discard = db.inventoryEventDao().getForAction("action-4").single()
        assertEquals(DiscardReason.SPOILED, discard.discardReason)
        assertEquals(deletedSnapshot, discard.itemSnapshot)
        assertEquals(listOf(1L, 3L), db.inventoryEventDao().getForItem(1).map { it.id })
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
    }
}
