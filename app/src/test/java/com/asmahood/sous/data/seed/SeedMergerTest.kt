package com.asmahood.sous.data.seed

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.asmahood.sous.data.catalog.OfflineCatalogRepository
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.data.settings.OfflineSettingsRepository
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.ShelfLifeSource
import java.io.File
import java.time.Clock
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
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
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
    fun `existing custom aliases win over new seeded ones`() = runTest {
        merger(version1).mergeIfNeeded()
        val produce = db.categoryDao().observeAll().first().single { it.name == "Produce" }
        val customId = db.ingredientDao().insert(ingredient(produce.id, name = "Prawn mix"))
        db.ingredientAliasDao().insert(IngredientAliasEntity(ingredientId = customId, alias = "prawn", isSeeded = false))

        merger(version2).mergeIfNeeded()

        assertEquals(emptyList<String>(), aliases(bySeedKey("shrimp").id))
        assertEquals(listOf("prawn"), aliases(customId))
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
