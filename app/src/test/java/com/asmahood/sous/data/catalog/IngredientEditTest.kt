package com.asmahood.sous.data.catalog

import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.seed.NoSeed
import com.asmahood.sous.data.db.assertConstraintViolation
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.data.db.mapper.toEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.SousTestRunner
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousTestRunner::class)
class IngredientEditTest {

    private val now = Instant.parse("2026-11-30T12:00:00Z")
    private lateinit var db: SousDatabase
    private lateinit var repository: OfflineCatalogRepository
    private var produceId = 0L
    private var dairyId = 0L

    @Before
    fun setUp() = runTest {
        db = inMemoryDatabase()
        repository = OfflineCatalogRepository(db, NoSeed, Clock.fixed(now, ZoneOffset.UTC))
        produceId = db.categoryDao().insertAll(listOf(category("Produce", sortOrder = 1))).single()
        dairyId = db.categoryDao().insertAll(listOf(category("Dairy & Eggs", sortOrder = 0))).single()
    }

    @After
    fun tearDown() = db.close()

    // --- helpers ---

    /** Garlic: Exact, each (bulb), pantry 90 / freezer 300, keep stocked 1. */
    private suspend fun insert(seedKey: String? = null, name: String = "Garlic", vararg aliases: Pair<String, Boolean>): Long {
        val id = db.ingredientDao().insert(ingredient(produceId, name = name, seedKey = seedKey))
        db.ingredientAliasDao().insertAll(aliases.map { (alias, seeded) -> IngredientAliasEntity(ingredientId = id, alias = alias, isSeeded = seeded) })
        db.ingredientSearchDao().rebuild(listOf(id))
        return id
    }

    private suspend fun stored(id: Long): IngredientEntity = db.ingredientDao().getById(id)!!

    private suspend fun model(id: Long): Ingredient = stored(id).toModel()

    private suspend fun aliases(id: Long) = db.ingredientAliasDao().getForIngredient(id).map { it.alias to it.isSeeded }

    private suspend fun units(id: Long) = db.ingredientUnitDao().getForIngredient(id).map { Triple(it.unit, it.factor, it.isSeeded) }

    private suspend fun search(query: String): List<String> = repository.search(query).first().map { it.name }

    private suspend fun addBatch(
        ingredientId: Long,
        amount: Double? = 2.0,
        level: Level? = null,
        location: Location = Location.PANTRY,
        useBy: LocalDate = LocalDate.of(2027, 1, 15),
    ): Long = db.inventoryItemDao().insert(
        InventoryItem(
            kind = InventoryKind.INGREDIENT,
            ingredientId = ingredientId,
            location = location,
            amount = amount,
            level = level,
            useBy = useBy,
            addedAt = Instant.parse("2026-11-01T10:00:00Z"),
        ).toEntity(),
    )

    private suspend fun batches(id: Long) = db.inventoryItemDao().getForIngredient(id).map { it.toModel() }

    // --- fields and user_modified ---

    @Test
    fun `every editable field is saved`() = runTest {
        val id = insert(seedKey = "garlic")
        val edited = model(id).copy(
            categoryId = dairyId,
            trackingMode = TrackingMode.EXACT,
            baseUnit = BaseUnit.GRAM,
            eachUnitName = null,
            usualLocation = Location.FRIDGE,
            pantryDays = 60,
            fridgeDays = 14,
            freezerDays = null,
            openedDays = 7,
            openedLocation = Location.FRIDGE,
            protein = Protein.TOFU,
            keepStockedMin = 250.0,
        )

        repository.updateIngredient(edited, units = listOf(UnitEdit("clove", 5.0)))

        assertEquals(edited.copy(userModified = true, shelfLifeSource = ShelfLifeSource.CUSTOM), model(id))
        assertEquals(listOf(Triple("clove", 5.0, false)), units(id))
    }

    @Test
    fun `editing a seeded ingredient marks it user-modified`() = runTest {
        val id = insert(seedKey = "garlic")

        repository.updateIngredient(model(id).copy(usualLocation = Location.FRIDGE))

        assertTrue(stored(id).userModified)
    }

    @Test
    fun `editing a custom ingredient never marks it user-modified`() = runTest {
        val id = insert(seedKey = null)

        repository.updateIngredient(model(id).copy(usualLocation = Location.FRIDGE), aliases = listOf("ajo"))

        assertFalse(stored(id).userModified)
    }

