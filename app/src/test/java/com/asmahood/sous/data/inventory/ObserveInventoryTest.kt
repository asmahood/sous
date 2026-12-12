package com.asmahood.sous.data.inventory

import app.cash.turbine.test
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.SousTestRunner
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Observing the inventory list: by location, grouped batches, leftovers and search. */
@RunWith(SousTestRunner::class)
class ObserveInventoryTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        f.db.ingredientSearchDao().rebuildAll()
    }

    @After
    fun tearDown() = f.db.close()

    private suspend fun list(location: Location? = null, query: String = "") =
        f.repository.observeInventory(location, query).first()

    private suspend fun add(ingredientId: Long, location: Location, amount: Double, unit: String? = null, useBy: LocalDate? = null) =
        f.repository.addItem(InventoryAdd(ingredientId, location, AddQuantity.Exact(amount, unit), useBy = useBy)).outcome().itemId

    private suspend fun addLevel(ingredientId: Long, location: Location, level: Level) =
        f.repository.addItem(InventoryAdd(ingredientId, location, AddQuantity.AtLevel(level))).outcome().itemId

    private suspend fun insert(item: InventoryItemEntity) = f.db.inventoryItemDao().insert(item)

    private fun leftover(name: String, portions: Double, location: Location = Location.FRIDGE) = InventoryItemEntity(
        kind = InventoryKind.LEFTOVER,
        ingredientId = null,
        mealId = null,
        recipeId = null,
        name = name,
        location = location,
        amount = portions,
        level = null,
        useBy = f.today.plusDays(3),
        useByUserSet = false,
        addedAt = f.now,
        openedAt = null,
        frozenAt = null,
    )

    private fun ingredientEntries(entries: List<InventoryEntry>) = entries.filterIsInstance<InventoryEntry.Ingredient>()

    @Test
    fun `an empty inventory lists nothing`() = runTest(dispatcher) {
        assertEquals(emptyList<InventoryEntry>(), list())
    }

    @Test
    fun `a location lists only its own items and all lists every location`() = runTest(dispatcher) {
        add(f.chicken, Location.FRIDGE, 500.0, "g")
        add(f.garlic, Location.PANTRY, 2.0)
        addLevel(f.oil, Location.PANTRY, Level.FULL)

        assertEquals(listOf("Chicken thigh"), list(Location.FRIDGE).map { it.name })
        assertEquals(listOf("Garlic", "Olive oil"), list(Location.PANTRY).map { it.name })
        assertEquals(emptyList<InventoryEntry>(), list(Location.FREEZER))
        assertEquals(listOf("Chicken thigh", "Garlic", "Olive oil"), list().map { it.name })
    }

    @Test
    fun `batches of an ingredient in one location are grouped with their total`() = runTest(dispatcher) {
        val later = add(f.chicken, Location.FRIDGE, 1.0, "kg", useBy = f.today.plusDays(5))
        val sooner = add(f.chicken, Location.FRIDGE, 250.0, "g", useBy = f.today.plusDays(1))

        val entry = ingredientEntries(list(Location.FRIDGE)).single()

        assertEquals(Stock.Amount(1250.0), entry.stock)
        assertEquals(listOf(sooner, later), entry.batches.map { it.itemId })
        assertEquals(listOf(250.0, 1000.0), entry.batches.map { it.amount })
        assertEquals(f.today.plusDays(1), entry.earliestUseBy)
    }

    @Test
    fun `in all, an ingredient has one entry per location`() = runTest(dispatcher) {
        add(f.chicken, Location.FRIDGE, 500.0, "g")
        add(f.chicken, Location.FREEZER, 300.0, "g")
        add(f.chicken, Location.FREEZER, 200.0, "g")

        val entries = ingredientEntries(list())

        assertEquals(listOf(Location.FRIDGE, Location.FREEZER), entries.map { it.location })
        assertEquals(listOf(Stock.Amount(500.0), Stock.Amount(500.0)), entries.map { it.stock })
        assertEquals(listOf(1, 2), entries.map { it.batches.size })
    }

    @Test
    fun `an entry carries the ingredient's name, category, unit, use-by and opened state`() = runTest(dispatcher) {
        f.repository.addItem(
            InventoryAdd(f.salsa, Location.FRIDGE, AddQuantity.Exact(400.0, "ml"), alreadyOpened = true),
        )
        add(f.garlic, Location.PANTRY, 3.0)

        val (garlic, salsa) = ingredientEntries(list())

        assertEquals(f.garlic, garlic.ingredientId)
        assertEquals(BaseUnit.EACH, garlic.baseUnit)
        assertEquals("bulb", garlic.eachUnitName)
        assertEquals("Produce", garlic.category.name)
        assertEquals(1, garlic.category.sortOrder)
        assertNull(garlic.batches.single().openedAt)
        assertEquals(f.today.plusDays(90), garlic.batches.single().useBy)

        assertEquals("Salsa", salsa.name)
        assertEquals(BaseUnit.MILLILITRE, salsa.baseUnit)
        assertNull(salsa.eachUnitName)
        assertEquals(f.now, salsa.batches.single().openedAt)
        assertEquals(f.today.plusDays(14), salsa.earliestUseBy)
        assertEquals(false, salsa.batches.single().useByUserSet)
    }

    @Test
    fun `a never-expiring item has no use-by`() = runTest(dispatcher) {
        addLevel(f.salt, Location.PANTRY, Level.LOW)

        val salt = ingredientEntries(list()).single()

        assertNull(salt.earliestUseBy)
        assertEquals(Stock.AtLevel(Level.LOW), salt.stock)
        assertNull(salt.batches.single().amount)
    }

    @Test
    fun `a level item that is out stays listed`() = runTest(dispatcher) {
        addLevel(f.oil, Location.PANTRY, Level.OUT)

        val oil = ingredientEntries(list(Location.PANTRY)).single()

        assertEquals(Stock.AtLevel(Level.OUT), oil.stock)
        assertEquals(Level.OUT, oil.batches.single().level)
    }

    @Test
    fun `an exact batch at zero is not listed`() = runTest(dispatcher) {
        val kept = add(f.chicken, Location.FRIDGE, 500.0, "g")
        val emptied = add(f.chicken, Location.FRIDGE, 200.0, "g")
        add(f.garlic, Location.PANTRY, 1.0)
        f.db.inventoryItemDao().update(f.items(f.chicken).first { it.id == emptied }.copy(amount = 0.0))
        f.db.inventoryItemDao().update(f.items(f.garlic).single().copy(amount = 0.0))

        val entries = ingredientEntries(list())

        assertEquals(listOf("Chicken thigh"), entries.map { it.name })
        assertEquals(listOf(kept), entries.single().batches.map { it.itemId })
        assertEquals(Stock.Amount(500.0), entries.single().stock)
    }

    @Test
    fun `leftovers are listed one per item with their name and portions`() = runTest(dispatcher) {
        val chili = insert(leftover("Chili", 3.0))
        val soup = insert(leftover("Chili", 1.5, Location.FREEZER))
        insert(leftover("Curry", 0.0))

        val entries = list()

        assertEquals(
            listOf(
                InventoryEntry.Leftover(chili, null, "Chili", Location.FRIDGE, 3.0, f.today.plusDays(3), false, f.now, null),
                InventoryEntry.Leftover(soup, null, "Chili", Location.FREEZER, 1.5, f.today.plusDays(3), false, f.now, null),
            ),
            entries,
        )
        assertEquals(f.today.plusDays(3), entries.first().earliestUseBy)
        assertEquals(listOf("Chili"), list(Location.FREEZER).map { it.name })
    }

    @Test
    fun `entries are ordered by name ignoring case, leftovers among ingredients`() = runTest(dispatcher) {
        add(f.salsa, Location.PANTRY, 100.0, "ml")
        insert(leftover("beef stew", 2.0))
        add(f.chicken, Location.FRIDGE, 100.0, "g")

        assertEquals(listOf("beef stew", "Chicken thigh", "Salsa"), list().map { it.name })
    }

    @Test
    fun `search narrows by ingredient name, plural and several words`() = runTest(dispatcher) {
        add(f.chicken, Location.FRIDGE, 500.0, "g")
        add(f.garlic, Location.PANTRY, 1.0)
        addLevel(f.oil, Location.PANTRY, Level.FULL)

        assertEquals(listOf("Chicken thigh"), list(query = "chick").map { it.name })
        assertEquals(listOf("Chicken thigh"), list(query = "thighs").map { it.name })
        assertEquals(listOf("Olive oil"), list(query = "oil oliv").map { it.name })
        assertEquals(listOf("Garlic"), list(Location.PANTRY, "GARL").map { it.name })
        assertEquals(emptyList<InventoryEntry>(), list(Location.FRIDGE, "garlic"))
        assertEquals(emptyList<InventoryEntry>(), list(query = "beef"))
        assertEquals(3, list(query = "  ").size)
    }

    @Test
    fun `search matches aliases`() = runTest(dispatcher) {
        f.db.ingredientAliasDao().insert(IngredientAliasEntity(ingredientId = f.salsa, alias = "pico de gallo", isSeeded = false))
        f.db.ingredientSearchDao().rebuild(listOf(f.salsa))
        add(f.salsa, Location.PANTRY, 100.0, "ml")
        add(f.garlic, Location.PANTRY, 1.0)

        assertEquals(listOf("Salsa"), list(query = "pico").map { it.name })
    }

    @Test
    fun `search matches leftovers by their label`() = runTest(dispatcher) {
        insert(leftover("Smoky chili", 2.0))
        insert(leftover("Green curry", 1.0))
        add(f.chicken, Location.FRIDGE, 500.0, "g")

        assertEquals(listOf("Smoky chili"), list(query = "chilis").map { it.name })
        assertEquals(listOf("Green curry"), list(query = "curry gre").map { it.name })
        assertEquals(emptyList<InventoryEntry>(), list(query = "moky"))
    }

    @Test
    fun `an open list re-emits when items are added`() = runTest(dispatcher) {
        f.repository.observeInventory(Location.FRIDGE).test {
            assertEquals(emptyList<InventoryEntry>(), awaitItem())

            add(f.chicken, Location.FRIDGE, 500.0, "g")
            assertEquals(Stock.Amount(500.0), ingredientEntries(awaitItem()).single().stock)

            add(f.chicken, Location.FRIDGE, 100.0, "g")
            assertEquals(Stock.Amount(600.0), ingredientEntries(awaitItem()).single().stock)
        }
    }

    @Test
    fun `an open search re-emits when an alias is added`() = runTest(dispatcher) {
        add(f.chicken, Location.FRIDGE, 500.0, "g")

        f.repository.observeInventory(null, "poultry").test {
            assertEquals(emptyList<InventoryEntry>(), awaitItem())

            f.db.ingredientAliasDao().insert(IngredientAliasEntity(ingredientId = f.chicken, alias = "poultry", isSeeded = false))
            f.db.ingredientSearchDao().rebuild(listOf(f.chicken))

            var entries = awaitItem()
            while (entries.isEmpty()) entries = awaitItem()
            assertEquals(listOf("Chicken thigh"), entries.map { it.name })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `an ingredient rename shows in the list`() = runTest(dispatcher) {
        add(f.garlic, Location.PANTRY, 1.0)
        val garlic = f.db.ingredientDao().getById(f.garlic)!!
        f.db.ingredientDao().update(garlic.copy(name = "Garlic bulb"))

        assertEquals("Garlic bulb", list().single().name)
    }
}
