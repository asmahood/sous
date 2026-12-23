package com.asmahood.sous.data.db.migration

import android.content.Context
import android.database.Cursor
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.asmahood.sous.data.db.Converters
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.GroceryBuyOriginalEntity
import com.asmahood.sous.data.db.entity.MealSubstitutionEntity
import com.asmahood.sous.data.db.entity.PlanSlotPortionsEntity
import com.asmahood.sous.data.kitchen.KitchenEngine
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.testing.SousTestRunner
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Migrating older databases. From version 1: nothing is lost, and events no longer lose their item
 * when it is deleted. From version 2: every row survives and the buy-original table is added. From
 * version 3: every row survives, slot portions included, and the slot portions table is added. From
 * version 4: every row survives and no substitution becomes a one-off. From version 5: every row
 * survives, sides get their own seasoning choices and every pairing and rating is kept. From
 * version 6: every row survives, marinate times move onto the marinated mains, and every recipe is
 * in the library with nothing it comes with.
 */
@RunWith(SousTestRunner::class)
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
    private fun SupportSQLiteDatabase.rows(table: String, orderBy: String = "id"): List<Map<String, Any?>> =
        query("SELECT * FROM $table ORDER BY $orderBy").use { cursor ->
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

        val db = SousDatabase.build(context, TEST_DB)
        helper.closeWhenFinished(db)

        assertEquals(500.0, db.inventoryItemDao().getById(1)?.amount)
        assertEquals(Level.LOW, db.inventoryItemDao().getById(2)?.level)
        val discard = db.inventoryEventDao().getForAction("action-4").single()
        assertEquals(DiscardReason.SPOILED, discard.discardReason)
        assertEquals(deletedSnapshot, discard.itemSnapshot)
        assertEquals(listOf(1L, 3L), db.inventoryEventDao().getForItem(1).map { it.id })
    }

    // ---- Version 2 to 3 ----

    /** Every table version 2 has rows in, by rowid (plan slots and dismissals have no id column). */
    private val v2Tables = listOf(
        "category", "ingredient", "recipe", "recipe_ingredient", "meal", "meal_dish", "plan_slot",
        "inventory_item", "inventory_event", "grocery_manual_item", "grocery_cart_entry", "grocery_dismissal",
    )

    /** Creates a populated version 2 database and returns each table's rows, as [rows] reads them. */
    private fun createVersion2(): Map<String, List<Map<String, Any?>>> =
        helper.createDatabase(TEST_DB, 2).use { db ->
            fillVersion2Tables(db)
            v2Tables.associateWith { db.rows(it, orderBy = "rowid") }
        }

    /** Rows in every table of [v2Tables]; the schema is the same in versions 2 and 3. */
    private fun fillVersion2Tables(db: SupportSQLiteDatabase) {
        db.execSQL(
            "INSERT INTO category (id, name, sort_order, default_tracking_mode, default_base_unit, default_location) " +
                "VALUES (1, 'Produce', 1, 'EXACT', 'GRAM', 'FRIDGE'), (2, 'Pantry', 2, 'LEVEL', 'GRAM', 'PANTRY')",
        )
        db.execSQL(
            "INSERT INTO ingredient (id, name, category_id, tracking_mode, base_unit, usual_location, never_expires, " +
                "shelf_life_source, user_modified) VALUES " +
                "(1, 'Chicken thigh', 1, 'EXACT', 'GRAM', 'FRIDGE', 0, 'FOODKEEPER', 0), " +
                "(2, 'Paprika', 2, 'LEVEL', 'GRAM', 'PANTRY', 1, 'FOODKEEPER', 0), " +
                "(3, 'Salsa', 2, 'EXACT', 'MILLILITRE', 'PANTRY', 0, 'FOODKEEPER', 1)",
        )
        db.execSQL(
            "INSERT INTO recipe (id, name, type, servings, freezes_well, seasoning, source, created_at, updated_at) " +
                "VALUES (1, 'Tray bake', 'MAIN', 4, 1, 'NONE', 'MANUAL', 1000, 2000)",
        )
        db.execSQL(
            "INSERT INTO recipe_ingredient (id, recipe_id, position, original_text, ingredient_id, amount, unit, optional) " +
                "VALUES (1, 1, 0, '800 g chicken thighs', 1, 800.0, 'g', 0), (2, 1, 1, 'paprika', 2, NULL, NULL, 0), " +
                "(3, 1, 2, '100 ml salsa', 3, 100.0, 'ml', 1)",
        )
        db.execSQL(
            "INSERT INTO meal (id, status, portions, leftover_portions, cooked_at, rating_dismissed, created_at) VALUES " +
                "(1, 'COOKED', 4, 2.0, 5000, 0, 1000), (2, 'PLANNED', 2, NULL, NULL, 0, 6000)",
        )
        db.execSQL(
            "INSERT INTO meal_dish (id, meal_id, recipe_id, recipe_name, role, rating, rated_at) VALUES " +
                "(1, 1, 1, 'Tray bake', 'MAIN', 'UP', 7000), (2, 2, 1, 'Tray bake', 'MAIN', NULL, NULL)",
        )
        db.execSQL(
            "INSERT INTO plan_slot (date, meal_type, kind, meal_id, portions, consumed_at) VALUES " +
                "(20790, 'DINNER', 'COOK', 1, NULL, NULL), (20791, 'LUNCH', 'LEFTOVERS', 1, 1, 8000), " +
                "(20792, 'DINNER', 'COOK', 2, 3, NULL), (20793, 'DINNER', 'SKIP', NULL, NULL, NULL)",
        )
        db.execSQL(
            "INSERT INTO inventory_item (id, kind, ingredient_id, location, amount, use_by, use_by_user_set, added_at) " +
                "VALUES (1, 'INGREDIENT', 1, 'FRIDGE', 300.0, 20795, 0, 1000)",
        )
        db.execSQL(
            "INSERT INTO inventory_item (id, kind, ingredient_id, location, level, use_by_user_set, added_at, opened_at) " +
                "VALUES (2, 'INGREDIENT', 2, 'PANTRY', 'LOW', 0, 1000, 3000)",
        )
        db.execSQL(
            "INSERT INTO inventory_item (id, kind, meal_id, name, location, amount, use_by, use_by_user_set, added_at) " +
                "VALUES (3, 'LEFTOVER', 1, 'Tray bake', 'FRIDGE', 2.0, 20793, 0, 5000)",
        )
        event(db, id = 1, type = EventType.ADD, itemId = 1, extra = "amount_delta = 300.0, location_to = 'FRIDGE'")
        event(db, id = 2, type = EventType.ADD, itemId = 2, extra = "level_after = 'LOW', location_to = 'PANTRY'")
        db.execSQL(
            "INSERT INTO grocery_manual_item (id, ingredient_id, text, amount, unit, note, recipe_id, created_at) VALUES " +
                "(1, 1, NULL, 1.0, 'kg', 'thighs', 1, 9000), (2, NULL, 'Paper towels', 2.0, 'roll', NULL, NULL, 9100)",
        )
        db.execSQL(
            "INSERT INTO grocery_cart_entry (id, ingredient_id, manual_item_id, amount_bought, unit, ticked_at) VALUES " +
                "(1, 3, NULL, 250.0, 'ml', 9200), (2, NULL, 2, NULL, NULL, 9300)",
        )
        db.execSQL(
            "INSERT INTO grocery_dismissal (ingredient_id, dismissed_shortfall, dismissed_level, dismissed_at) VALUES " +
                "(1, 500.0, NULL, 9400), (2, NULL, 'LOW', 9500)",
        )
    }

    @Test
    fun `every row of a populated version 2 database survives the migration to version 3`() {
        val before = createVersion2()

        helper.runMigrationsAndValidate(TEST_DB, 3, true, MIGRATION_2_3).use { db ->
            val counts = mapOf(
                "category" to 2L, "ingredient" to 3L, "recipe" to 1L, "recipe_ingredient" to 3L, "meal" to 2L,
                "meal_dish" to 2L, "plan_slot" to 4L, "inventory_item" to 3L, "inventory_event" to 2L,
                "grocery_manual_item" to 2L, "grocery_cart_entry" to 2L, "grocery_dismissal" to 2L,
            )
            assertEquals(counts.keys, v2Tables.toSet())
            for ((table, count) in counts) {
                assertEquals("rows in $table", count, db.long("SELECT COUNT(*) FROM $table"))
                assertEquals("$table changed", before.getValue(table), db.rows(table, orderBy = "rowid"))
            }
            assertEquals(0L, db.long("SELECT COUNT(*) FROM grocery_buy_original"))
        }
    }

    @Test
    fun `after the migration to version 3 buy-original rows go with their meal or ingredient`() {
        createVersion2()

        helper.runMigrationsAndValidate(TEST_DB, 3, true, MIGRATION_2_3).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            // A meal and an ingredient nothing else refers to, so they can be deleted.
            db.execSQL("INSERT INTO meal (id, status, portions, rating_dismissed, created_at) VALUES (3, 'PLANNED', 2, 0, 0)")
            db.execSQL(
                "INSERT INTO ingredient (id, name, category_id, tracking_mode, base_unit, usual_location, never_expires, " +
                    "shelf_life_source, user_modified) VALUES (4, 'Lime', 1, 'EXACT', 'EACH', 'FRIDGE', 0, 'FOODKEEPER', 0)",
            )
            db.execSQL("INSERT INTO grocery_buy_original (meal_id, ingredient_id) VALUES (2, 1), (2, 4), (3, 1)")

            db.execSQL("DELETE FROM meal WHERE id = 3")
            assertEquals(2L, db.long("SELECT COUNT(*) FROM grocery_buy_original"))
            db.execSQL("DELETE FROM ingredient WHERE id = 4")
            assertEquals(1L, db.long("SELECT COUNT(*) FROM grocery_buy_original WHERE meal_id = 2 AND ingredient_id = 1"))
            assertEquals(1L, db.long("SELECT COUNT(*) FROM grocery_buy_original"))
        }
    }

    @Test
    fun `the app opens a migrated version 2 database`() = runTest {
        createVersion2()

        val db = SousDatabase.build(context, TEST_DB)
        helper.closeWhenFinished(db)

        val overlays = db.groceryDao().loadOverlays()
        assertEquals(listOf("Paper towels"), overlays.manualItems.mapNotNull { it.text })
        assertEquals(listOf(250.0), overlays.cartEntries.mapNotNull { it.amountBought })
        assertEquals(Level.LOW, overlays.dismissals.single { it.ingredientId == 2L }.dismissedLevel)
        assertEquals(300.0, db.inventoryItemDao().getById(1)?.amount)
        db.groceryDao().insertBuyOriginal(GroceryBuyOriginalEntity(mealId = 2, ingredientId = 1))
        assertEquals(1, db.groceryDao().loadOverlays().buyOriginal.size)
    }

    // ---- Version 3 to 4 ----

    /** Every table version 3 has rows in: version 2's plus substitutions and the 1.1 tables. */
    private val v3Tables = v2Tables + listOf(
        "recipe_suits", "substitution", "substitution_part", "meal_substitution", "grocery_buy_original",
    )

    /**
     * Creates a populated version 3 database and returns each table's rows, as [rows] reads them.
     * Plan slots set portions on a cook, a leftovers and a skip slot, and leave them unset on others.
     */
    private fun createVersion3(): Map<String, List<Map<String, Any?>>> =
        helper.createDatabase(TEST_DB, 3).use { db ->
            fillVersion3Tables(db)
            v3Tables.associateWith { db.rows(it, orderBy = "rowid") }
        }

    /** Rows in every table of [v3Tables]; their schema is the same in versions 3 and 4. */
    private fun fillVersion3Tables(db: SupportSQLiteDatabase) {
        fillVersion2Tables(db)
        db.execSQL(
            "INSERT INTO recipe (id, name, type, servings, freezes_well, seasoning, source, created_at, updated_at) " +
                "VALUES (2, 'Cajun rub', 'SPICE_RUB', 4, 0, 'NONE', 'MANUAL', 1000, 2000)",
        )
        db.execSQL("INSERT INTO recipe_suits (recipe_id, protein) VALUES (2, 'CHICKEN'), (2, 'PORK')")
        db.execSQL("INSERT INTO meal_dish (id, meal_id, recipe_id, recipe_name, role) VALUES (3, 2, 2, 'Cajun rub', 'SEASONING')")
        db.execSQL("UPDATE plan_slot SET portions = 5 WHERE date = 20793")
        db.execSQL(
            "INSERT INTO substitution (id, ingredient_id, original_amount, original_unit, two_way, note, source, seed_key, " +
                "hidden) VALUES (1, 3, 100.0, 'ml', 1, 'milder', 'USER', NULL, 0), " +
                "(2, 2, 1.0, 'tsp', 0, NULL, 'SEED', 'paprika-chili', 1)",
        )
        db.execSQL(
            "INSERT INTO substitution_part (id, substitution_id, ingredient_id, amount, unit) VALUES " +
                "(1, 1, 1, 50.0, 'g'), (2, 2, 3, 1.0, 'tsp')",
        )
        db.execSQL(
            "INSERT INTO meal_substitution (meal_id, recipe_ingredient_id, substitution_id) VALUES (2, 3, 1), (2, 2, NULL)",
        )
        db.execSQL("INSERT INTO grocery_buy_original (meal_id, ingredient_id) VALUES (2, 1)")
    }

    @Test
    fun `every row of a populated version 3 database survives the migration to version 4`() {
        val before = createVersion3()

        helper.runMigrationsAndValidate(TEST_DB, 4, true, MIGRATION_3_4).use { db ->
            val counts = mapOf(
                "category" to 2L, "ingredient" to 3L, "recipe" to 2L, "recipe_ingredient" to 3L, "meal" to 2L,
                "meal_dish" to 3L, "plan_slot" to 4L, "inventory_item" to 3L, "inventory_event" to 2L,
                "grocery_manual_item" to 2L, "grocery_cart_entry" to 2L, "grocery_dismissal" to 2L,
                "recipe_suits" to 2L, "substitution" to 2L, "substitution_part" to 2L, "meal_substitution" to 2L,
                "grocery_buy_original" to 1L,
            )
            assertEquals(counts.keys, v3Tables.toSet())
            for ((table, count) in counts) {
                assertEquals("rows in $table", count, db.long("SELECT COUNT(*) FROM $table"))
                assertEquals("$table changed", before.getValue(table), db.rows(table, orderBy = "rowid"))
            }
            val portions = db.rows("plan_slot", orderBy = "date").map { it["portions"] }
            assertEquals(listOf(null, 1L, 3L, 5L), portions)
            assertEquals(0L, db.long("SELECT COUNT(*) FROM plan_slot_portions"))
        }
    }

    @Test
    fun `the app opens a migrated version 3 database and keeps slot portions overrides`() = runTest {
        createVersion3()

        val db = SousDatabase.build(context, TEST_DB)
        helper.closeWhenFinished(db)

        val planDao = db.planDao()
        assertEquals(3, planDao.getSlot(LocalDate.ofEpochDay(20792), MealType.DINNER)?.portions)
        assertEquals(SlotKind.SKIP, planDao.getSlot(LocalDate.ofEpochDay(20793), MealType.DINNER)?.kind)
        assertEquals(
            listOf(MealSubstitutionEntity(2, 2, null), MealSubstitutionEntity(2, 3, 1)),
            db.mealSubstitutionDao().getForMeal(2).sortedBy { it.recipeIngredientId },
        )
        assertEquals(1, db.groceryDao().loadOverlays().buyOriginal.size)

        val empty = LocalDate.ofEpochDay(20794)
        planDao.upsertSlotPortions(PlanSlotPortionsEntity(empty, MealType.LUNCH, 3))
        assertEquals(3, planDao.getSlotPortions(empty, MealType.LUNCH)?.portions)
        val rows = db.kitchenStateDao().load(LocalDate.ofEpochDay(20790))
        assertEquals(listOf(PlanSlotPortionsEntity(empty, MealType.LUNCH, 3)), rows.slotPortions)
        assertEquals(4, rows.planSlots.size)
    }

    // ---- Version 4 to 5 ----

    /** Every table version 4 has rows in: version 3's plus the empty slots' portions. */
    private val v4Tables = v3Tables + "plan_slot_portions"

    /** Creates a populated version 4 database and returns each table's rows, as [rows] reads them. */
    private fun createVersion4(): Map<String, List<Map<String, Any?>>> =
        helper.createDatabase(TEST_DB, 4).use { db ->
            fillVersion3Tables(db)
            db.execSQL("INSERT INTO plan_slot_portions (date, meal_type, portions) VALUES (20794, 'LUNCH', 3)")
            v4Tables.associateWith { db.rows(it, orderBy = "rowid") }
        }

    @Test
    fun `every row of a populated version 4 database survives the migration to version 5, no substitution a one-off`() {
        val before = createVersion4()

        helper.runMigrationsAndValidate(TEST_DB, 5, true, MIGRATION_4_5).use { db ->
            for (table in v4Tables - "substitution") {
                assertEquals("$table changed", before.getValue(table), db.rows(table, orderBy = "rowid"))
            }
            val substitutions = db.rows("substitution", orderBy = "rowid")
            assertEquals(2, substitutions.size)
            // Each row as it was, with one_off 0 added.
            assertEquals(before.getValue("substitution").map { it + ("one_off" to 0L) }, substitutions)
        }
    }

    @Test
    fun `the app opens a migrated version 4 database, matches its substitutions and can add a one-off`() = runTest {
        createVersion4()

        val db = SousDatabase.build(context, TEST_DB)
        helper.closeWhenFinished(db)

        val dao = db.substitutionDao()
        assertFalse(dao.get(1)!!.oneOff)
        assertFalse(dao.get(2)!!.oneOff)
        assertEquals(listOf(1L), db.kitchenStateDao().load(LocalDate.ofEpochDay(20790)).substitutions.map { it.id })
        assertEquals(MealSubstitutionEntity(2, 3, 1), db.mealSubstitutionDao().getForMeal(2).single { it.recipeIngredientId == 3L })
        val oneOff = dao.insert(dao.get(1)!!.copy(id = 0, oneOff = true))
        assertEquals(true, dao.get(oneOff)?.oneOff)
    }

    // ---- Version 5 to 6 ----

    /** Every table version 5 has rows in: version 4's. */
    private val v5Tables = v4Tables

    /**
     * Creates a populated version 5 database and returns each table's rows, as [rows] reads them.
     * On top of version 4's rows: Tray bake (a main) is rubbed and its planned meal has the Cajun
     * rub; Pork chops is marinated; Roast carrots is a marinated side and Roast potatoes a rubbed
     * one; Rice is a plain side. Cooked meals pair the Tray bake with the rub (rated up, with the
     * carrots as a side), the pork with the marinade (rated down), and the carrots on their own
     * with the marinade (rated meh).
     */
    private fun createVersion5(): Map<String, List<Map<String, Any?>>> =
        helper.createDatabase(TEST_DB, 5).use { db ->
            fillVersion3Tables(db)
            db.execSQL("INSERT INTO plan_slot_portions (date, meal_type, portions) VALUES (20794, 'LUNCH', 3)")
            db.execSQL("UPDATE recipe SET seasoning = 'RUBBED' WHERE id = 1")
            db.execSQL(
                "INSERT INTO recipe (id, name, type, servings, main_protein, freezes_well, seasoning, marinate_min_hours, " +
                    "source, created_at, updated_at) VALUES " +
                    "(3, 'Pork chops', 'MAIN', 4, 'PORK', 0, 'MARINATED', NULL, 'MANUAL', 1000, 2000), " +
                    "(4, 'Lemon marinade', 'MARINADE', 4, NULL, 0, 'NONE', 2.0, 'MANUAL', 1000, 2000), " +
                    "(5, 'Roast carrots', 'SIDE', 4, NULL, 0, 'MARINATED', NULL, 'MANUAL', 1000, 2000), " +
                    "(6, 'Roast potatoes', 'SIDE', 4, NULL, 0, 'RUBBED', NULL, 'MANUAL', 1000, 2000), " +
                    "(7, 'Rice', 'SIDE', 4, NULL, 0, 'NONE', NULL, 'MANUAL', 1000, 2000)",
            )
            db.execSQL(
                "INSERT INTO meal (id, status, portions, leftover_portions, cooked_at, rating_dismissed, created_at) VALUES " +
                    "(3, 'COOKED', 4, 0, 1728000000, 0, 1000), (4, 'COOKED', 4, 0, 1728100000, 0, 1000), " +
                    "(5, 'COOKED', 4, 0, 1728200000, 0, 1000)",
            )
            db.execSQL(
                "INSERT INTO meal_dish (id, meal_id, recipe_id, recipe_name, role, rating, rated_at) VALUES " +
                    "(4, 3, 1, 'Tray bake', 'MAIN', 'UP', 9000), (5, 3, 5, 'Roast carrots', 'SIDE', NULL, NULL), " +
                    "(6, 3, 2, 'Cajun rub', 'SEASONING', 'UP', 9000), " +
                    "(7, 4, 3, 'Pork chops', 'MAIN', NULL, NULL), (8, 4, 4, 'Lemon marinade', 'SEASONING', 'DOWN', 9000), " +
                    "(9, 5, 5, 'Roast carrots', 'SIDE', NULL, NULL), (10, 5, 4, 'Lemon marinade', 'SEASONING', 'MEH', 9000)",
            )
            db.execSQL(
                "INSERT INTO plan_slot (date, meal_type, kind, meal_id, portions, consumed_at) VALUES " +
                    "(20000, 'DINNER', 'COOK', 3, NULL, NULL), (20001, 'DINNER', 'COOK', 4, NULL, NULL), " +
                    "(20002, 'DINNER', 'COOK', 5, NULL, NULL)",
            )
            v5Tables.associateWith { db.rows(it, orderBy = "rowid") }
        }

    @Test
    fun `migrating version 5 to 6 moves Marinated sides to None and Rubbed sides to Seasoned, and keeps every other row`() {
        val before = createVersion5()

        helper.runMigrationsAndValidate(TEST_DB, 6, true, MIGRATION_5_6).use { db ->
            for (table in v5Tables - "recipe" - "meal_dish") {
                assertEquals("$table changed", before.getValue(table), db.rows(table, orderBy = "rowid"))
            }
            // Every dish as it was, going with the main as before (no for_dish_id).
            assertEquals(before.getValue("meal_dish").map { it + ("for_dish_id" to null) }, db.rows("meal_dish", orderBy = "rowid"))
            val recipes = db.rows("recipe", orderBy = "rowid")
            val changed = mapOf(5L to "NONE", 6L to "SEASONED")
            assertEquals(
                before.getValue("recipe").map { row -> changed[row["id"]]?.let { row + ("seasoning" to it) } ?: row },
                recipes,
            )
            assertEquals(
                mapOf(1L to "RUBBED", 2L to "NONE", 3L to "MARINATED", 4L to "NONE", 5L to "NONE", 6L to "SEASONED", 7L to "NONE"),
                recipes.associate { it["id"] to it["seasoning"] },
            )
        }
    }

    @Test
    fun `the app opens a migrated version 5 database and keeps every pairing and its rating`() = runTest {
        createVersion5()

        val db = SousDatabase.build(context, TEST_DB)
        helper.closeWhenFinished(db)

        val today = LocalDate.ofEpochDay(20790)
        val snapshot = KitchenEngine.snapshot(db.kitchenStateDao().load(today), Settings(), Instant.ofEpochSecond(1_796_000_000), ZoneOffset.UTC)
        assertEquals(Seasoning.RUBBED, snapshot.recipe(1)?.seasoning)
        assertEquals(Seasoning.MARINATED, snapshot.recipe(3)?.seasoning)
        assertEquals(Seasoning.NONE, snapshot.recipe(5)?.seasoning)
        assertEquals(Seasoning.SEASONED, snapshot.recipe(6)?.seasoning)
        // The rubbed main's cooks: without a rub, then with it, rated up; the marinated main's with its marinade, rated down.
        assertEquals(listOf(null to null, 2L to Rating.UP), snapshot.pairingsOf(1).map { it.seasoningId to it.rating })
        assertEquals(listOf(4L to Rating.DOWN), snapshot.pairingsOf(3).map { it.seasoningId to it.rating })
        // The once-marinated side keeps its history: cooked alone with the marinade (meh), and as a side.
        assertEquals(listOf(4L to Rating.MEH, null to null), snapshot.pairingsOf(5).map { it.seasoningId to it.rating })
        assertEquals(
            listOf("Roast carrots" to Rating.MEH, "Pork chops" to Rating.DOWN),
            snapshot.pairingsWith(4).map { it.baseName to it.latestRating },
        )
        assertEquals(listOf("Tray bake" to Rating.UP), snapshot.pairingsWith(2).map { it.baseName to it.latestRating })
        // The planned meal's rub still goes with its main.
        val planned = db.planDao().getDishes(2)
        assertEquals(listOf(null, null), planned.map { it.forDishId })
        assertEquals(1L, snapshot.baseOf(snapshot.dishesOf(2).single { it.role == DishRole.SEASONING })?.recipeId)
    }

    // ---- Version 6 to 7 ----

    /** Every table version 6 has rows in: version 5's. */
    private val v6Tables = v5Tables

    /**
     * Creates a populated version 6 database and returns each table's rows, as [rows] reads them.
     * On top of version 3's rows (Tray bake, a plain main, and the Cajun rub suiting chicken and
     * pork): marinated mains Pork chops (used the Lemon marinade, then later the Yogurt one), Chicken
     * thighs (never marinated; only the Lemon marinade suits chicken), Beef skewers (has its own 3 h)
     * and Lamb (never marinated, no marinade suits lamb), and a planned meal of the chicken whose
     * dish links its marinade to the side, not the main. Marinades: Lemon 2 to 6 h suiting chicken,
     * Yogurt 5 h suiting pork.
     */
    private fun createVersion6(): Map<String, List<Map<String, Any?>>> =
        helper.createDatabase(TEST_DB, 6).use { db ->
            fillVersion3Tables(db)
            db.execSQL(
                "INSERT INTO recipe (id, name, type, servings, main_protein, freezes_well, seasoning, marinate_min_hours, " +
                    "marinate_max_hours, source, created_at, updated_at) VALUES " +
                    "(3, 'Pork chops', 'MAIN', 4, 'PORK', 0, 'MARINATED', NULL, NULL, 'MANUAL', 1000, 2000), " +
                    "(4, 'Lemon marinade', 'MARINADE', 4, NULL, 0, 'NONE', 2.0, 6.0, 'MANUAL', 1000, 2000), " +
                    "(5, 'Yogurt marinade', 'MARINADE', 4, NULL, 0, 'NONE', 5.0, NULL, 'MANUAL', 1000, 2000), " +
                    "(6, 'Chicken thighs', 'MAIN', 4, 'CHICKEN', 0, 'MARINATED', NULL, NULL, 'MANUAL', 1000, 2000), " +
                    "(7, 'Beef skewers', 'MAIN', 4, 'BEEF', 0, 'MARINATED', 3.0, NULL, 'MANUAL', 1000, 2000), " +
                    "(8, 'Lamb', 'MAIN', 4, 'LAMB', 0, 'MARINATED', NULL, NULL, 'MANUAL', 1000, 2000), " +
                    "(9, 'Rice', 'SIDE', 4, NULL, 0, 'NONE', NULL, NULL, 'MANUAL', 1000, 2000)",
            )
            db.execSQL("INSERT INTO recipe_suits (recipe_id, protein) VALUES (4, 'CHICKEN'), (5, 'PORK')")
            db.execSQL(
                "INSERT INTO meal (id, status, portions, leftover_portions, cooked_at, rating_dismissed, created_at) VALUES " +
                    "(3, 'COOKED', 4, 0, 1728000000, 0, 1000), (4, 'COOKED', 4, 0, 1728100000, 0, 1000), " +
                    "(5, 'PLANNED', 4, NULL, NULL, 0, 1000)",
            )
            db.execSQL(
                "INSERT INTO meal_dish (id, meal_id, recipe_id, recipe_name, role, rating, rated_at, for_dish_id) VALUES " +
                    "(4, 3, 3, 'Pork chops', 'MAIN', NULL, NULL, NULL), (5, 3, 4, 'Lemon marinade', 'SEASONING', 'UP', 9000, NULL), " +
                    "(6, 4, 3, 'Pork chops', 'MAIN', NULL, NULL, NULL), (7, 4, 5, 'Yogurt marinade', 'SEASONING', NULL, NULL, 6), " +
                    "(8, 5, 8, 'Lamb', 'MAIN', NULL, NULL, NULL), (9, 5, 9, 'Rice', 'SIDE', NULL, NULL, NULL), " +
                    "(10, 5, 5, 'Yogurt marinade', 'SEASONING', NULL, NULL, 9)",
            )
            db.execSQL(
                "INSERT INTO plan_slot (date, meal_type, kind, meal_id, portions, consumed_at) VALUES " +
                    "(20000, 'DINNER', 'COOK', 3, NULL, NULL), (20001, 'DINNER', 'COOK', 4, NULL, NULL), " +
                    "(20800, 'DINNER', 'COOK', 5, NULL, NULL)",
            )
            v6Tables.associateWith { db.rows(it, orderBy = "rowid") }
        }

    @Test
    fun `migrating version 6 to 7 moves marinate times onto marinated mains and keeps every other row`() {
        val before = createVersion6()

        helper.runMigrationsAndValidate(TEST_DB, 7, true, MIGRATION_6_7).use { db ->
            for (table in v6Tables - "recipe") {
                assertEquals("$table changed", before.getValue(table), db.rows(table, orderBy = "rowid"))
            }
            // Pork: the marinade it used last. Chicken: the only one suiting it. Beef keeps its own;
            // Lamb's marinade went with the rice, and nothing suits lamb, so it stays not set.
            val hours = mapOf(3L to (5.0 to null), 6L to (2.0 to 6.0))
            val expected = before.getValue("recipe").map { row ->
                val moved = hours[row["id"]]?.let { (min, max) -> row + ("marinate_min_hours" to min) + ("marinate_max_hours" to max) } ?: row
                moved + ("default_seasoning_id" to null) + ("library_status" to "LIBRARY")
            }
            assertEquals(expected, db.rows("recipe", orderBy = "rowid"))
            assertEquals(3.0, db.rows("recipe").single { it["id"] == 7L }["marinate_min_hours"])
            assertNull(db.rows("recipe").single { it["id"] == 8L }["marinate_min_hours"])
            // The marinades keep their old hours.
            assertEquals(2.0, db.rows("recipe").single { it["id"] == 4L }["marinate_min_hours"])
        }
    }

    @Test
    fun `the app opens a migrated version 6 database, reads the dish's hours and clears a comes-with when it is deleted`() = runTest {
        createVersion6()

        val db = SousDatabase.build(context, TEST_DB)
        helper.closeWhenFinished(db)

        val today = LocalDate.ofEpochDay(20790)
        val snapshot = KitchenEngine.snapshot(db.kitchenStateDao().load(today), Settings(), Instant.ofEpochSecond(1_796_000_000), ZoneOffset.UTC)
        assertEquals(5.0, snapshot.recipe(3)?.marinateMinHours)
        assertEquals(LibraryStatus.LIBRARY, snapshot.recipe(3)?.libraryStatus)
        assertNull(snapshot.recipe(3)?.defaultSeasoningId)

        val pork = db.recipeDao().getById(3)!!
        db.recipeDao().update(pork.copy(defaultSeasoningId = 5))
        assertEquals(5L, db.recipeDao().getById(3)?.defaultSeasoningId)
        db.recipeDao().delete(5)
        assertNull(db.recipeDao().getById(3)?.defaultSeasoningId)
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
    }
}