    @Test
    fun `saving without changes leaves a seeded ingredient unmodified`() = runTest {
        val id = insert(seedKey = "garlic", aliases = arrayOf("ajo" to true))

        repository.updateIngredient(model(id), aliases = listOf("Ajo"), units = emptyList())

        assertFalse(stored(id).userModified)
        assertEquals(ShelfLifeSource.FOODKEEPER, stored(id).shelfLifeSource)
    }

    @Test
    fun `changing only keep stocked leaves a seeded ingredient unmodified`() = runTest {
        val id = insert(seedKey = "garlic")

        repository.updateIngredient(model(id).copy(keepStockedMin = 3.0))

        assertEquals(3.0, stored(id).keepStockedMin!!, 0.0)
        assertFalse(stored(id).userModified)
        repository.updateIngredient(model(id).copy(keepStockedMin = null))
        assertNull(stored(id).keepStockedMin)
        assertFalse(stored(id).userModified)
    }

    @Test
    fun `seed key, user-modified and shelf-life source come from the stored row`() = runTest {
        val id = insert(seedKey = "garlic")
        repository.updateIngredient(model(id).copy(usualLocation = Location.FRIDGE))

        repository.updateIngredient(
            model(id).copy(seedKey = null, userModified = false, shelfLifeSource = ShelfLifeSource.HEALTH_CANADA),
        )

        assertEquals("garlic", stored(id).seedKey)
        assertTrue(stored(id).userModified)
        assertEquals(ShelfLifeSource.FOODKEEPER, stored(id).shelfLifeSource)
    }

    @Test
    fun `updating a missing ingredient does nothing`() = runTest {
        val ghost = model(insert()).copy(id = 999)

        repository.updateIngredient(ghost, aliases = listOf("ghost"))

        assertNull(db.ingredientDao().getById(999))
        assertEquals(emptyList<String>(), search("ghost"))
    }

    // --- shelf life ---

    @Test
    fun `a shelf-life edit becomes custom and leaves existing stock's use-by dates alone`() = runTest {
        val id = insert(seedKey = "garlic")
        val batch = addBatch(id, useBy = LocalDate.of(2027, 1, 30))

        repository.updateIngredient(model(id).copy(pantryDays = 30))

        assertEquals(30, stored(id).pantryDays)
        assertEquals(ShelfLifeSource.CUSTOM, stored(id).shelfLifeSource)
        assertEquals(LocalDate.of(2027, 1, 30), batches(id).single { it.id == batch }.useBy)
    }

    @Test
    fun `never-expires and opened shelf life count as shelf-life edits`() = runTest {
        val id = insert()
        repository.updateIngredient(model(id).copy(neverExpires = true))
        assertEquals(ShelfLifeSource.CUSTOM, stored(id).shelfLifeSource)

        val other = insert(name = "Canned tomatoes")
        repository.updateIngredient(model(other).copy(openedDays = 5, openedLocation = Location.FRIDGE))
        assertEquals(ShelfLifeSource.CUSTOM, stored(other).shelfLifeSource)
    }

    // --- keep stocked and units validation ---

    @Test
    fun `keep stocked is only for exact tracking and must be positive`() = runTest {
        val id = insert()

        assertThrowsIllegalArgument {
            repository.updateIngredient(model(id).copy(trackingMode = TrackingMode.LEVEL, keepStockedMin = 1.0))
        }
        assertThrowsIllegalArgument { repository.updateIngredient(model(id).copy(keepStockedMin = 0.0)) }
        assertEquals(TrackingMode.EXACT, stored(id).trackingMode)

        repository.updateIngredient(model(id).copy(trackingMode = TrackingMode.LEVEL, keepStockedMin = null))
        assertEquals(TrackingMode.LEVEL, stored(id).trackingMode)
    }

    @Test
    fun `each unit name goes with the each base unit only`() = runTest {
        val id = insert()

        assertThrowsIllegalArgument { repository.updateIngredient(model(id).copy(eachUnitName = " ")) }
        assertThrowsIllegalArgument {
            repository.updateIngredient(model(id).copy(baseUnit = BaseUnit.GRAM, keepStockedMin = null), units = emptyList())
        }
        repository.updateIngredient(model(id).copy(eachUnitName = "head"))
        assertEquals("head", stored(id).eachUnitName)
    }

