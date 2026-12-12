package com.asmahood.sous.data.recipe

import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.tag.OfflineTagRepository
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.SlotKind
import java.time.Clock
import java.time.LocalDate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher

/**
 * A repository over [db] with the real tag repository and photo files. The photo work never
 * delays, so by default it runs inline on the caller, on the main dispatcher's scheduler if a
 * test set one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun recipeRepository(
    db: SousDatabase,
    clock: Clock,
    photosDispatcher: CoroutineDispatcher = UnconfinedTestDispatcher(),
) = OfflineRecipeRepository(
    db,
    clock,
    OfflineTagRepository(db),
    FileRecipePhotos(ApplicationProvider.getApplicationContext(), photosDispatcher),
)

/**
 * Meals, dishes and plan slots, written with SQL: their DAOs belong to the planning tasks.
 * Ids are returned so tests can check what's left.
 */
class MealFixtures(private val db: SousDatabase) {
    private val sql get() = db.openHelper.writableDatabase

    fun meal(status: MealStatus): Long {
        sql.execSQL(
            "INSERT INTO meal (status, portions, rating_dismissed, created_at) VALUES (?, 4, 0, 0)",
            arrayOf<Any>(status.name),
        )
        return lastId()
    }

    fun dish(mealId: Long, recipeId: Long?, name: String, role: DishRole, rating: Rating? = null): Long {
        sql.execSQL(
            "INSERT INTO meal_dish (meal_id, recipe_id, recipe_name, role, rating, rated_at) VALUES (?, ?, ?, ?, ?, ?)",
            arrayOf<Any?>(mealId, recipeId, name, role.name, rating?.name, rating?.let { 1_000L }),
        )
        return lastId()
    }

    fun slot(mealId: Long, date: LocalDate, kind: SlotKind = SlotKind.COOK, type: MealType = MealType.DINNER) {
        sql.execSQL(
            "INSERT INTO plan_slot (date, meal_type, kind, meal_id) VALUES (?, ?, ?, ?)",
            arrayOf<Any>(date.toEpochDay(), type.name, kind.name, mealId),
        )
    }

    /** A meal with [recipeId] as its [role] dish, cooked on [date]. */
    fun plannedMeal(recipeId: Long, name: String, date: LocalDate, role: DishRole = DishRole.MAIN): Long {
        val mealId = meal(MealStatus.PLANNED)
        dish(mealId, recipeId, name, role)
        slot(mealId, date)
        return mealId
    }

    /**
     * A cook note on [recipeId] written at [createdAt] (epoch millis). In a Room transaction, so
     * observers hear of it like a DAO write.
     */
    fun note(recipeId: Long, text: String, createdAt: Long, mealId: Long? = null): Long = db.runInTransaction<Long> {
        sql.execSQL(
            "INSERT INTO cook_note (recipe_id, meal_id, text, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
            arrayOf<Any?>(recipeId, mealId, text, createdAt, createdAt),
        )
        lastId()
    }

    fun exists(table: String, id: Long): Boolean = count("SELECT COUNT(*) FROM $table WHERE id = $id") > 0

    fun slotDays(): List<LocalDate> =
        sql.query("SELECT date FROM plan_slot ORDER BY date").use { c ->
            buildList { while (c.moveToNext()) add(LocalDate.ofEpochDay(c.getLong(0))) }
        }

    /** recipe_id, recipe_name and rating of a dish. */
    fun dishRow(id: Long): Triple<Long?, String, String?> =
        sql.query("SELECT recipe_id, recipe_name, rating FROM meal_dish WHERE id = $id").use { c ->
            check(c.moveToFirst()) { "no dish $id" }
            Triple(if (c.isNull(0)) null else c.getLong(0), c.getString(1), if (c.isNull(2)) null else c.getString(2))
        }

    fun dishIds(mealId: Long): List<Long> =
        sql.query("SELECT id FROM meal_dish WHERE meal_id = $mealId ORDER BY id").use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0)) }
        }

    fun count(query: String): Int = sql.query(query).use { it.moveToFirst(); it.getInt(0) }

    private fun lastId(): Long = sql.query("SELECT last_insert_rowid()").use { it.moveToFirst(); it.getLong(0) }
}
