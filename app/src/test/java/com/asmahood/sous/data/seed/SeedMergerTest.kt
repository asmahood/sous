package com.asmahood.sous.data.seed

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.asmahood.sous.data.catalog.OfflineCatalogRepository
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.entity.SubstitutionEntity
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.data.settings.OfflineSettingsRepository
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.SubstitutionSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.SousTestRunner
import java.io.File
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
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

@RunWith(SousTestRunner::class)
class SeedMergerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var db: SousDatabase
    private lateinit var seedFile: File
    private lateinit var settingsFile: File

    @Before
    fun setUp() {
        db = inMemoryDatabase()
        seedFile = File(tmp.root, "seed.db")
        settingsFile = File(tmp.root, "settings.preferences_pb")
    }

    @After
    fun tearDown() = db.close()

    private var settingsRepository: OfflineSettingsRepository? = null

    /** One repository per test: DataStore allows only one instance per file. */
    private fun TestScope.settings(): OfflineSettingsRepository = settingsRepository ?: OfflineSettingsRepository(
        PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { settingsFile }),
    ).also { settingsRepository = it }

    private fun TestScope.merger(seed: TestSeed): SeedMerger {
        val file = seed.writeTo(seedFile)
        return SeedMerger(db, SeedDatabase { file }, settings())
    }

    private val version1
        get() = TestSeed(version = 1)
            .category("Produce")
            .category("Meat & Poultry")
            .ingredient(
                "green-onion",
                "Green onion",
                aliases = listOf("scallion", "spring onion"),
                units = mapOf("bunch" to 100.0),
                caloriesKcal = 32.0,
            )
            .ingredient("chicken-breast", "Chicken breast", "Meat & Poultry", protein = "CHICKEN", caloriesKcal = 120.0)
            .ingredient("cilantro", "Cilantro", protein = "", aliases = listOf("coriander"))
            .ingredient("lemongrass", "Lemongrass", fridgeDays = 14, shelfLifeSource = "SOUS_ESTIMATE")
            .cuisine("Thai")
            .cuisine("Mexican")

    /** Version 2: "apple" sorts first and renumbers every seed id; cilantro and green onion change. */
    private val version2
        get() = TestSeed(version = 2)
            .category("Produce")
            .category("Meat & Poultry")
            .category("Seafood")
            .ingredient("apple", "Apple", fridgeDays = 30, aliases = listOf("apples"))
            .ingredient(
                "green-onion",
                "Green onion",
                fridgeDays = 5,
                aliases = listOf("scallion", "green onions"),
                units = mapOf("bunch" to 90.0, "stalk" to 15.0),
                caloriesKcal = 33.0,
            )
            .ingredient("chicken-breast", "Chicken breast", "Meat & Poultry", protein = "CHICKEN", caloriesKcal = 120.0)
            .ingredient("cilantro", "Cilantro", fridgeDays = 10, aliases = listOf("coriander", "coriander leaf"))
            .ingredient("lemongrass", "Lemongrass", fridgeDays = 14, shelfLifeSource = "SOUS_ESTIMATE")
            .ingredient("shrimp", "Shrimp", "Seafood", protein = "SEAFOOD", aliases = listOf("prawn"))
            .cuisine("Thai")
            .cuisine("Mexican")
            .cuisine("Indian")

    // ---- first run ---------------------------------------------------------

    @Test
    fun `first run imports the whole catalog and stores the seed version`() = runTest {
        assertTrue(merger(version1).mergeIfNeeded())

        assertEquals(listOf("Produce", "Meat & Poultry"), db.categoryDao().observeAll().first().map { it.name })
        assertEquals(
            listOf("Chicken breast", "Cilantro", "Green onion", "Lemongrass"),
            db.ingredientDao().observeAll().first().map { it.name },
        )
        val greenOnion = bySeedKey("green-onion")
        assertEquals(listOf("scallion", "spring onion"), aliases(greenOnion.id))
        assertEquals(listOf("bunch" to 100.0), units(greenOnion.id))
        val nutrition = db.ingredientNutritionDao().observeForIngredient(greenOnion.id).first()!!
        assertEquals(32.0, nutrition.caloriesKcal!!, 0.0)
        assertEquals(NutritionSource.SEED, nutrition.source)
        assertEquals(listOf("Mexican", "Thai"), db.cuisineDao().observeAll().first().map { it.name })
        assertEquals(1, settings().settings.first().appliedSeedVersion)
    }

    @Test
    fun `ingredients point at the user database's categories`() = runTest {
        merger(version1).mergeIfNeeded()

        val meat = db.categoryDao().observeAll().first().single { it.name == "Meat & Poultry" }
        assertEquals(meat.id, bySeedKey("chicken-breast").categoryId)
    }

    @Test
    fun `empty seed protein becomes null and SOUS_ESTIMATE is kept`() = runTest {
        merger(version1).mergeIfNeeded()

        assertNull(bySeedKey("cilantro").protein)
        assertNull(bySeedKey("green-onion").protein)
        assertEquals(Protein.CHICKEN, bySeedKey("chicken-breast").protein)
        assertEquals(ShelfLifeSource.SOUS_ESTIMATE, bySeedKey("lemongrass").shelfLifeSource)
        assertFalse(bySeedKey("lemongrass").userModified)
    }

    @Test
    fun `first run builds search rows from names and aliases`() = runTest {
        merger(version1).mergeIfNeeded()

        assertEquals(listOf(bySeedKey("green-onion").id), search("scallion"))
        assertEquals(listOf(bySeedKey("cilantro").id), search("coriander"))
        assertEquals(listOf(bySeedKey("lemongrass").id), search("lemongrass"))
        assertEquals(4, count("SELECT COUNT(*) FROM ingredient_fts"))
    }

    @Test
    fun `seeded ingredients are searchable through the catalog repository`() = runTest {
        merger(version1).mergeIfNeeded()
        val catalog = OfflineCatalogRepository(db, NoSeed, Clock.systemUTC())

        assertEquals(listOf("Green onion"), catalog.search("scallion").first().map { it.name })
        assertEquals(listOf("Cilantro"), catalog.search("coriander").first().map { it.name })
        assertEquals(listOf("Chicken breast"), catalog.search("chicken").first().map { it.name })
    }

    @Test
    fun `the same version is not merged twice`() = runTest {
        merger(version1).mergeIfNeeded()

        assertFalse(merger(version1).mergeIfNeeded())
    }

    @Test
    fun `an empty database is re-imported even when the version was applied`() = runTest {
        settings().setAppliedSeedVersion(1)

        assertTrue(merger(version1).mergeIfNeeded())
        assertEquals(4, db.ingredientDao().observeAll().first().size)
    }

    // ---- later versions ----------------------------------------------------

    @Test
    fun `a new version inserts new ingredients, categories and cuisines`() = runTest {
        merger(version1).mergeIfNeeded()

        assertTrue(merger(version2).mergeIfNeeded())

        assertEquals(30, bySeedKey("apple").fridgeDays)
        assertEquals(listOf("prawn"), aliases(bySeedKey("shrimp").id))
        val seafood = db.categoryDao().observeAll().first().single { it.name == "Seafood" }
        assertEquals(seafood.id, bySeedKey("shrimp").categoryId)
        assertEquals(listOf("Indian", "Mexican", "Thai"), db.cuisineDao().observeAll().first().map { it.name })
        assertEquals(2, settings().settings.first().appliedSeedVersion)
    }

    @Test
    fun `a new seeded cuisine a custom one already has ignoring case is skipped`() = runTest {
        merger(version1).mergeIfNeeded()
        db.cuisineDao().insert(CuisineEntity(name = "indian", isSeeded = false))

        merger(version2).mergeIfNeeded()

        val cuisines = db.cuisineDao().observeAll().first()
        assertEquals(listOf("indian", "Mexican", "Thai"), cuisines.map { it.name })
        assertFalse(cuisines.first().isSeeded)
    }

    @Test
    fun `renumbered seed ids still map to the same ingredients`() = runTest {
        merger(version1).mergeIfNeeded()
        val idsBefore = listOf("chicken-breast", "cilantro", "green-onion", "lemongrass").associateWith { bySeedKey(it).id }

        merger(version2).mergeIfNeeded()

        idsBefore.forEach { (key, id) -> assertEquals(key, id, bySeedKey(key).id) }
        assertEquals(listOf("green onions", "scallion"), aliases(idsBefore.getValue("green-onion")))
        assertEquals(listOf("coriander", "coriander leaf"), aliases(idsBefore.getValue("cilantro")))
        assertEquals(listOf("bunch" to 90.0, "stalk" to 15.0), units(idsBefore.getValue("green-onion")))
    }

    @Test
    fun `a new version updates unedited ingredients but keeps the user's additions`() = runTest {
        merger(version1).mergeIfNeeded()
        val greenOnion = bySeedKey("green-onion")
        db.ingredientDao().update(greenOnion.copy(keepStockedMin = 2.0))
        db.ingredientAliasDao().insert(IngredientAliasEntity(ingredientId = greenOnion.id, alias = "onion top", isSeeded = false))
        db.ingredientUnitDao().insert(
            IngredientUnitEntity(ingredientId = greenOnion.id, unit = "handful", factor = 20.0, isSeeded = false),
        )

        merger(version2).mergeIfNeeded()

        val updated = bySeedKey("green-onion")
        assertEquals(5, updated.fridgeDays)
        assertEquals(2.0, updated.keepStockedMin!!, 0.0)
        assertEquals(listOf("green onions", "onion top", "scallion"), aliases(greenOnion.id))
        assertEquals(listOf("bunch" to 90.0, "handful" to 20.0, "stalk" to 15.0), units(greenOnion.id))
        assertEquals(33.0, db.ingredientNutritionDao().observeForIngredient(greenOnion.id).first()!!.caloriesKcal!!, 0.0)
    }

    @Test
    fun `a new version updates seeded label nutrition`() = runTest {
        val labelled = { version: Int, label: String, kcal: Double ->
            TestSeed(version).category("Produce").ingredient("whey", "Whey isolate", caloriesKcal = kcal, nutritionLabel = label)
        }
        merger(labelled(1, "Brand A, unflavoured", 380.0)).mergeIfNeeded()
        val whey = bySeedKey("whey")
        val first = db.ingredientNutritionDao().observeForIngredient(whey.id).first()!!
        assertEquals(NutritionSource.SEED_LABEL, first.source)
        assertNull(first.cnfFoodCode)
        assertEquals("Brand A, unflavoured", first.cnfFoodName)

        merger(labelled(2, "Brand B, unflavoured", 393.0)).mergeIfNeeded()

        val updated = db.ingredientNutritionDao().observeForIngredient(whey.id).first()!!
        assertEquals(NutritionSource.SEED_LABEL, updated.source)
        assertEquals("Brand B, unflavoured", updated.cnfFoodName)
        assertEquals(393.0, updated.caloriesKcal!!, 0.0)
    }

    @Test
    fun `the user's own nutrition survives a new version`() = runTest {
        merger(version1).mergeIfNeeded()
        val greenOnion = bySeedKey("green-onion")
        val own = db.ingredientNutritionDao().observeForIngredient(greenOnion.id).first()!!
            .copy(cnfFoodCode = null, cnfFoodName = null, caloriesKcal = 50.0, source = NutritionSource.USER)
        db.ingredientNutritionDao().upsert(own)

        merger(version2).mergeIfNeeded()

        assertEquals(own, db.ingredientNutritionDao().observeForIngredient(greenOnion.id).first())
    }

    @Test
    fun `user-modified ingredients are untouched`() = runTest {
        merger(version1).mergeIfNeeded()
        val cilantro = bySeedKey("cilantro")
        val edited = cilantro.copy(fridgeDays = 3, shelfLifeSource = ShelfLifeSource.CUSTOM, userModified = true)
        db.ingredientDao().update(edited)

        merger(version2).mergeIfNeeded()

        assertEquals(edited, bySeedKey("cilantro"))
        assertEquals(listOf("coriander"), aliases(cilantro.id))
        assertEquals(emptyList<Long>(), search("leaf"))
    }

    @Test
    fun `an edit saved through the catalog repository survives the next seed version`() = runTest {
        merger(version1).mergeIfNeeded()
        val catalog = OfflineCatalogRepository(db, NoSeed, Clock.systemUTC())
        val cilantro = bySeedKey("cilantro")
        catalog.updateIngredient(cilantro.toModel().copy(fridgeDays = 4), aliases = listOf("coriander", "dhania"))

        merger(version2).mergeIfNeeded()

        val after = bySeedKey("cilantro")
        assertTrue(after.userModified)
        assertEquals(4, after.fridgeDays)
        assertEquals(listOf("coriander", "dhania"), aliases(cilantro.id))
    }

    @Test
    fun `a removed seeded alias stays removed after the next seed version`() = runTest {
        merger(version1).mergeIfNeeded()
        val catalog = OfflineCatalogRepository(db, NoSeed, Clock.systemUTC())
        val greenOnion = bySeedKey("green-onion")
        val scallion = db.ingredientAliasDao().getForIngredient(greenOnion.id).single { it.alias == "scallion" }
        catalog.removeAlias(scallion.id)

        merger(version2).mergeIfNeeded()

        assertEquals(listOf("spring onion"), aliases(greenOnion.id))
    }

    @Test
    fun `a keep-stocked edit alone still takes seed updates and keeps the minimum`() = runTest {
        merger(version1).mergeIfNeeded()
        val catalog = OfflineCatalogRepository(db, NoSeed, Clock.systemUTC())
        catalog.updateIngredient(bySeedKey("green-onion").toModel().copy(keepStockedMin = 2.0))

        merger(version2).mergeIfNeeded()

        val after = bySeedKey("green-onion")
        assertFalse(after.userModified)
        assertEquals(5, after.fridgeDays)
        assertEquals(2.0, after.keepStockedMin!!, 0.0)
    }

    @Test
    fun `search rows follow updated aliases`() = runTest {
        merger(version1).mergeIfNeeded()

        merger(version2).mergeIfNeeded()

        assertEquals(emptyList<Long>(), search("spring"))
        assertEquals(listOf(bySeedKey("shrimp").id), search("prawn"))
        assertEquals(6, count("SELECT COUNT(*) FROM ingredient_fts"))
    }

    @Test
    fun `a custom ingredient with a new seeded name adopts the seed key and keeps its values`() = runTest {
        merger(version1).mergeIfNeeded()
        val produce = db.categoryDao().observeAll().first().single { it.name == "Produce" }
        val customId = db.ingredientDao().insert(ingredient(produce.id, name = "Apple").copy(fridgeDays = 60))

        merger(version2).mergeIfNeeded()

        val apple = bySeedKey("apple")
        assertEquals(customId, apple.id)
        assertEquals(60, apple.fridgeDays)
        assertTrue(apple.userModified)
    }

    @Test
    fun `seeded water arrives always on hand`() = runTest {
        merger(produce(1).ingredient("water", "Water", trackingMode = "ALWAYS_ON_HAND", aliases = listOf("warm water")))
            .mergeIfNeeded()

        val water = bySeedKey("water")
        assertEquals(TrackingMode.ALWAYS_ON_HAND, water.trackingMode)
        assertFalse(water.userModified)
        assertEquals(listOf("warm water"), aliases(water.id))
    }

    @Test
    fun `a custom Water the seed adopts becomes always on hand and keeps its other values and aliases`() = runTest {
        merger(produce(1)).mergeIfNeeded()
        val produce = db.categoryDao().observeAll().first().single { it.name == "Produce" }
        val customId = db.ingredientDao().insert(
            ingredient(produce.id, name = "Water").copy(pantryDays = 365, keepStockedMin = 2.0),
        )
        db.ingredientAliasDao().insert(IngredientAliasEntity(ingredientId = customId, alias = "tap water", isSeeded = false))

        merger(produce(2).ingredient("water", "Water", trackingMode = "ALWAYS_ON_HAND")).mergeIfNeeded()

        val water = bySeedKey("water")
        assertEquals(customId, water.id)
        assertEquals(TrackingMode.ALWAYS_ON_HAND, water.trackingMode)
        assertNull(water.keepStockedMin)
        assertEquals(365, water.pantryDays)
        assertTrue(water.userModified)
        assertEquals(listOf("tap water"), aliases(customId))
    }

    @Test
    fun `a level-tracked custom water in any case is adopted as always on hand with its pantry item and the seed's aliases`() = runTest {
        merger(produce(1)).mergeIfNeeded()
        val produce = db.categoryDao().observeAll().first().single { it.name == "Produce" }
        val customId = db.ingredientDao().insert(
            ingredient(produce.id, name = "water").copy(
                trackingMode = TrackingMode.LEVEL,
                baseUnit = BaseUnit.MILLILITRE,
                eachUnitName = null,
                pantryDays = 365,
                keepStockedMin = null,
            ),
        )
        val itemId = db.inventoryItemDao().insert(
            InventoryItemEntity(
                kind = InventoryKind.INGREDIENT, ingredientId = customId, mealId = null, recipeId = null, name = null,
                location = Location.PANTRY, amount = null, level = Level.LOW, useBy = null, useByUserSet = false,
                addedAt = Instant.EPOCH, openedAt = null, frozenAt = null,
            ),
        )

        merger(
            produce(2).ingredient("water", "Water", trackingMode = "ALWAYS_ON_HAND", aliases = listOf("boiling water", "warm water")),
        ).mergeIfNeeded()

        val water = bySeedKey("water")
        assertEquals(customId, water.id)
        assertEquals("water", water.name)
        assertEquals(TrackingMode.ALWAYS_ON_HAND, water.trackingMode)
        assertEquals(BaseUnit.MILLILITRE, water.baseUnit)
        assertEquals(365, water.pantryDays)
        assertTrue(water.userModified)
        assertEquals(listOf("boiling water", "warm water"), aliases(customId).sorted())
        assertEquals(listOf(customId), search("boiling"))
        assertEquals(Level.LOW, db.inventoryItemDao().getById(itemId)!!.level)
        assertEquals(1, count("SELECT COUNT(*) FROM ingredient WHERE seed_key = 'water'"))
    }

    @Test
    fun `a custom ingredient named like the water seed's alias, or with its name as an alias, is adopted`() = runTest {
        merger(produce(1)).mergeIfNeeded()
        val produce = db.categoryDao().observeAll().first().single { it.name == "Produce" }
        val tapWater = db.ingredientDao().insert(ingredient(produce.id, name = "Tap water"))

        merger(produce(2).ingredient("water", "Water", trackingMode = "ALWAYS_ON_HAND", aliases = listOf("tap water")))
            .mergeIfNeeded()
        assertEquals(tapWater, bySeedKey("water").id)
        assertEquals(TrackingMode.ALWAYS_ON_HAND, bySeedKey("water").trackingMode)
    }

    @Test
    fun `a custom ingredient with water as an alias is adopted by the water seed`() = runTest {
        merger(produce(1)).mergeIfNeeded()
        val produce = db.categoryDao().observeAll().first().single { it.name == "Produce" }
        val mine = db.ingredientDao().insert(ingredient(produce.id, name = "H2O"))
        db.ingredientAliasDao().insert(IngredientAliasEntity(ingredientId = mine, alias = "water", isSeeded = false))

        merger(produce(2).ingredient("water", "Water", trackingMode = "ALWAYS_ON_HAND")).mergeIfNeeded()

        assertEquals(mine, bySeedKey("water").id)
        assertEquals("H2O", bySeedKey("water").name)
    }

    @Test
    fun `only the always-on-hand seed adopts by any case or alias`() = runTest {
        merger(produce(1)).mergeIfNeeded()
        val produce = db.categoryDao().observeAll().first().single { it.name == "Produce" }
        val custom = db.ingredientDao().insert(ingredient(produce.id, name = "apple"))

        merger(produce(2).ingredient("apple", "Apple")).mergeIfNeeded()

        assertTrue(bySeedKey("apple").id != custom)
        assertNull(db.ingredientDao().getById(custom)!!.seedKey)
    }

    @Test
    fun `a custom ingredient adopted by an exact seed keeps its own tracking`() = runTest {
        merger(produce(1)).mergeIfNeeded()
        val produce = db.categoryDao().observeAll().first().single { it.name == "Produce" }
        val customId = db.ingredientDao().insert(ingredient(produce.id, name = "Apple").copy(keepStockedMin = 3.0))

        merger(produce(2).ingredient("apple", "Apple", trackingMode = "LEVEL")).mergeIfNeeded()

        assertEquals(TrackingMode.EXACT, bySeedKey("apple").trackingMode)
        assertEquals(3.0, bySeedKey("apple").keepStockedMin!!, 0.0)
        assertEquals(customId, bySeedKey("apple").id)
    }

    @Test
    fun `seeded water the user switched off stays tracked through a newer seed`() = runTest {
        merger(produce(1).ingredient("water", "Water", trackingMode = "ALWAYS_ON_HAND")).mergeIfNeeded()
        val water = bySeedKey("water")
        db.ingredientDao().update(water.copy(trackingMode = TrackingMode.EXACT, userModified = true))

        merger(produce(2).ingredient("water", "Water", trackingMode = "ALWAYS_ON_HAND", fridgeDays = 3)).mergeIfNeeded()

        assertEquals(TrackingMode.EXACT, bySeedKey("water").trackingMode)
    }

    @Test
    fun `existing custom aliases win over new seeded ones`() = runTest {
        merger(version1).mergeIfNeeded()
        val produce = db.categoryDao().observeAll().first().single { it.name == "Produce" }
        val customId = db.ingredientDao().insert(ingredient(produce.id, name = "Prawn mix"))
        db.ingredientAliasDao().insert(IngredientAliasEntity(ingredientId = customId, alias = "prawn", isSeeded = false))

        merger(version2).mergeIfNeeded()

        assertEquals(emptyList<String>(), aliases(bySeedKey("shrimp").id))
        assertEquals(listOf("prawn"), aliases(customId))
    }

    @Test
    fun `a new seeded unit reaches an unedited ingredient but not one the user edited`() = runTest {
        val before = produce(1)
            .ingredient("lemon", "Lemon", units = mapOf("g" to 0.01))
            .ingredient("lime", "Lime", units = mapOf("g" to 1 / 67.0))
        merger(before).mergeIfNeeded()
        val lemon = bySeedKey("lemon")
        db.ingredientDao().update(lemon.copy(fridgeDays = 21, userModified = true))
        db.ingredientUnitDao().insert(IngredientUnitEntity(ingredientId = lemon.id, unit = "ml", factor = 1 / 50.0, isSeeded = false))

        val after = produce(2)
            .ingredient("lemon", "Lemon", aliases = listOf("lemon juice"), units = mapOf("g" to 0.01, "ml" to 1 / 45.0))
            .ingredient("lime", "Lime", aliases = listOf("lime juice"), units = mapOf("g" to 1 / 67.0, "ml" to 1 / 30.0))
        merger(after).mergeIfNeeded()

        // The edited lemon keeps its own juice volume and gets neither the seeded one nor the alias.
        assertEquals(listOf("g" to 0.01, "ml" to 1 / 50.0), units(lemon.id).sortedBy { it.first })
        assertEquals(emptyList<String>(), aliases(lemon.id))
        val lime = bySeedKey("lime")
        assertEquals(listOf("g" to 1 / 67.0, "ml" to 1 / 30.0), units(lime.id).sortedBy { it.first })
        assertEquals(listOf("lime juice"), aliases(lime.id))
    }

    // ---- competing names and aliases ---------------------------------------

    private fun produce(version: Int) = TestSeed(version).category("Produce")

    @Test
    fun `a new ingredient gets a name that a rename frees, whatever the key order`() = runTest {
        merger(produce(1).ingredient("b-onion", "Onion")).mergeIfNeeded()

        merger(produce(2).ingredient("a-onion", "Onion").ingredient("b-onion", "Yellow onion")).mergeIfNeeded()

        assertEquals("Onion", bySeedKey("a-onion").name)
        assertEquals("Yellow onion", bySeedKey("b-onion").name)
    }

    @Test
    fun `a rename onto a name another rename frees applies, whatever the key order`() = runTest {
        merger(produce(1).ingredient("a", "Echalion").ingredient("b", "Shallot")).mergeIfNeeded()

        merger(produce(2).ingredient("a", "Shallot").ingredient("b", "Banana shallot")).mergeIfNeeded()

        assertEquals("Shallot", bySeedKey("a").name)
        assertEquals("Banana shallot", bySeedKey("b").name)
    }

    @Test
    fun `seeded ingredients can swap names`() = runTest {
        merger(produce(1).ingredient("a", "Cilantro").ingredient("b", "Parsley")).mergeIfNeeded()
        val idA = bySeedKey("a").id

        merger(produce(2).ingredient("a", "Parsley").ingredient("b", "Cilantro")).mergeIfNeeded()

        assertEquals(idA, bySeedKey("a").id)
        assertEquals("Parsley", bySeedKey("a").name)
        assertEquals("Cilantro", bySeedKey("b").name)
        assertEquals(listOf(idA), search("parsley"))
    }

    @Test
    fun `a rename onto a custom ingredient's name keeps the current name`() = runTest {
        merger(produce(1).ingredient("a", "Echalion").ingredient("b", "Shallot")).mergeIfNeeded()
        val produceId = db.categoryDao().observeAll().first().single().id
        db.ingredientDao().insert(ingredient(produceId, name = "Banana shallot"))

        merger(
            produce(2).ingredient("a", "Shallot").ingredient("b", "Banana shallot", fridgeDays = 9),
        ).mergeIfNeeded()

        // b can't take the custom name, so it keeps "Shallot", which in turn blocks a.
        assertEquals("Shallot", bySeedKey("b").name)
        assertEquals(9, bySeedKey("b").fridgeDays)
        assertEquals("Echalion", bySeedKey("a").name)
    }

    @Test
    fun `a seeded alias can move to an ingredient whose key sorts earlier`() = runTest {
        merger(produce(1).ingredient("a", "Spring onion").ingredient("b", "Green onion", aliases = listOf("scallion")))
            .mergeIfNeeded()

        merger(produce(2).ingredient("a", "Spring onion", aliases = listOf("scallion")).ingredient("b", "Green onion"))
            .mergeIfNeeded()

        assertEquals(listOf("scallion"), aliases(bySeedKey("a").id))
        assertEquals(emptyList<String>(), aliases(bySeedKey("b").id))
        assertEquals(listOf(bySeedKey("a").id), search("scallion"))
    }

    // ---- substitutions -----------------------------------------------------

    /** Version 1 of a seed with substitutions: milk and lemon replace buttermilk; honey and syrup swap. */
    private fun withSubstitutions(version: Int, note: String? = null) = TestSeed(version)
        .category("Dairy")
        .ingredient("buttermilk", "Buttermilk", "Dairy")
        .ingredient("milk", "Milk", "Dairy")
        .ingredient("lemon", "Lemon", "Dairy")
        .ingredient("honey", "Honey", "Dairy")
        .ingredient("maple-syrup", "Maple syrup", "Dairy")
        .substitution(
            "buttermilk-milk-lemon",
            "buttermilk",
            parts = listOf(Triple("milk", 1.0, "cup"), Triple("lemon", 1.0, "tbsp")),
            note = note,
        )
        .substitution("honey-maple-syrup", "honey", parts = listOf(Triple("maple-syrup", 1.0, "cup")), twoWay = true)

    @Test
    fun `first run imports seeded substitutions with their parts`() = runTest {
        merger(withSubstitutions(1, note = "Let it stand")).mergeIfNeeded()

        val buttermilk = substitution("buttermilk-milk-lemon")
        assertEquals(bySeedKey("buttermilk").id, buttermilk.ingredientId)
        assertEquals(1.0, buttermilk.originalAmount, 0.0)
        assertEquals("cup", buttermilk.originalUnit)
        assertEquals("Let it stand", buttermilk.note)
        assertEquals(SubstitutionSource.SEED, buttermilk.source)
        assertFalse(buttermilk.hidden)
        assertFalse(buttermilk.twoWay)
        assertEquals(
            listOf(Triple("lemon", 1.0, "tbsp"), Triple("milk", 1.0, "cup")),
            parts(buttermilk.id),
        )
        assertTrue(substitution("honey-maple-syrup").twoWay)
    }

    @Test
    fun `a new version updates an unedited substitution in place and inserts new ones`() = runTest {
        merger(withSubstitutions(1)).mergeIfNeeded()
        val before = substitution("buttermilk-milk-lemon")

        // "apple" sorts first, so every seed-local ingredient id shifts.
        merger(
            withSubstitutions(2, note = "Stir and wait")
                .ingredient("apple", "Apple", "Dairy")
                .substitution("milk-buttermilk", "milk", parts = listOf(Triple("buttermilk", 1.0, "cup"))),
        ).mergeIfNeeded()

        val after = substitution("buttermilk-milk-lemon")
        assertEquals(before.copy(note = "Stir and wait"), after)
        assertEquals(listOf(Triple("lemon", 1.0, "tbsp"), Triple("milk", 1.0, "cup")), parts(after.id))
        val added = substitution("milk-buttermilk")
        assertEquals(bySeedKey("milk").id, added.ingredientId)
        assertEquals(listOf(Triple("buttermilk", 1.0, "cup")), parts(added.id))
    }

    @Test
    fun `changed parts replace the old ones`() = runTest {
        merger(withSubstitutions(1)).mergeIfNeeded()
        val id = substitution("buttermilk-milk-lemon").id

        merger(
            TestSeed(2).category("Dairy")
                .ingredient("buttermilk", "Buttermilk", "Dairy")
                .ingredient("milk", "Milk", "Dairy")
                .ingredient("vinegar", "Vinegar", "Dairy")
                .substitution(
                    "buttermilk-milk-lemon",
                    "buttermilk",
                    amount = 250.0,
                    unit = "ml",
                    parts = listOf(Triple("milk", 235.0, "ml"), Triple("vinegar", 15.0, "ml")),
                ),
        ).mergeIfNeeded()

        val after = substitution("buttermilk-milk-lemon")
        assertEquals(id, after.id)
        assertEquals(250.0, after.originalAmount, 0.0)
        assertEquals("ml", after.originalUnit)
        assertEquals(listOf(Triple("milk", 235.0, "ml"), Triple("vinegar", 15.0, "ml")), parts(id))
    }

    @Test
    fun `a substitution the user edited or hid is untouched`() = runTest {
        merger(withSubstitutions(1)).mergeIfNeeded()
        val dao = db.seedMergeDao()
        val edited = substitution("buttermilk-milk-lemon").copy(note = "mine", source = SubstitutionSource.USER)
        dao.updateSubstitution(edited)
        val hidden = substitution("honey-maple-syrup").copy(hidden = true)
        dao.updateSubstitution(hidden)

        merger(
            TestSeed(2).category("Dairy")
                .ingredient("buttermilk", "Buttermilk", "Dairy")
                .ingredient("milk", "Milk", "Dairy")
                .ingredient("lemon", "Lemon", "Dairy")
                .ingredient("honey", "Honey", "Dairy")
                .ingredient("maple-syrup", "Maple syrup", "Dairy")
                .substitution("buttermilk-milk-lemon", "buttermilk", parts = listOf(Triple("milk", 2.0, "cup")), note = "seed")
                .substitution("honey-maple-syrup", "honey", parts = listOf(Triple("maple-syrup", 2.0, "cup")), note = "seed"),
        ).mergeIfNeeded()

        assertEquals(edited, substitution("buttermilk-milk-lemon"))
        assertEquals(listOf(Triple("lemon", 1.0, "tbsp"), Triple("milk", 1.0, "cup")), parts(edited.id))
        assertEquals(hidden, substitution("honey-maple-syrup"))
        assertEquals(listOf(Triple("maple-syrup", 1.0, "cup")), parts(hidden.id))
    }

    @Test
    fun `a substitution a later seed drops is left in place`() = runTest {
        merger(withSubstitutions(1)).mergeIfNeeded()

        merger(
            TestSeed(2).category("Dairy")
                .ingredient("buttermilk", "Buttermilk", "Dairy")
                .ingredient("milk", "Milk", "Dairy")
                .ingredient("lemon", "Lemon", "Dairy")
                .ingredient("honey", "Honey", "Dairy")
                .ingredient("maple-syrup", "Maple syrup", "Dairy"),
        ).mergeIfNeeded()

        assertEquals(2, db.seedMergeDao().seededSubstitutions().size)
        assertEquals(2, parts(substitution("buttermilk-milk-lemon").id).size)
    }

    @Test
    fun `a substitution whose ingredient isn't in the database is skipped`() = runTest {
        // The user edited "lemon", so it keeps the name "Lemon" and the seed's new "zest", named
        // "Lemon", is skipped; a substitution using it can't be merged.
        merger(withSubstitutions(1)).mergeIfNeeded()
        db.seedMergeDao().updateIngredient(bySeedKey("lemon").copy(userModified = true))

        merger(
            TestSeed(2).category("Dairy")
                .ingredient("buttermilk", "Buttermilk", "Dairy")
                .ingredient("milk", "Milk", "Dairy")
                .ingredient("lemon", "Lemon wedge", "Dairy")
                .ingredient("zest", "Lemon", "Dairy")
                .ingredient("honey", "Honey", "Dairy")
                .ingredient("maple-syrup", "Maple syrup", "Dairy")
                .substitution("milk-zest", "milk", parts = listOf(Triple("zest", 1.0, "tsp")))
                .substitution("zest-milk", "zest", parts = listOf(Triple("milk", 1.0, "tsp"))),
        ).mergeIfNeeded()

        assertNull(db.ingredientDao().observeBySeedKey("zest").first())

        assertEquals(
            listOf("buttermilk-milk-lemon", "honey-maple-syrup"),
            db.seedMergeDao().seededSubstitutions().map { it.seedKey }.sortedBy { it },
        )
    }

    @Test
    fun `substitutions the user created are untouched`() = runTest {
        merger(withSubstitutions(1)).mergeIfNeeded()
        val mine = SubstitutionEntity(
            ingredientId = bySeedKey("milk").id,
            originalAmount = 1.0,
            originalUnit = "cup",
            twoWay = false,
            note = "mine",
            source = SubstitutionSource.USER,
            seedKey = null,
            hidden = false,
        )
        val id = db.seedMergeDao().insertSubstitution(mine)

        merger(withSubstitutions(2)).mergeIfNeeded()

        assertEquals(1, count("SELECT COUNT(*) FROM substitution WHERE seed_key IS NULL AND id = $id AND note = 'mine'"))
        assertEquals(3, count("SELECT COUNT(*) FROM substitution"))
    }

    @Test
    fun `merging the same substitutions twice changes nothing`() = runTest {
        merger(withSubstitutions(1)).mergeIfNeeded()
        val before = db.seedMergeDao().seededSubstitutions().sortedBy { it.id }
        val partsBefore = before.map { parts(it.id) }

        merger(withSubstitutions(2)).mergeIfNeeded()

        val after = db.seedMergeDao().seededSubstitutions().sortedBy { it.id }
        assertEquals(before, after)
        assertEquals(partsBefore, after.map { parts(it.id) })
    }

    private suspend fun substitution(seedKey: String): SubstitutionEntity =
        db.seedMergeDao().seededSubstitutions().single { it.seedKey == seedKey }

    /** (ingredient seed_key, amount, unit) per part, by seed_key. */
    private fun parts(substitutionId: Long): List<Triple<String, Double, String>> =
        db.openHelper.readableDatabase.query(
            "SELECT i.seed_key, p.amount, p.unit FROM substitution_part p JOIN ingredient i ON i.id = p.ingredient_id " +
                "WHERE p.substitution_id = ? ORDER BY i.seed_key",
            arrayOf(substitutionId),
        ).use { c -> buildList { while (c.moveToNext()) add(Triple(c.getString(0), c.getDouble(1), c.getString(2))) } }

    // ---- helpers -----------------------------------------------------------

    private suspend fun bySeedKey(key: String): IngredientEntity = db.ingredientDao().observeBySeedKey(key).first()!!

    private suspend fun aliases(id: Long) = db.ingredientAliasDao().observeForIngredient(id).first().map { it.alias }

    private suspend fun units(id: Long) =
        db.ingredientUnitDao().observeForIngredient(id).first().map { it.unit to it.factor }

    private fun search(term: String): List<Long> =
        db.openHelper.readableDatabase.query("SELECT rowid FROM ingredient_fts WHERE ingredient_fts MATCH ?", arrayOf(term))
            .use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }

    private fun count(sql: String): Int =
        db.openHelper.readableDatabase.query(sql).use { c -> c.moveToFirst(); c.getInt(0) }
}