    @Test
    fun `a base-unit change needs the units restated`() = runTest {
        val id = insert()

        assertThrowsIllegalArgument {
            repository.updateIngredient(model(id).copy(baseUnit = BaseUnit.GRAM, eachUnitName = null, keepStockedMin = null))
        }

        repository.updateIngredient(
            model(id).copy(baseUnit = BaseUnit.GRAM, eachUnitName = null, keepStockedMin = 100.0),
            units = listOf(UnitEdit("bulb", 50.0)),
        )
        assertEquals(BaseUnit.GRAM, stored(id).baseUnit)
        assertEquals(listOf(Triple("bulb", 50.0, false)), units(id))
    }

    // --- tracking-mode switch ---

    @Test
    fun `switching to level converts every batch with the supplied levels`() = runTest {
        val id = insert(seedKey = "garlic")
        val pantry = addBatch(id, amount = 3.0, location = Location.PANTRY)
        val freezer = addBatch(id, amount = 1.0, location = Location.FREEZER, useBy = LocalDate.of(2027, 9, 1))

        repository.updateIngredient(
            model(id).copy(trackingMode = TrackingMode.LEVEL, keepStockedMin = null),
            stock = mapOf(pantry to StockCount.AtLevel(Level.FULL), freezer to StockCount.AtLevel(Level.LOW)),
        )

        val after = batches(id).associateBy { it.id }
        assertEquals(Level.FULL, after.getValue(pantry).level)
        assertNull(after.getValue(pantry).amount)
        assertEquals(Level.LOW, after.getValue(freezer).level)
        assertEquals(Location.FREEZER, after.getValue(freezer).location)
        assertEquals(LocalDate.of(2027, 9, 1), after.getValue(freezer).useBy)
        assertEquals(TrackingMode.LEVEL, stored(id).trackingMode)
    }

    @Test
    fun `switching to exact converts every batch with the supplied amounts and records adjust events`() = runTest {
        val id = insert()
        repository.updateIngredient(model(id).copy(trackingMode = TrackingMode.LEVEL, keepStockedMin = null))
        val first = addBatch(id, amount = null, level = Level.FULL)
        val second = addBatch(id, amount = null, level = Level.LOW, location = Location.FRIDGE)
        val before = batches(id).associateBy { it.id }

        repository.updateIngredient(
            model(id).copy(trackingMode = TrackingMode.EXACT),
            stock = mapOf(first to StockCount.Amount(4.0), second to StockCount.Amount(1.0)),
        )

        val after = batches(id).associateBy { it.id }
        assertEquals(4.0, after.getValue(first).amount!!, 0.0)
        assertNull(after.getValue(first).level)
        assertEquals(1.0, after.getValue(second).amount!!, 0.0)

        val events = listOf(first, second).map { db.inventoryEventDao().getForItem(it).single().toModel() }
        events.forEach {
            assertEquals(EventType.ADJUST, it.type)
            assertEquals(id, it.ingredientId)
            assertEquals(now, it.occurredAt)
        }
        assertEquals(1, events.map { it.actionId }.distinct().size)
        assertEquals(before.getValue(first), events[0].itemSnapshot)
        assertEquals(4.0, events[0].amountDelta!!, 0.0)
        assertNull(events[0].levelAfter)
    }

    @Test
    fun `a missing or wrong-kind stock entry saves nothing`() = runTest {
        val id = insert()
        val first = addBatch(id, amount = 2.0)
        val second = addBatch(id, amount = 1.0)
        val toLevel = model(id).copy(trackingMode = TrackingMode.LEVEL, keepStockedMin = null, usualLocation = Location.FRIDGE)

        assertThrowsIllegalArgument {
            repository.updateIngredient(toLevel, stock = mapOf(first to StockCount.AtLevel(Level.FULL)))
        }
        assertThrowsIllegalArgument {
            repository.updateIngredient(
                toLevel,
                stock = mapOf(first to StockCount.AtLevel(Level.FULL), second to StockCount.Amount(1.0)),
            )
        }

        assertEquals(TrackingMode.EXACT, stored(id).trackingMode)
        assertEquals(Location.PANTRY, stored(id).usualLocation)
        assertEquals(listOf(2.0, 1.0), batches(id).map { it.amount })
        assertEquals(emptyList<Any>(), db.inventoryEventDao().getForItem(first))
    }

