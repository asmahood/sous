package com.asmahood.sous.data.nutrition

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.asmahood.sous.data.catalog.OfflineCatalogRepository
import com.asmahood.sous.data.catalog.ResetIngredientResult
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.data.seed.SeedDatabase
import com.asmahood.sous.data.seed.SeedMerger
import com.asmahood.sous.data.seed.TestSeed
import com.asmahood.sous.data.settings.OfflineSettingsRepository
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.testing.SousTestRunner
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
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

/** Searching the CNF list, linking and unlinking an ingredient, and how seed merges and resets treat a link. */
@RunWith(SousTestRunner::class)
class NutritionRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private lateinit var db: SousDatabase
    private lateinit var seedFile: File
    private var seedReads = 0
    private lateinit var seedDatabase: SeedDatabase
    private lateinit var repository: OfflineNutritionRepository
    private var settingsRepository: OfflineSettingsRepository? = null

    private fun seed(version: Int) = TestSeed(version)
        .category("Produce")
        .category("Herbs")
        .ingredient("green-onion", "Green onion", caloriesKcal = 32.0)
        .ingredient("cilantro", "Cilantro", "Herbs")
        .cnfFood(CHEDDAR, "Cheese, cheddar", servingGrams = 30.0, servingLabel = "30g")
        .cnfFood(CREME_FRAICHE, "Crème fraîche")
        .cnfFood(SOUP, "Cheddar cheese soup, canned", servingGrams = 250.0, servingLabel = "250ml")
        .cnfFood(ONION, "Onions, green, raw", servingGrams = 15.0, servingLabel = "1 stalk")
        .cnfFood(CHICKPEAS, "Chickpeas, canned")

    @Before
    fun setUp() {
        db = inMemoryDatabase()
        seedFile = seed(1).writeTo(File(tmp.root, "seed.db"))
        seedDatabase = SeedDatabase { seedReads++; seedFile }
        repository = OfflineNutritionRepository(db, seedDatabase, dispatcher, dispatcher)
    }

    @After
    fun tearDown() = db.close()

    /** One repository per test: DataStore allows only one instance per file. */
    private fun TestScope.settings(): OfflineSettingsRepository = settingsRepository ?: OfflineSettingsRepository(
        PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { File(tmp.root, "settings.preferences_pb") }),
    ).also { settingsRepository = it }

    private suspend fun TestScope.merge() {
        SeedMerger(db, seedDatabase, settings()).mergeIfNeeded()
        seedReads = 0
    }

    private suspend fun idOf(seedKey: String): Long = db.ingredientDao().getAll().single { it.seedKey == seedKey }.id

    private suspend fun userModified(id: Long) = db.ingredientDao().getById(id)!!.userModified

    private suspend fun nutrition(id: Long) = repository.observeFor(id).first()

    private suspend fun customIngredient(): Long {
        val categoryId = db.categoryDao().observeAll().first().first().id
        return db.ingredientDao().insert(ingredient(categoryId, "Tempeh"))
    }

    private suspend fun search(query: String) = repository.searchCnf(query).map { it.foodCode }

    // searchCnf

    @Test
    fun `every query word must start a word of the name`() = runTest(dispatcher) {
        assertEquals(listOf(SOUP, CHEDDAR), search("ched ch"))
        assertEquals(listOf(ONION), search("onion raw"))
        assertEquals(emptyList<Int>(), search("eese"))
        assertEquals(emptyList<Int>(), search("cheddar raw"))
    }

    @Test
    fun `search ignores case and accents`() = runTest(dispatcher) {
        assertEquals(listOf(CREME_FRAICHE), search("creme"))
        assertEquals(listOf(CREME_FRAICHE), search("CRÈME FRAI"))
    }

    @Test
    fun `names starting with the query come first, then shorter names`() = runTest(dispatcher) {
        assertEquals(listOf(CHEDDAR, SOUP), search("cheese"))
        assertEquals(listOf(CHEDDAR, CHICKPEAS, SOUP), search("ch"))
    }

    @Test
    fun `a blank query finds nothing`() = runTest(dispatcher) {
        assertEquals(emptyList<Int>(), search(""))
        assertEquals(emptyList<Int>(), search("  , "))
    }

    @Test
    fun `search returns the food's values and serving`() = runTest(dispatcher) {
        val cheddar = repository.searchCnf("cheddar").first { it.foodCode == CHEDDAR }
        assertEquals("Cheese, cheddar", cheddar.name)
        assertEquals(3.5, cheddar.proteinG)
        assertEquals(30.0, cheddar.servingGrams)
        assertEquals("30g", cheddar.servingLabel)
    }

    @Test
    fun `cnfFood finds a food by its code, or null for an unknown code`() = runTest(dispatcher) {
        val cheddar = repository.cnfFood(CHEDDAR)
        assertEquals("Cheese, cheddar", cheddar?.name)
        assertEquals("30g", cheddar?.servingLabel)
        assertEquals(null, repository.cnfFood(999_999))
    }

    @Test
    fun `search returns at most the limit`() = runTest(dispatcher) {
        val many = (1..60).fold(seed(1)) { s, n -> s.cnfFood(5000 + n, "Apple, variety $n") }
        seedFile = many.writeTo(File(tmp.root, "many.db"))

        assertEquals(NutritionRepository.SEARCH_LIMIT, search("apple").size)
    }

    @Test
    fun `the CNF list is read from the seed once`() = runTest(dispatcher) {
        merge()
        search("cheese")
        search("onion")
        repository.link(customIngredient(), CHEDDAR)

        assertEquals(1, seedReads)
    }

    // link

    @Test
    fun `link stores the food's values and typical serving as the user's`() = runTest(dispatcher) {
        merge()
        val id = customIngredient()

        assertEquals(LinkNutritionResult.Linked, repository.link(id, CHEDDAR))

        assertEquals(
            IngredientNutrition(
                ingredientId = id,
                cnfFoodCode = CHEDDAR,
                cnfFoodName = "Cheese, cheddar",
                servingGrams = 30.0,
                proteinG = 3.5,
                source = NutritionSource.USER,
            ),
            nutrition(id),
        )
        assertFalse(userModified(id))
    }

    @Test
    fun `linking a seeded ingredient replaces the seeded link and marks it edited`() = runTest(dispatcher) {
        merge()
        val id = idOf("green-onion")
        assertEquals(NutritionSource.SEED, nutrition(id)!!.source)

        repository.link(id, ONION)

        assertEquals(ONION, nutrition(id)!!.cnfFoodCode)
        assertEquals(15.0, nutrition(id)!!.servingGrams)
        assertNull(nutrition(id)!!.caloriesKcal)
        assertEquals(NutritionSource.USER, nutrition(id)!!.source)
        assertTrue(userModified(id))
    }

    @Test
    fun `linking an unknown food or ingredient saves nothing`() = runTest(dispatcher) {
        merge()
        val id = idOf("cilantro")

        assertEquals(LinkNutritionResult.FoodNotFound, repository.link(id, 999))
        assertEquals(LinkNutritionResult.IngredientNotFound, repository.link(12345, CHEDDAR))

        assertNull(nutrition(id))
        assertFalse(userModified(id))
        assertEquals(setOf(idOf("green-onion")), repository.observeIngredientIdsWithNutrition().first())
    }

    // unlink

    @Test
    fun `unlinking a seeded ingredient removes its nutrition and marks it edited`() = runTest(dispatcher) {
        merge()
        val id = idOf("green-onion")

        assertTrue(repository.unlink(id))

        assertNull(nutrition(id))
        assertTrue(userModified(id))
    }

    @Test
    fun `unlinking an ingredient without nutrition changes nothing`() = runTest(dispatcher) {
        merge()
        val id = idOf("cilantro")

        assertFalse(repository.unlink(id))

        assertFalse(userModified(id))
    }

    @Test
    fun `unlinking a custom ingredient leaves it custom`() = runTest(dispatcher) {
        merge()
        val id = customIngredient()
        repository.link(id, CHEDDAR)

        assertTrue(repository.unlink(id))

        assertNull(nutrition(id))
        assertFalse(userModified(id))
    }

    @Test
    fun `ids with nutrition follow links and unlinks`() = runTest(dispatcher) {
        merge()
        val onion = idOf("green-onion")
        val cilantro = idOf("cilantro")
        assertEquals(setOf(onion), repository.observeIngredientIdsWithNutrition().first())

        repository.link(cilantro, ONION)
        repository.unlink(onion)

        assertEquals(setOf(cilantro), repository.observeIngredientIdsWithNutrition().first())
    }

    // seed merge and reset

    @Test
    fun `a seed re-merge leaves linked and unlinked seeded ingredients alone`() = runTest(dispatcher) {
        merge()
        val onion = idOf("green-onion")
        val cilantro = idOf("cilantro")
        repository.unlink(onion)
        repository.link(cilantro, ONION)
        val linked = nutrition(cilantro)

        seedFile = seed(2).writeTo(File(tmp.root, "seed2.db"))
        assertTrue(SeedMerger(db, seedDatabase, settings()).mergeIfNeeded())

        assertNull(nutrition(onion))
        assertEquals(linked, nutrition(cilantro))
        assertTrue(userModified(onion))
        assertTrue(userModified(cilantro))
    }

    @Test
    fun `reset to default restores the seeded link after a link or unlink`() = runTest(dispatcher) {
        merge()
        val catalog = OfflineCatalogRepository(db, seedDatabase, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC))
        val onion = idOf("green-onion")
        val cilantro = idOf("cilantro")
        val seeded = nutrition(onion)

        repository.link(onion, CHEDDAR)
        assertEquals(ResetIngredientResult.Reset, catalog.resetIngredient(onion))
        assertEquals(seeded, nutrition(onion))
        assertFalse(userModified(onion))

        repository.unlink(onion)
        assertEquals(ResetIngredientResult.Reset, catalog.resetIngredient(onion))
        assertEquals(seeded, nutrition(onion))

        repository.link(cilantro, ONION)
        assertEquals(ResetIngredientResult.Reset, catalog.resetIngredient(cilantro))
        assertNull(nutrition(cilantro))
    }

    private companion object {
        const val CHEDDAR = 101
        const val CREME_FRAICHE = 102
        const val SOUP = 103
        const val ONION = 104
        const val CHICKPEAS = 105
    }
}
