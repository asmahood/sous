package com.asmahood.sous.data.db

import android.database.sqlite.SQLiteConstraintException
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ON DELETE behaviour of the non-catalog tables. No DAOs exist for them yet,
 * so rows are written with SQL.
 */
@RunWith(RobolectricTestRunner::class)
class ForeignKeyTest {

    private lateinit var db: SousDatabase
    private lateinit var sql: SupportSQLiteDatabase
    private var ingredientId = 0L

    @Before
    fun setUp() = runTest {
        db = inMemoryDatabase()
        sql = db.openHelper.writableDatabase
        val categoryId = db.categoryDao().insertAll(listOf(category())).single()
        ingredientId = db.ingredientDao().insert(ingredient(categoryId))
        sql.execSQL(
            "INSERT INTO recipe (id, name, type, servings, freezes_well, seasoning, source, created_at, updated_at) " +
                "VALUES (1, 'Rub', 'SPICE_RUB', 4, 0, 'NONE', 'MANUAL', 0, 0)",
        )
        sql.execSQL(
            "INSERT INTO meal (id, status, portions, rating_dismissed, created_at) VALUES (1, 'COOKED', 4, 0, 0)",
        )
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `a prepared batch outlives its recipe and keeps its name`() {
        insertItem(kind = "PREPARED", column = "recipe_id", id = 1, amount = null, level = "FULL", name = "Rub")

        sql.execSQL("DELETE FROM recipe WHERE id = 1")

        assertEquals(1L, count("SELECT COUNT(*) FROM inventory_item WHERE recipe_id IS NULL AND name = 'Rub'"))
    }

    @Test
    fun `leftovers outlive their meal and keep their name`() {
        insertItem(kind = "LEFTOVER", column = "meal_id", id = 1, amount = 2.0, level = null, name = "Curry")
        sql.execSQL(
            "INSERT INTO inventory_event (occurred_at, type, meal_id, was_use_soon, action_id) " +
                "VALUES (0, 'COOK', 1, 0, 'a1')",
        )

        sql.execSQL("DELETE FROM meal WHERE id = 1")

        assertEquals(1L, count("SELECT COUNT(*) FROM inventory_item WHERE meal_id IS NULL AND name = 'Curry'"))
        assertEquals(1L, count("SELECT COUNT(*) FROM inventory_event WHERE meal_id IS NULL"))
    }

    @Test
    fun `an ingredient in stock or used by a recipe can't be deleted`() {
        insertItem(kind = "INGREDIENT", column = "ingredient_id", id = ingredientId, amount = 1.0, level = null)
        assertThrows(SQLiteConstraintException::class.java) { deleteIngredient() }

        sql.execSQL("DELETE FROM inventory_item")
        sql.execSQL(
            "INSERT INTO recipe_ingredient (recipe_id, position, original_text, ingredient_id, optional) " +
                "VALUES (1, 0, 'garlic', $ingredientId, 0)",
        )
        assertThrows(SQLiteConstraintException::class.java) { deleteIngredient() }
    }

    @Test
    fun `deleting a recipe removes its lines and steps but keeps meal history`() {
        sql.execSQL(
            "INSERT INTO recipe_ingredient (recipe_id, position, original_text, ingredient_id, optional) " +
                "VALUES (1, 0, 'garlic', $ingredientId, 0)",
        )
        sql.execSQL("INSERT INTO recipe_step (recipe_id, position, text) VALUES (1, 0, 'Mix')")
        sql.execSQL("INSERT INTO meal_dish (meal_id, recipe_id, recipe_name, role) VALUES (1, 1, 'Rub', 'SEASONING')")
        sql.execSQL("INSERT INTO grocery_manual_item (text, recipe_id, created_at) VALUES ('foil', 1, 0)")

        sql.execSQL("DELETE FROM recipe WHERE id = 1")

        assertEquals(0L, count("SELECT COUNT(*) FROM recipe_ingredient"))
        assertEquals(0L, count("SELECT COUNT(*) FROM recipe_step"))
        assertEquals(1L, count("SELECT COUNT(*) FROM meal_dish WHERE recipe_id IS NULL AND recipe_name = 'Rub'"))
        assertEquals(1L, count("SELECT COUNT(*) FROM grocery_manual_item WHERE recipe_id IS NULL"))
    }

    @Test
    fun `events outlive their inventory item and ingredient, keeping the item id`() {
        insertItem(kind = "INGREDIENT", column = "ingredient_id", id = ingredientId, amount = 1.0, level = null)
        sql.execSQL(
            "INSERT INTO inventory_event (occurred_at, type, inventory_item_id, ingredient_id, was_use_soon, action_id) " +
                "VALUES (0, 'ADD', 1, $ingredientId, 0, 'a1')",
        )

        sql.execSQL("DELETE FROM inventory_item WHERE id = 1")
        deleteIngredient()

        assertEquals(
            1L,
            count("SELECT COUNT(*) FROM inventory_event WHERE inventory_item_id = 1 AND ingredient_id IS NULL"),
        )
    }

    @Test
    fun `deleting a meal removes its dishes and plan slots`() {
        sql.execSQL("INSERT INTO meal_dish (meal_id, recipe_id, recipe_name, role) VALUES (1, 1, 'Rub', 'MAIN')")
        sql.execSQL("INSERT INTO plan_slot (date, meal_type, kind, meal_id) VALUES (20000, 'DINNER', 'COOK', 1)")

        sql.execSQL("DELETE FROM meal WHERE id = 1")

        assertEquals(0L, count("SELECT COUNT(*) FROM meal_dish"))
        assertEquals(0L, count("SELECT COUNT(*) FROM plan_slot"))
    }

    private fun insertItem(
        kind: String,
        column: String,
        id: Long,
        amount: Double?,
        level: String?,
        name: String? = null,
    ) {
        sql.execSQL(
            "INSERT INTO inventory_item (id, kind, $column, name, location, amount, level, use_by_user_set, added_at) " +
                "VALUES (1, ?, ?, ?, 'PANTRY', ?, ?, 0, 0)",
            arrayOf<Any?>(kind, id, name, amount, level),
        )
    }

    private fun deleteIngredient() = sql.execSQL("DELETE FROM ingredient WHERE id = $ingredientId")

    private fun count(query: String): Long = sql.query(query).use { it.moveToFirst(); it.getLong(0) }
}