    @Test
    fun `switching with nothing in stock needs no counts`() = runTest {
        val id = insert()

        repository.updateIngredient(model(id).copy(trackingMode = TrackingMode.LEVEL, keepStockedMin = null))

        assertEquals(TrackingMode.LEVEL, stored(id).trackingMode)
    }

    @Test
    fun `turning always on hand on leaves every batch as it is and clears keep stocked`() = runTest {
        val id = insert()
        val batch = addBatch(id, amount = 2.0)

        repository.updateIngredient(model(id).copy(trackingMode = TrackingMode.ALWAYS_ON_HAND, keepStockedMin = null))

        assertEquals(TrackingMode.ALWAYS_ON_HAND, stored(id).trackingMode)
        assertNull(stored(id).keepStockedMin)
        assertEquals(2.0, batches(id).single().amount!!, 0.0)
        assertEquals(emptyList<Any>(), db.inventoryEventDao().getForItem(batch))
    }

    @Test
    fun `always on hand can't be kept stocked`() = runTest {
        val id = insert()

        assertThrowsIllegalArgument {
            repository.updateIngredient(model(id).copy(trackingMode = TrackingMode.ALWAYS_ON_HAND, keepStockedMin = 1.0))
        }
    }

    @Test
    fun `turning always on hand off needs counts only for batches that don't fit the new mode`() = runTest {
        val id = insert()
        val exactBatch = addBatch(id, amount = 2.0)
        repository.updateIngredient(model(id).copy(trackingMode = TrackingMode.ALWAYS_ON_HAND, keepStockedMin = null))

        // Back to Exact in the same unit: the amount batch still holds.
        repository.updateIngredient(model(id).copy(trackingMode = TrackingMode.EXACT))
        assertEquals(TrackingMode.EXACT, stored(id).trackingMode)
        assertEquals(2.0, batches(id).single().amount!!, 0.0)
        assertEquals(emptyList<Any>(), db.inventoryEventDao().getForItem(exactBatch))

        // To Level from always on hand: the amount batch needs a level.
        repository.updateIngredient(model(id).copy(trackingMode = TrackingMode.ALWAYS_ON_HAND, keepStockedMin = null))
        val toLevel = model(id).copy(trackingMode = TrackingMode.LEVEL)
        assertThrowsIllegalArgument { repository.updateIngredient(toLevel) }
        repository.updateIngredient(toLevel, stock = mapOf(exactBatch to StockCount.AtLevel(Level.LOW)))
        assertEquals(Level.LOW, batches(id).single().level)
    }

    @Test
    fun `fitsAfterAlwaysOnHand keeps amounts for exact in the same unit and levels for level`() {
        assertTrue(fitsAfterAlwaysOnHand(2.0, null, TrackingMode.EXACT, sameUnit = true))
        assertFalse(fitsAfterAlwaysOnHand(2.0, null, TrackingMode.EXACT, sameUnit = false))
        assertFalse(fitsAfterAlwaysOnHand(null, Level.FULL, TrackingMode.EXACT, sameUnit = true))
        assertTrue(fitsAfterAlwaysOnHand(null, Level.FULL, TrackingMode.LEVEL, sameUnit = false))
        assertFalse(fitsAfterAlwaysOnHand(2.0, null, TrackingMode.LEVEL, sameUnit = true))
        assertTrue(fitsAfterAlwaysOnHand(2.0, null, TrackingMode.ALWAYS_ON_HAND, sameUnit = false))
    }

    @Test
    fun `stock is untouched when tracking does not change`() = runTest {
        val id = insert()
        val batch = addBatch(id, amount = 2.0)

        repository.updateIngredient(model(id).copy(pantryDays = 10), stock = mapOf(batch to StockCount.Amount(9.0)))

        assertEquals(2.0, batches(id).single().amount!!, 0.0)
        assertEquals(emptyList<Any>(), db.inventoryEventDao().getForItem(batch))
    }

    @Test
    fun `an exact base-unit change in stock needs new amounts`() = runTest {
        val id = insert()
        val batch = addBatch(id, amount = 2.0)
        val toGrams = model(id).copy(baseUnit = BaseUnit.GRAM, eachUnitName = null, keepStockedMin = null)

        assertThrowsIllegalArgument { repository.updateIngredient(toGrams, units = emptyList()) }

        repository.updateIngredient(toGrams, units = emptyList(), stock = mapOf(batch to StockCount.Amount(120.0)))
        assertEquals(120.0, batches(id).single().amount!!, 0.0)
        assertEquals(120.0, db.inventoryEventDao().getForItem(batch).single().amountDelta!!, 0.0)
    }

