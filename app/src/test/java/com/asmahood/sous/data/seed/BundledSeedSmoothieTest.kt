package com.asmahood.sous.data.seed

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.data.catalog.OfflineCatalogRepository
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.data.settings.OfflineSettingsRepository
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.recipes.IngredientLineParser
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.testing.SousTestRunner
import java.io.File
import java.time.Clock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/**
 * Smoothie and high-protein snack lines read against the bundled seed: protein powders by the
 * scoop and the other staples by spoon or cup link confidently and convert to grams (#377).
 */
@RunWith(SousTestRunner::class)
class BundledSeedSmoothieTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: SousDatabase

    @Before
    fun setUp() {
        db = inMemoryDatabase()
    }

    @After
    fun tearDown() = db.close()

    private suspend fun TestScope.mergeBundledSeed() {
        val settings = OfflineSettingsRepository(
            PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { File(tmp.root, "settings.preferences_pb") }),
        )
        assertTrue(SeedMerger(db, SeedDatabase(AssetSeedFile(context)), settings).mergeIfNeeded())
    }

    @Test
    fun `smoothie lines link confidently and convert to grams`() = runTest {
        mergeBundledSeed()
        val catalog = OfflineCatalogRepository(db, NoSeed, Clock.systemUTC())

        val lines = listOf(
            "1 scoop protein powder" to ("Whey protein powder" to 30.0),
            "2 scoops whey" to ("Whey protein powder" to 60.0),
            "1 scoop of protein" to ("Whey protein powder" to 30.0),
            "1 scoop whey isolate" to ("Whey protein isolate" to 30.0),
            "1 scoop pea protein" to ("Plant protein powder" to 30.0),
            "1 scoop casein" to ("Casein protein powder" to 30.0),
            "2 tbsp protein powder" to ("Whey protein powder" to 30 * 0.406),
            "2 tbsp hemp hearts" to ("Hemp hearts" to 30 * 0.676),
            "1 tbsp almond butter" to ("Almond butter" to 15 * 1.057),
            "1 cup frozen strawberries" to ("Frozen strawberries" to 250 * 0.63),
            "1/4 cup milk powder" to ("Skim milk powder" to 62.5 * 0.507),
        )
        for ((text, expected) in lines) {
            val parsed = IngredientLineParser.parse(text)
            val match = catalog.suggestMatch(parsed.ingredient)
            val ingredient = match.best
            assertEquals(text, expected.first, ingredient?.name)
            assertTrue(text, match.confident)
            val units = db.ingredientUnitDao().observeForIngredient(ingredient!!.id).first().map { it.toModel() }
            val converted = UnitConverter.toBase(parsed.amount!!, parsed.unit, ingredient, units)
            converted as ConversionResult.Converted
            assertEquals(text, BaseUnit.GRAM, converted.baseUnit)
            assertEquals(text, expected.second, converted.amount, 0.01)
        }
    }

    @Test
    fun `label-valued powders carry their cited label, not a CNF food`() = runTest {
        mergeBundledSeed()
        val isolate = db.ingredientDao().observeBySeedKey("whey-protein-isolate").first()!!

        val nutrition = db.ingredientNutritionDao().observeForIngredient(isolate.id).first()!!

        assertEquals(NutritionSource.SEED_LABEL, nutrition.source)
        assertNull(nutrition.cnfFoodCode)
        assertEquals("NOW Whey Protein Isolate, unflavoured", nutrition.cnfFoodName)
        assertEquals(89.29, nutrition.proteinG!!, 0.001)
        assertEquals(30.0, nutrition.servingGrams!!, 0.0)
    }
}
