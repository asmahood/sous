package com.asmahood.sous.data.catalog

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientNutritionEntity
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.data.db.mapper.toEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.data.seed.SeedDatabase
import com.asmahood.sous.data.seed.SeedMerger
import com.asmahood.sous.data.seed.TestSeed
import com.asmahood.sous.data.settings.OfflineSettingsRepository
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import java.io.File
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class IngredientResetTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val now = Instant.parse("2026-12-02T12:00:00Z")
    private lateinit var db: SousDatabase
    private lateinit var seedFile: File
    private lateinit var repository: OfflineCatalogRepository

    private val seed = TestSeed(version = 1)
        .category("Produce")
        .category("Herbs")
        .ingredient(
            "green-onion",
            "Green onion",
            aliases = listOf("scallion", "spring onion"),
            units = mapOf("bunch" to 100.0),
            caloriesKcal = 32.0,
        )
        .ingredient("cilantro", "Cilantro", "Herbs", aliases = listOf("coriander"))
        .ingredient("paprika", "Paprika", "Herbs", trackingMode = "LEVEL")

    @Before
    fun setUp() = runTest {
        db = inMemoryDatabase()
        seedFile = seed.writeTo(File(tmp.root, "seed.db"))
        val seedDatabase = SeedDatabase { seedFile }
        val settings = OfflineSettingsRepository(
            PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { File(tmp.root, "settings.preferences_pb") }),
        )
        SeedMerger(db, seedDatabase, settings).mergeIfNeeded()
        repository = OfflineCatalogRepository(db, seedDatabase, Clock.fixed(now, ZoneOffset.UTC))
    }

    @After
    fun tearDown() = db.close()

    // --- helpers ---

    private data class Snapshot(
        val ingredient: IngredientEntity,
        val aliases: List<Pair<String, Boolean>>,
        val units: List<Triple<String, Double, Boolean>>,
        val nutrition: IngredientNutritionEntity?,
    )

    private suspend fun idOf(seedKey: String): Long = db.ingredientDao().getAll().single { it.seedKey == seedKey }.id

    private suspend fun stored(id: Long): IngredientEntity = db.ingredientDao().getById(id)!!

    private suspend fun model(id: Long): Ingredient = stored(id).toModel()

    private suspend fun aliases(id: Long) = db.ingredientAliasDao().getForIngredient(id).map { it.alias to it.isSeeded }

    private suspend fun units(id: Long) = db.ingredientUnitDao().getForIngredient(id).map { Triple(it.unit, it.factor, it.isSeeded) }

    private suspend fun nutrition(id: Long) = db.ingredientNutritionDao().observeForIngredient(id).first()

    private suspend fun snapshot(id: Long) = Snapshot(stored(id), aliases(id), units(id), nutrition(id))

    private suspend fun search(query: String): List<String> = repository.search(query).first().map { it.name }

    private suspend fun addBatch(ingredientId: Long, amount: Double? = 200.0, level: Level? = null): Long =
        db.inventoryItemDao().insert(
            InventoryItem(
                kind = InventoryKind.INGREDIENT,
                ingredientId = ingredientId,
                location = Location.FRIDGE,
                amount = amount,
                level = level,
                useBy = LocalDate.of(2026, 12, 9),
                addedAt = Instant.parse("2026-12-01T10:00:00Z"),
            ).toEntity(),
        )

    /** Changes every seeded field of green onion, removes its seeded aliases and changes its unit. */
    private suspend fun editGreenOnion(): Long {
        val id = idOf("green-onion")
        repository.updateIngredient(
            model(id).copy(
                name = "Leek top",
                categoryId = stored(idOf("cilantro")).categoryId,
                baseUnit = BaseUnit.EACH,
                eachUnitName = "stalk",
                usualLocation = Location.PANTRY,
                pantryDays = 3,
                fridgeDays = 10,
                freezerDays = 60,
                openedDays = 2,
                openedLocation = Location.FRIDGE,
                protein = Protein.TOFU,
            ),
            aliases = emptyList(),
            units = listOf(UnitEdit("bunch", 6.0)),
        )
        return id
    }

    // --- restoring the seed ---

    @Test
    fun `edit then reset restores the seed's fields, aliases, units and nutrition`() = runTest {
        val id = idOf("green-onion")
        val seeded = snapshot(id)
        editGreenOnion()
        assertTrue(model(id).userModified)

        assertEquals(ResetIngredientResult.Reset, repository.resetIngredient(id))

        assertEquals(seeded, snapshot(id))
        assertFalse(model(id).userModified)
        assertFalse(model(id).canResetToDefault)
        assertEquals(ShelfLifeSource.FOODKEEPER, model(id).shelfLifeSource)
    }

    @Test
    fun `reset values equal the bundled seed row`() = runTest {
        val id = editGreenOnion()

        repository.resetIngredient(id)

        val row = SeedDatabase { seedFile }.ingredient("green-onion")!!
        val produce = db.categoryDao().observeAll().first().single { it.name == row.categoryName }
        assertEquals(row.ingredient.copy(id = id, categoryId = produce.id), stored(id))
        assertEquals(row.aliases.map { it to true }, aliases(id))
        assertEquals(row.units.map { Triple(it.unit, it.factor, true) }, units(id))
        assertEquals(row.nutrition!!.copy(ingredientId = id), nutrition(id))
    }

    @Test
    fun `reset keeps the id and the keep-stocked minimum`() = runTest {
        val id = editGreenOnion()
        repository.updateIngredient(model(id).copy(keepStockedMin = 50.0))

        repository.resetIngredient(id)

        assertEquals(id, idOf("green-onion"))
        assertEquals(50.0, model(id).keepStockedMin!!, 0.0)
    }

    @Test
    fun `the keep-stocked minimum is cleared when the seed is level-tracked`() = runTest {
        val id = idOf("paprika")
        repository.updateIngredient(model(id).copy(trackingMode = TrackingMode.EXACT, keepStockedMin = 50.0))
        assertTrue(model(id).userModified)

        assertEquals(ResetIngredientResult.Reset, repository.resetIngredient(id))

        assertEquals(TrackingMode.LEVEL, model(id).trackingMode)
        assertNull(model(id).keepStockedMin)
    }

    @Test
    fun `the user's own units are dropped when the reset changes the base unit`() = runTest {
        val id = editGreenOnion()
        repository.updateIngredient(model(id), units = listOf(UnitEdit("bunch", 6.0), UnitEdit("handful", 2.0)))
        assertEquals(BaseUnit.EACH, model(id).baseUnit)

        repository.resetIngredient(id)

        assertEquals(BaseUnit.GRAM, model(id).baseUnit)
        assertEquals(listOf(Triple("bunch", 100.0, true)), units(id))
    }

    @Test
    fun `the user's own aliases and units are kept`() = runTest {
        val id = idOf("green-onion")
        repository.addAlias(id, "green stuff")
        repository.updateIngredient(
            model(id).copy(fridgeDays = 3),
            units = listOf(UnitEdit("bunch", 100.0), UnitEdit("handful", 20.0)),
        )

        repository.resetIngredient(id)

        assertEquals(listOf("green stuff" to false, "scallion" to true, "spring onion" to true), aliases(id))
        assertEquals(listOf(Triple("bunch", 100.0, true), Triple("handful", 20.0, false)), units(id))
    }

    @Test
    fun `removed seeded aliases come back and a re-typed one is seeded again`() = runTest {
        val id = idOf("green-onion")
        val aliasIds = db.ingredientAliasDao().getForIngredient(id).associate { it.alias to it.id }
        repository.removeAlias(aliasIds.getValue("scallion"))
        repository.removeAlias(aliasIds.getValue("spring onion"))
        repository.addAlias(id, "spring onion")
        assertEquals(listOf("spring onion" to false), aliases(id))

        repository.resetIngredient(id)

        assertEquals(listOf("scallion" to true, "spring onion" to true), aliases(id))
    }

    @Test
    fun `a removed seeded unit comes back and replaces a user unit with the same name`() = runTest {
        val id = idOf("green-onion")
        repository.updateIngredient(model(id), units = listOf(UnitEdit("bunches", 70.0)))
        assertEquals(listOf(Triple("bunches", 70.0, false)), units(id))

        repository.resetIngredient(id)

        assertEquals(listOf(Triple("bunch", 100.0, true)), units(id))
    }

    @Test
    fun `nutrition the user entered or linked is replaced by the seed's`() = runTest {
        val id = editGreenOnion()
        val seeded = nutrition(id)
        db.ingredientNutritionDao().upsert(
            seeded!!.copy(cnfFoodCode = 42, cnfFoodName = "Leek, raw", caloriesKcal = 40.0, source = NutritionSource.USER),
        )

        repository.resetIngredient(id)

        assertEquals(seeded, nutrition(id))
        assertEquals(NutritionSource.SEED, nutrition(id)!!.source)
    }

    @Test
    fun `nutrition the user added is removed when the seed has none`() = runTest {
        val id = idOf("cilantro")
        db.ingredientDao().markUserModified(id)
        db.ingredientNutritionDao().upsert(IngredientNutritionEntity(
            ingredientId = id, cnfFoodCode = 42, cnfFoodName = "Coriander, raw", servingGrams = 5.0,
            caloriesKcal = 23.0, fatG = null, satTransFatG = null, cholesterolMg = null, sodiumMg = null,
            carbohydrateG = null, fibreG = null, sugarsG = null, proteinG = null, potassiumMg = null,
            calciumMg = null, ironMg = null, source = NutritionSource.USER,
        ))

        assertEquals(ResetIngredientResult.Reset, repository.resetIngredient(id))

        assertNull(nutrition(id))
    }

    @Test
    fun `search follows the reset`() = runTest {
        val id = editGreenOnion()
        assertEquals(listOf("Leek top"), search("leek"))
        assertEquals(emptyList<String>(), search("scallion"))

        repository.resetIngredient(id)

        assertEquals(emptyList<String>(), search("leek"))
        assertEquals(listOf("Green onion"), search("scallion"))
        assertEquals(listOf("Green onion"), search("green onion"))
    }

    // --- when reset is offered ---

    @Test
    fun `only edited seeded ingredients can be reset`() = runTest {
        val custom = model(idOf("cilantro")).copy(id = 0, name = "Lovage", seedKey = null)
        val customId = (repository.addIngredient(custom) as AddIngredientResult.Added).id
        val unedited = idOf("cilantro")

        assertFalse(model(customId).canResetToDefault)
        assertFalse(model(unedited).canResetToDefault)
        assertEquals(ResetIngredientResult.NotResettable, repository.resetIngredient(customId))
        assertEquals(ResetIngredientResult.NotResettable, repository.resetIngredient(unedited))
        assertEquals(ResetIngredientResult.NotFound, repository.resetIngredient(9_999))

        val edited = editGreenOnion()
        assertTrue(model(edited).canResetToDefault)
    }

    @Test
    fun `an ingredient the seed no longer has can't be reset`() = runTest {
        val produce = stored(idOf("green-onion")).categoryId
        val id = db.ingredientDao().insert(ingredient(produce, name = "Ramp", seedKey = "ramp").copy(userModified = true))

        assertEquals(ResetIngredientResult.NotInSeed, repository.resetIngredient(id))
        assertEquals("Ramp", model(id).name)
        assertTrue(model(id).userModified)
    }

    // --- stock ---

    @Test
    fun `undoing a tracking-mode change asks for the stock first`() = runTest {
        val id = idOf("green-onion")
        val batch = addBatch(id)
        repository.updateIngredient(
            model(id).copy(trackingMode = TrackingMode.LEVEL, keepStockedMin = null),
            stock = mapOf(batch to StockCount.AtLevel(Level.LOW)),
        )
        val edited = snapshot(id)

        val result = repository.resetIngredient(id)

        assertTrue(result is ResetIngredientResult.NeedsStock)
        result as ResetIngredientResult.NeedsStock
        assertEquals(TrackingMode.EXACT, result.trackingMode)
        assertEquals(BaseUnit.GRAM, result.baseUnit)
        assertEquals(listOf(batch), result.batches.map { it.id })
        assertEquals(edited, snapshot(id))

        assertEquals(ResetIngredientResult.Reset, repository.resetIngredient(id, mapOf(batch to StockCount.Amount(150.0))))

        assertEquals(TrackingMode.EXACT, model(id).trackingMode)
        val item = db.inventoryItemDao().getForIngredient(id).single()
        assertEquals(150.0, item.amount!!, 0.0)
        assertNull(item.level)
        val event = db.inventoryEventDao().getForItem(batch).last().toModel()
        assertEquals(EventType.ADJUST, event.type)
        assertEquals(Level.LOW, event.itemSnapshot!!.level)
    }

    @Test
    fun `stock stays as it is when the tracking doesn't change`() = runTest {
        val id = idOf("green-onion")
        val batch = addBatch(id, amount = 80.0)
        repository.updateIngredient(model(id).copy(fridgeDays = 3))

        assertEquals(ResetIngredientResult.Reset, repository.resetIngredient(id))

        assertEquals(80.0, db.inventoryItemDao().getForIngredient(id).single().amount!!, 0.0)
        assertEquals(emptyList<Any>(), db.inventoryEventDao().getForItem(batch))
    }

    // --- conflicts ---

    @Test
    fun `reset is refused when another ingredient has the seed's name`() = runTest {
        val id = editGreenOnion()
        val custom = model(idOf("cilantro")).copy(id = 0, name = "Green onion", seedKey = null)
        val customId = (repository.addIngredient(custom) as AddIngredientResult.Added).id
        val edited = snapshot(id)

        val result = repository.resetIngredient(id)

        assertEquals(
            ResetIngredientResult.Conflict(
                name = DuplicateIngredient(model(customId), entered = "Green onion", matchedAlias = null),
                aliases = emptyList(),
            ),
            result,
        )
        assertEquals(edited, snapshot(id))
    }

    @Test
    fun `reset is refused when another ingredient has a seeded alias`() = runTest {
        val id = editGreenOnion()
        val cilantro = idOf("cilantro")
        repository.addAlias(cilantro, "scallion")
        val edited = snapshot(id)

        val result = repository.resetIngredient(id)

        assertEquals(
            ResetIngredientResult.Conflict(
                name = null,
                aliases = listOf(DuplicateIngredient(model(cilantro), entered = "scallion", matchedAlias = "scallion")),
            ),
            result,
        )
        assertEquals(edited, snapshot(id))
    }

    @Test
    fun `a name differing only in case or plural is a conflict`() = runTest {
        val id = editGreenOnion()
        val custom = model(idOf("cilantro")).copy(id = 0, name = "green Onions", seedKey = null)
        val customId = (repository.addIngredient(custom) as AddIngredientResult.Added).id
        val edited = snapshot(id)

        val result = repository.resetIngredient(id)

        assertEquals(
            ResetIngredientResult.Conflict(
                name = DuplicateIngredient(model(customId), entered = "Green onion", matchedAlias = null),
                aliases = emptyList(),
            ),
            result,
        )
        assertEquals(edited, snapshot(id))
    }

    @Test
    fun `another ingredient's name matching a seeded alias is a conflict`() = runTest {
        val id = editGreenOnion()
        val custom = model(idOf("cilantro")).copy(id = 0, name = "Scallions", seedKey = null)
        val customId = (repository.addIngredient(custom) as AddIngredientResult.Added).id

        val result = repository.resetIngredient(id)

        assertEquals(
            ResetIngredientResult.Conflict(
                name = null,
                aliases = listOf(DuplicateIngredient(model(customId), entered = "scallion", matchedAlias = null)),
            ),
            result,
        )
    }

    @Test
    fun `another ingredient's alias matching the seed's name is a conflict`() = runTest {
        val id = editGreenOnion()
        val cilantro = idOf("cilantro")
        repository.addAlias(cilantro, "green onion")
        val edited = snapshot(id)

        val result = repository.resetIngredient(id)

        assertEquals(
            ResetIngredientResult.Conflict(
                name = DuplicateIngredient(model(cilantro), entered = "Green onion", matchedAlias = "green onion"),
                aliases = emptyList(),
            ),
            result,
        )
        assertEquals(edited, snapshot(id))
    }
}