    @Test
    fun `observeStock lists the ingredient's batches`() = runTest {
        val id = insert()
        val other = insert(name = "Onion")
        val batch = addBatch(id)
        addBatch(other)

        assertEquals(listOf(batch), repository.observeStock(id).first().map { it.id })
    }

    // --- aliases ---

    @Test
    fun `aliases are replaced, keeping the seeded flag of those that stay, and search follows`() = runTest {
        val id = insert(seedKey = "garlic", aliases = arrayOf("ajo" to true, "stinking rose" to true))

        repository.updateIngredient(model(id), aliases = listOf(" Ajo ", "Knoblauch", "", "knoblauch"))

        assertEquals(listOf("ajo" to true, "knoblauch" to false), aliases(id))
        assertEquals(listOf("Garlic"), search("knob"))
        assertEquals(emptyList<String>(), search("stinking"))
        assertTrue(stored(id).userModified)
    }

    @Test
    fun `a taken alias rolls back the whole save`() = runTest {
        insert(name = "Onion", aliases = arrayOf("allium" to false))
        val id = insert(aliases = arrayOf("ajo" to false))

        assertConstraintViolation {
            repository.updateIngredient(model(id).copy(pantryDays = 5), aliases = listOf("allium"))
        }

        assertEquals(90, stored(id).pantryDays)
        assertEquals(listOf("ajo" to false), aliases(id))
        assertEquals(listOf("Garlic"), search("ajo"))
    }

    @Test
    fun `removing a seeded alias marks a seeded ingredient user-modified, removing a learned one does not`() = runTest {
        val id = insert(seedKey = "garlic", aliases = arrayOf("ajo" to true, "knoblauch" to false))
        val (seeded, learned) = db.ingredientAliasDao().getForIngredient(id)

        repository.removeAlias(learned.id)
        assertFalse(stored(id).userModified)

        repository.removeAlias(seeded.id)
        assertTrue(stored(id).userModified)
        assertEquals(emptyList<String>(), search("ajo"))
    }

    @Test
    fun `adding a learned alias does not mark a seeded ingredient`() = runTest {
        val id = insert(seedKey = "garlic")

        repository.addAlias(id, "ajo")

        assertFalse(stored(id).userModified)
    }

    // --- units ---

    @Test
    fun `units are added, updated and removed, keeping the seeded flag of those that stay`() = runTest {
        val id = insert(seedKey = "garlic")
        db.ingredientUnitDao().insertAll(
            listOf(
                IngredientUnitEntity(ingredientId = id, unit = "clove", factor = 0.1, isSeeded = true),
                IngredientUnitEntity(ingredientId = id, unit = "head", factor = 1.0, isSeeded = true),
            ),
        )

        db.ingredientUnitDao().insert(IngredientUnitEntity(ingredientId = id, unit = "fl oz", factor = 30.0, isSeeded = true))

        repository.updateIngredient(
            model(id),
            units = listOf(UnitEdit("Clove ", 0.08), UnitEdit("braid", 12.0), UnitEdit("fl  oz", 30.0)),
        )

        assertEquals(
            listOf(Triple("braid", 12.0, false), Triple("clove", 0.08, true), Triple("fl oz", 30.0, true)),
            units(id),
        )
        assertTrue(stored(id).userModified)
    }

    @Test
    fun `bad units are rejected and nothing is saved`() = runTest {
        val id = insert()

        assertThrowsIllegalArgument { repository.updateIngredient(model(id), units = listOf(UnitEdit("clove", 0.0))) }
        assertThrowsIllegalArgument { repository.updateIngredient(model(id), units = listOf(UnitEdit(" ", 1.0))) }
        assertThrowsIllegalArgument {
            repository.updateIngredient(model(id), units = listOf(UnitEdit("clove", 0.1), UnitEdit("Clove", 0.2)))
        }
        assertThrowsIllegalArgument {
            repository.updateIngredient(model(id), units = listOf(UnitEdit("clove", 0.1), UnitEdit("cloves", 0.2)))
        }
        assertThrowsIllegalArgument {
            repository.updateIngredient(model(id), units = listOf(UnitEdit("tablespoon", 15.0), UnitEdit("tbsp", 14.0)))
        }
        assertEquals(emptyList<Any>(), units(id))
    }
}
