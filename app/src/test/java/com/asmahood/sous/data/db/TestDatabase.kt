package com.asmahood.sous.data.db

import androidx.room.Room
import com.asmahood.sous.data.db.entity.CategoryEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import kotlin.coroutines.CoroutineContext
import org.robolectric.RuntimeEnvironment

/**
 * An in-memory database. Given a [queryContext] (a test dispatcher), Room runs its queries and
 * Flow invalidations on it instead of its own threads; run the test with `runTest` on that same
 * dispatcher (docs/TESTING.md rule 5).
 */
fun inMemoryDatabase(queryContext: CoroutineContext? = null): SousDatabase =
    Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), SousDatabase::class.java)
        .allowMainThreadQueries()
        .apply { if (queryContext != null) setQueryCoroutineContext(queryContext) }
        .build()

fun category(name: String = "Produce", sortOrder: Int = 1) = CategoryEntity(
    name = name,
    sortOrder = sortOrder,
    defaultTrackingMode = TrackingMode.EXACT,
    defaultBaseUnit = BaseUnit.GRAM,
    defaultLocation = Location.FRIDGE,
    defaultPantryDays = null,
    defaultFridgeDays = 7,
    defaultFreezerDays = 240,
)

fun ingredient(categoryId: Long, name: String = "Garlic", seedKey: String? = null) = IngredientEntity(
    name = name,
    categoryId = categoryId,
    trackingMode = TrackingMode.EXACT,
    baseUnit = BaseUnit.EACH,
    eachUnitName = "bulb",
    usualLocation = Location.PANTRY,
    pantryDays = 90,
    fridgeDays = null,
    freezerDays = 300,
    openedDays = null,
    openedLocation = null,
    neverExpires = false,
    shelfLifeSource = ShelfLifeSource.FOODKEEPER,
    protein = null,
    keepStockedMin = 1.0,
    seedKey = seedKey,
    userModified = false,
)

/** Fails unless [block] breaks a SQLite constraint (unique, foreign key, NOT NULL). */
suspend fun assertConstraintViolation(block: suspend () -> Unit) {
    try {
        block()
    } catch (expected: android.database.sqlite.SQLiteConstraintException) {
        return
    }
    throw AssertionError("expected a constraint violation")
}
