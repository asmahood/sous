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
import com.asmahood.sous.engine.recipes.IngredientLineParser
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.testing.SousTestRunner
import java.io.File
import java.time.Clock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/**
 * Recipe lines that call for citrus juice by volume, read against the bundled seed: they link to
 * the fruit through its "… juice" alias and convert through the juice in one fruit (#345).
 */
@RunWith(SousTestRunner::class)
class BundledSeedCitrusTest {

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

    @Test
    fun `juice lines link to the fruit and count as part of one`() = runTest {
        val settings = OfflineSettingsRepository(
            PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { File(tmp.root, "settings.preferences_pb") }),
        )
        assertTrue(SeedMerger(db, SeedDatabase(AssetSeedFile(context)), settings).mergeIfNeeded())
        val catalog = OfflineCatalogRepository(db, NoSeed, Clock.systemUTC())

        val lines = listOf(
            "2 tbsp lemon juice" to ("Lemon" to 2 / 3.0),
            "1 tbsp fresh lemon juice" to ("Lemon" to 1 / 3.0),
            "1/4 cup lime juice" to ("Lime" to 62.5 / 30),
            "1/2 cup orange juice" to ("Orange" to 125 / 80.0),
            "1 lemon" to ("Lemon" to 1.0),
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
            assertEquals(text, BaseUnit.EACH, converted.baseUnit)
            assertEquals(text, expected.second, converted.amount, 0.001)
        }
    }
}
