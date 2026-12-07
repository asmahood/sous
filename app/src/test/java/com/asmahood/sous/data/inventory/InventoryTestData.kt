package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.entity.InventoryEventEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** An in-memory database with a few ingredients covering each tracking and shelf-life case. */
class InventoryFixture(val now: Instant = Instant.parse("2026-12-02T18:00:00Z")) {
    val today: LocalDate = LocalDate.ofInstant(now, ZoneOffset.UTC)
    val db: SousDatabase = inMemoryDatabase()
    val repository = OfflineInventoryRepository(db, Clock.fixed(now, ZoneOffset.UTC))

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
    }

    suspend fun items(ingredientId: Long): List<InventoryItemEntity> = db.inventoryItemDao().getForIngredient(ingredientId)

    suspend fun events(itemId: Long): List<InventoryEventEntity> = db.inventoryEventDao().getForItem(itemId)

    fun count(table: String): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }
}

fun AddItemResult.outcome(): AddOutcome = (this as AddItemResult.Added).outcome

fun AddItemResult.problem(): AddProblem = (this as AddItemResult.Invalid).problem
