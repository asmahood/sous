package com.asmahood.sous.data.kitchen

import androidx.room.withTransaction
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity
import com.asmahood.sous.data.db.entity.SubstitutionEntity
import com.asmahood.sous.data.db.entity.SubstitutionPartEntity
import com.asmahood.sous.data.inventory.InventoryFixture
import com.asmahood.sous.data.recipe.MealFixtures
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.model.SubstitutionSource
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestDispatcher

/** A clock the test moves by hand. */
class MutableClock(var now: Instant, private val zoneId: ZoneId = ZoneOffset.UTC) : Clock() {
    override fun getZone(): ZoneId = zoneId
    override fun withZone(zone: ZoneId): Clock = MutableClock(now, zone)
    override fun instant(): Instant = now
}

/**
 * The inventory fixture's ingredients, a few recipes, and a repository with a
 * hand-driven day ticker.
 *
 * The database, the repository's scope and its computation all run on
 * [testDispatcher]: run the test with `runTest(testDispatcher)`
 * (docs/TESTING.md rule 5).
 */
class KitchenFixture(
    now: Instant = Instant.parse("2026-12-02T12:00:00Z"),
    testDispatcher: TestDispatcher,
) {
    val inventory = InventoryFixture(now, testDispatcher)
    val db = inventory.db
    val today: LocalDate = inventory.today
    val clock = MutableClock(now)
    val settings = FakeSettingsRepository()
    val days = MutableStateFlow(today)
    val meals = MealFixtures(db)

    /** The test dispatcher everything runs on. */
    val dispatcher: TestDispatcher = testDispatcher

    /** The repositories' application scope; [close] cancels it. Not a background scope, so `advanceUntilIdle()` drives it. */
    val scope = CoroutineScope(SupervisorJob() + dispatcher)

    val repository by lazy {
        OfflineKitchenStateRepository(db, clock, settings, { days }, scope, dispatcher)
    }

    /** Ready: chicken 500 g, garlic 2 cloves, salt to taste. */
    var garlicChicken = 0L

    /** Almost: chicken 300 g, 2 canned tomatoes, salsa 100 ml (2 missing). */
    var chickenStew = 0L

    /** Needs shopping: tomatoes, salsa, soy sauce and oil, all missing. */
    var bigFeast = 0L

    /** Ready side: garlic 3 cloves, salt to taste. */
    var garlicBread = 0L

    /** A rub: salt and oil (oil missing). */
    var cajunRub = 0L

    /** Line id of the chicken in [garlicChicken]. */
    var garlicChickenChickenLine = 0L

    suspend fun seed() {
        inventory.seed()
        val i = inventory
        garlicChicken = recipe("Garlic chicken", RecipeType.MAIN)
        garlicChickenChickenLine = lines(garlicChicken, Line(i.chicken, 500.0, "g"), Line(i.garlic, 2.0, "clove"), Line(i.salt, null))
            .first()
        chickenStew = recipe("Chicken stew", RecipeType.MAIN)
        lines(chickenStew, Line(i.chicken, 300.0, "g"), Line(i.cannedTomatoes, 2.0), Line(i.salsa, 100.0, "ml"))
        bigFeast = recipe("Big feast", RecipeType.MAIN)
        lines(bigFeast, Line(i.cannedTomatoes, 1.0), Line(i.salsa, 50.0, "ml"), Line(i.soySauce, null), Line(i.oil, null))
        garlicBread = recipe("Garlic bread", RecipeType.SIDE)
        lines(garlicBread, Line(i.garlic, 3.0, "clove"), Line(i.salt, null))
        cajunRub = recipe("Cajun rub", RecipeType.SPICE_RUB)
        lines(cajunRub, Line(i.salt, null), Line(i.oil, null))

        batch(i.chicken, 600.0, useBy = today.plusDays(10))
        batch(i.garlic, 1.0, useBy = today.plusDays(30), location = Location.PANTRY)
        level(i.salt, Level.FULL)
    }

    data class Line(val ingredientId: Long, val amount: Double?, val unit: String? = null)

    suspend fun recipe(name: String, type: RecipeType, servings: Int = 2): Long = db.recipeDao().insert(
        RecipeEntity(
            name = name,
            type = type,
            servings = servings,
            prepMinutes = null,
            cookMinutes = null,
            photoPath = null,
            mainProtein = null,
            leftoversKeepDays = null,
            freezesWell = false,
            seasoning = Seasoning.NONE,
            marinateMinHours = null,
            marinateMaxHours = null,
            source = RecipeSource.MANUAL,
            sourceUrl = null,
            createdAt = clock.now,
            updatedAt = clock.now,
        ),
    )

    suspend fun lines(recipeId: Long, vararg lines: Line): List<Long> = db.recipeDao().insertIngredients(
        lines.mapIndexed { index, line ->
            RecipeIngredientEntity(
                recipeId = recipeId,
                position = index,
                originalText = "line $index",
                ingredientId = line.ingredientId,
                amount = line.amount,
                unit = line.unit,
                prepNote = null,
                optional = false,
            )
        },
    )

    suspend fun batch(
        ingredientId: Long,
        amount: Double,
        useBy: LocalDate?,
        location: Location = Location.FRIDGE,
    ): Long = db.inventoryItemDao().insert(item(ingredientId, location, useBy).copy(amount = amount))

    suspend fun level(ingredientId: Long, level: Level): Long =
        db.inventoryItemDao().insert(item(ingredientId, Location.PANTRY, useBy = null).copy(level = level))

    private fun item(ingredientId: Long, location: Location, useBy: LocalDate?) = InventoryItemEntity(
        kind = InventoryKind.INGREDIENT,
        ingredientId = ingredientId,
        mealId = null,
        recipeId = null,
        name = null,
        location = location,
        amount = null,
        level = null,
        useBy = useBy,
        useByUserSet = false,
        addedAt = clock.now,
        openedAt = null,
        frozenAt = null,
    )

    /**
     * A meal with [recipeId] as its main, in a COOK slot on [date]. Written in a
     * Room transaction so the change is announced like a DAO write.
     */
    fun meal(recipeId: Long, status: MealStatus, date: LocalDate, rating: Rating? = null): Long =
        db.runInTransaction<Long> {
            val mealId = meals.meal(status)
            meals.dish(mealId, recipeId, "dish", DishRole.MAIN, rating)
            meals.slot(mealId, date)
            mealId
        }

    /** A user substitution: [originalAmount] [originalUnit] of [ingredientId] = [parts], in one transaction. */
    suspend fun substitution(
        ingredientId: Long,
        originalAmount: Double,
        originalUnit: String,
        vararg parts: Line,
        hidden: Boolean = false,
        twoWay: Boolean = false,
        note: String? = null,
    ): Long = db.withTransaction {
        val dao = db.substitutionDao()
        val id = dao.insert(
            SubstitutionEntity(
                ingredientId = ingredientId,
                originalAmount = originalAmount,
                originalUnit = originalUnit,
                twoWay = twoWay,
                note = note,
                source = SubstitutionSource.USER,
                seedKey = null,
                hidden = hidden,
            ),
        )
        dao.insertParts(
            parts.map { SubstitutionPartEntity(substitutionId = id, ingredientId = it.ingredientId, amount = it.amount!!, unit = it.unit!!) },
        )
        id
    }

    /** A slot with no meal (SKIP) that sets the portions of [type] on [date]. */
    fun portionsOverride(date: LocalDate, portions: Int, type: MealType = MealType.DINNER) = db.runInTransaction {
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO plan_slot (date, meal_type, kind, portions) VALUES (?, ?, ?, ?)",
            arrayOf<Any>(date.toEpochDay(), type.name, SlotKind.SKIP.name, portions),
        )
    }

    /** The portions the empty slot at [date] eats (#39), with no plan row there. */
    fun emptySlotPortions(date: LocalDate, portions: Int, type: MealType = MealType.DINNER) = db.runInTransaction {
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO plan_slot_portions (date, meal_type, portions) VALUES (?, ?, ?)",
            arrayOf<Any>(date.toEpochDay(), type.name, portions),
        )
    }

    fun setSettings(update: (Settings) -> Settings) {
        settings.settings.value = update(settings.settings.value)
    }

    /** The first state that satisfies [predicate]. It just suspends; runTest's timeout is the backstop. */
    suspend fun awaitState(predicate: (KitchenState) -> Boolean = { true }): KitchenState =
        repository.state.filterNotNull().first(predicate)

    fun close() {
        scope.cancel()
        db.close()
    }
}
