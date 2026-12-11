package com.asmahood.sous.data.seed

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.settings.OfflineSettingsRepository
import com.asmahood.sous.engine.model.Protein
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SeedDatabaseTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun seed(): SeedDatabase {
        val file = TestSeed(version = 3)
            .category("Produce")
            .category("Meat & Poultry")
            .ingredient("green-onion", "Green onion", aliases = listOf("scallion"), units = mapOf("bunch" to 100.0))
            .ingredient("chicken-thigh", "Chicken thigh", "Meat & Poultry", protein = "CHICKEN", caloriesKcal = 180.0)
            .ingredient("chives", "Chives")
            .substitution(
                "green-onion-chives",
                "green-onion",
                amount = 1.0,
                unit = "stalk",
                twoWay = true,
                note = "Milder",
                parts = listOf(Triple("chives", 15.0, "g")),
            )
            .substitution(
                "chives-onion-thigh",
                "chives",
                parts = listOf(Triple("green-onion", 1.0, "stalk"), Triple("chicken-thigh", 2.0, "g")),
            )
            .cnfFood(2394, "Onion, green, raw", servingGrams = 30.0, servingLabel = "30g")
            .cnfFood(841, "Chicken, thigh, raw")
            .writeTo(File(tmp.root, "seed.db"))
        return SeedDatabase { file }
    }

    @Test
    fun `reads the seed version`() {
        assertEquals(3, seed().version())
    }

    @Test
    fun `looks up an ingredient by seed key with its children`() {
        val thigh = seed().ingredient("chicken-thigh")!!

        assertEquals("Chicken thigh", thigh.ingredient.name)
        assertEquals("Meat & Poultry", thigh.categoryName)
        assertEquals(Protein.CHICKEN, thigh.ingredient.protein)
        assertEquals(180.0, thigh.nutrition!!.caloriesKcal!!, 0.0)

        val onion = seed().ingredient("green-onion")!!
        assertEquals(listOf("scallion"), onion.aliases)
        assertEquals(listOf(SeedUnit("bunch", 100.0)), onion.units)
        assertNull(onion.nutrition)
    }

    @Test
    fun `an unknown seed key has no ingredient`() {
        assertNull(seed().ingredient("dragonfruit"))
    }

    @Test
    fun `reads substitutions with their parts by seed key`() {
        val substitutions = seed().substitutions()

        assertEquals(listOf("chives-onion-thigh", "green-onion-chives"), substitutions.map { it.seedKey })
        assertEquals(
            SeedSubstitution(
                seedKey = "green-onion-chives",
                ingredientSeedKey = "green-onion",
                originalAmount = 1.0,
                originalUnit = "stalk",
                twoWay = true,
                note = "Milder",
                parts = listOf(SeedSubstitutionPart("chives", 15.0, "g")),
            ),
            substitutions[1],
        )
        assertEquals(
            listOf(SeedSubstitutionPart("chicken-thigh", 2.0, "g"), SeedSubstitutionPart("green-onion", 1.0, "stalk")),
            substitutions[0].parts,
        )
        assertNull(substitutions[0].note)
    }

    @Test
    fun `lists CNF foods by food code`() {
        val foods = seed().cnfFoods()

        assertEquals(listOf(841, 2394), foods.map { it.foodCode })
        assertEquals("Chicken, thigh, raw", foods.first().name)
        assertEquals(3.5, foods.first().proteinG!!, 0.0)
        assertNull(foods.first().caloriesKcal)
    }

    @Test
    fun `reads each CNF food's typical serving`() {
        val foods = seed().cnfFoods().associateBy { it.foodCode }

        assertEquals(30.0, foods.getValue(2394).servingGrams!!, 0.0)
        assertEquals("30g", foods.getValue(2394).servingLabel)
        assertNull(foods.getValue(841).servingGrams)
        assertNull(foods.getValue(841).servingLabel)
    }

    @Test
    fun `the bundled seed asset merges completely`() = runTest {
        val seed = SeedDatabase(AssetSeedFile(ApplicationProvider.getApplicationContext()))
        val db = inMemoryDatabase()
        val settings = OfflineSettingsRepository(
            PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "settings.preferences_pb") },
        )

        try {
            assertTrue(SeedMerger(db, seed, settings).mergeIfNeeded())

            val expected = seed.ingredients()
            assertTrue(expected.isNotEmpty())
            assertEquals(expected.size, db.ingredientDao().observeAll().first().size)
            assertEquals(seed.version(), settings.settings.first().appliedSeedVersion)
            assertEquals(seed.cuisines().size, db.cuisineDao().observeAll().first().size)
            val substitutions = seed.substitutions()
            assertTrue(substitutions.isNotEmpty())
            assertEquals(substitutions.size, db.seedMergeDao().seededSubstitutions().size)
            val nutrition = expected.mapNotNull { it.nutrition }
            assertTrue(nutrition.isNotEmpty())
            assertTrue(nutrition.all { (it.servingGrams ?: 0.0) > 0.0 })
            assertTrue(seed.cnfFoods().count { it.servingGrams != null && it.servingLabel != null } > 5_000)
        } finally {
            db.close()
        }
    }
}
