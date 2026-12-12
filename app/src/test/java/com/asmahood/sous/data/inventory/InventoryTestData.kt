package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.entity.InventoryEventEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.test.TestDispatcher

/**
 * An in-memory database with a few ingredients covering each tracking and shelf-life case.
 * Given a [testDispatcher], the database runs its queries on it (docs/TESTING.md rule 5).
 */
class InventoryFixture(
    val now: Instant = Instant.parse("2026-12-02T18:00:00Z"),
    testDispatcher: TestDispatcher? = null,
) {
    val today: LocalDate = LocalDate.ofInstant(now, ZoneOffset.UTC)
    val db: SousDatabase = inMemoryDatabase(testDispatcher)
    val settings = FakeSettingsRepository()
    val repository = OfflineInventoryRepository(db, Clock.fixed(now, ZoneOffset.UTC), settings)

    /** Exact, grams; fridge 2 days, freezer 270, not a pantry item. */
    var chicken = 0L

    /** Exact, each ("bulb") with a "clove" unit of 0.1 bulb; pantry 90, freezer 300, not a fridge item. */
    var garlic = 0L

    /** Exact, ml; pantry 365, fridge 365, 14 days once opened, then kept in the fridge. */
    var salsa = 0L

    /** Level; pantry 365, not a fridge item. */
    var oil = 0L

    /** Level; never expires. */
    var salt = 0L

    /** Level, ml; pantry 365, fridge 365, 30 days once opened, then kept in the fridge. */
    var soySauce = 0L

    /** Exact, each ("can"); pantry 730, not a fridge item, 5 days once opened, then kept in the fridge. */
    var cannedTomatoes = 0L

    suspend fun seed() {
        val categoryId = db.categoryDao().insertAll(listOf(category())).single()
        val base = ingredient(categoryId)
        chicken = db.ingredientDao().insert(
            base.copy(
                name = "Chicken thigh",
                baseUnit = BaseUnit.GRAM,
                eachUnitName = null,
                usualLocation = Location.FRIDGE,
                pantryDays = null,
                fridgeDays = 2,
                freezerDays = 270,
            ),
        )
        garlic = db.ingredientDao().insert(base.copy(name = "Garlic"))
        db.ingredientUnitDao().insert(IngredientUnitEntity(ingredientId = garlic, unit = "clove", factor = 0.1, isSeeded = true))
        salsa = db.ingredientDao().insert(
            base.copy(
                name = "Salsa",
                baseUnit = BaseUnit.MILLILITRE,
                eachUnitName = null,
                pantryDays = 365,
                fridgeDays = 365,
                freezerDays = null,
                openedDays = 14,
                openedLocation = Location.FRIDGE,
            ),
        )
        oil = db.ingredientDao().insert(
            base.copy(
                name = "Olive oil",
                trackingMode = TrackingMode.LEVEL,
                baseUnit = BaseUnit.MILLILITRE,
                eachUnitName = null,
                pantryDays = 365,
                fridgeDays = null,
                freezerDays = null,
                keepStockedMin = null,
            ),
        )
        salt = db.ingredientDao().insert(
            base.copy(
                name = "Salt",
                trackingMode = TrackingMode.LEVEL,
                baseUnit = BaseUnit.GRAM,
                eachUnitName = null,
                pantryDays = null,
                fridgeDays = null,
                freezerDays = null,
                neverExpires = true,
                keepStockedMin = null,
            ),
        )
        soySauce = db.ingredientDao().insert(
            base.copy(
                name = "Soy sauce",
                trackingMode = TrackingMode.LEVEL,
                baseUnit = BaseUnit.MILLILITRE,
                eachUnitName = null,
                pantryDays = 365,
                fridgeDays = 365,
                freezerDays = null,
                openedDays = 30,
                openedLocation = Location.FRIDGE,
                keepStockedMin = null,
            ),
        )
        cannedTomatoes = db.ingredientDao().insert(
            base.copy(
                name = "Canned tomatoes",
                eachUnitName = "can",
                pantryDays = 730,
                fridgeDays = null,
                freezerDays = null,
                openedDays = 5,
                openedLocation = Location.FRIDGE,
            ),
        )
    }

    /** Inserts a leftover of [portions] at [location], to use in 3 days. */
    suspend fun leftover(name: String = "Chili", portions: Double = 2.0, location: Location = Location.FRIDGE): Long =
        db.inventoryItemDao().insert(
            InventoryItemEntity(
                kind = InventoryKind.LEFTOVER,
                ingredientId = null,
                mealId = null,
                recipeId = null,
                name = name,
                location = location,
                amount = portions,
                level = null,
                useBy = today.plusDays(3),
                useByUserSet = false,
                addedAt = now,
                openedAt = null,
                frozenAt = null,
            ),
        )

    /**
     * Inserts a prepared item made from a new recipe [name] of [type] (a rub in the pantry for 180
     * days, a marinade in the fridge for 3, like cooking one), at [level]. Returns the item's id.
     */
    suspend fun prepared(
        name: String = "Smoky BBQ rub",
        type: RecipeType = RecipeType.SPICE_RUB,
        level: Level = Level.FULL,
        useBy: LocalDate? = null,
    ): Long {
        val rub = type == RecipeType.SPICE_RUB
        val recipeId = db.recipeDao().insert(
            RecipeEntity(
                name = name,
                type = type,
                servings = 1,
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
                createdAt = now,
                updatedAt = now,
            ),
        )
        return db.inventoryItemDao().insert(
            InventoryItemEntity(
                kind = InventoryKind.PREPARED,
                ingredientId = null,
                mealId = null,
                recipeId = recipeId,
                name = name,
                location = if (rub) Location.PANTRY else Location.FRIDGE,
                amount = null,
                level = level,
                useBy = useBy ?: today.plusDays(if (rub) 180 else 3),
                useByUserSet = false,
                addedAt = now,
                openedAt = null,
                frozenAt = null,
            ),
        )
    }

    suspend fun item(id: Long): InventoryItemEntity? = db.inventoryItemDao().getById(id)

    /** The events of one action, in the order they were written. */
    suspend fun actionEvents(actionId: String): List<InventoryEventEntity> = db.inventoryEventDao().getForAction(actionId)

    suspend fun items(ingredientId: Long): List<InventoryItemEntity> = db.inventoryItemDao().getForIngredient(ingredientId)

    suspend fun events(itemId: Long): List<InventoryEventEntity> = db.inventoryEventDao().getForItem(itemId)

    /** The newest event, found by its action id so it also finds events of deleted items. */
    suspend fun lastEvent(): InventoryEventEntity {
        val actionId = db.openHelper.readableDatabase
            .query("SELECT action_id FROM inventory_event ORDER BY id DESC LIMIT 1")
            .use { it.moveToFirst(); it.getString(0) }
        return actionEvents(actionId).last()
    }

    /** Sets the keep-stocked minimum of [ingredientId], in base units. */
    suspend fun keepStocked(ingredientId: Long, min: Double?) {
        val ingredient = checkNotNull(db.ingredientDao().getById(ingredientId))
        db.ingredientDao().update(ingredient.copy(keepStockedMin = min))
    }

    fun count(table: String): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }
}

fun AddItemResult.outcome(): AddOutcome = (this as AddItemResult.Added).outcome

fun AddItemResult.problem(): AddProblem = (this as AddItemResult.Invalid).problem

/** Stands for any saved action id (a fresh UUID) in an expected result; see `anyAction`. */
const val ANY_ACTION = "<any action>"

/** This result with a saved action id replaced by [ANY_ACTION], to compare with an expected result. */
fun AdjustResult.anyAction(): AdjustResult = if (this is AdjustResult.Updated) copy(actionId = actionId?.let { ANY_ACTION }) else this

fun SetUseByResult.anyAction(): SetUseByResult = if (this is SetUseByResult.Updated) copy(actionId = actionId?.let { ANY_ACTION }) else this

fun MoveResult.anyAction(): MoveResult = if (this is MoveResult.Moved) copy(actionId = ANY_ACTION) else this

fun MarkOpenedResult.anyAction(): MarkOpenedResult = if (this is MarkOpenedResult.Opened) copy(actionId = ANY_ACTION) else this

fun AddItemsResult.anyAction(): AddItemsResult = if (this is AddItemsResult.Added) copy(actionId = ANY_ACTION) else this
