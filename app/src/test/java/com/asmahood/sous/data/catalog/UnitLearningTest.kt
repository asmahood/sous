package com.asmahood.sous.data.catalog

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.seed.SeedDatabase
import com.asmahood.sous.data.seed.SeedMerger
import com.asmahood.sous.data.seed.TestSeed
import com.asmahood.sous.data.settings.OfflineSettingsRepository
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.UnitConverter
import java.io.File
import java.time.Clock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Learning the equivalent the user gives for a recipe line's unit ("1 cup ≈ 90 g") as an ingredient unit. */
@RunWith(RobolectricTestRunner::class)
class UnitLearningTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun seed(version: Int, headGrams: Double = 300.0) = TestSeed(version)
        .category("Produce")
        .ingredient("broccoli", "Broccoli", units = mapOf("head" to headGrams))
        .ingredient("leek", "Leek")

    private class Catalog(
        val db: SousDatabase,
        val repository: CatalogRepository,
        val merge: suspend (TestSeed) -> Boolean,
    ) {
        suspend fun idOf(seedKey: String): Long = db.ingredientDao().getAll().single { it.seedKey == seedKey }.id

        suspend fun units(id: Long): List<Triple<String, Double, Boolean>> =
            db.ingredientUnitDao().getForIngredient(id).map { Triple(it.unit, it.factor, it.isSeeded) }

        suspend fun convert(id: Long, amount: Double, unit: String?): ConversionResult {
            val detail = repository.observeIngredient(id).first()!!
            return UnitConverter.toBase(amount, unit, detail.ingredient, detail.units)
        }
    }

    private fun withCatalog(block: suspend TestScope.(Catalog) -> Unit) = runTest {
        val db = inMemoryDatabase()
        val seedFile = File(tmp.root, "seed.db")
        val seedDatabase = SeedDatabase { seedFile }
        val settings = OfflineSettingsRepository(
            PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "settings.preferences_pb") },
        )
        val merger = SeedMerger(db, seedDatabase, settings)
        val merge: suspend (TestSeed) -> Boolean = { seed ->
            seed.writeTo(seedFile)
            merger.mergeIfNeeded()
        }
        try {
            assertTrue(merge(seed(version = 1)))
            block(Catalog(db, OfflineCatalogRepository(db, seedDatabase, Clock.systemUTC()), merge))
        } finally {
            db.close()
        }
    }

    @Test
    fun `a learned unit converts lines in that unit`() = withCatalog { catalog ->
        val id = catalog.idOf("broccoli")
        assertTrue(catalog.convert(id, 2.0, "cups") is ConversionResult.NeedsConversion)

        val result = catalog.repository.learnUnit(id, "cup", 90.0)

        assertTrue(result is LearnUnitResult.Learned)
        val converted = catalog.convert(id, 2.0, "cups") as ConversionResult.Converted
        assertEquals(180.0, converted.amount, 1e-9)
    }

    @Test
    fun `a learned each unit converts lines without a unit`() = withCatalog { catalog ->
        val id = catalog.idOf("broccoli")
        assertEquals(ConversionResult.NeedsConversion(null, BaseUnit.GRAM), catalog.convert(id, 2.0, null))

        val result = catalog.repository.learnUnit(id, UnitConverter.PLAIN_COUNT_UNIT, 350.0)

        assertTrue(result is LearnUnitResult.Learned)
        assertEquals(ConversionResult.Converted(700.0, BaseUnit.GRAM), catalog.convert(id, 2.0, null))
        assertEquals(ConversionResult.Converted(350.0, BaseUnit.GRAM), catalog.convert(id, 1.0, "each"))
        assertEquals(LearnUnitResult.AlreadyKnown, catalog.repository.learnUnit(id, UnitConverter.PLAIN_COUNT_UNIT, 400.0))
    }

    @Test
    fun `a learned unit is the user's, trimmed and lowercase, and the ingredient stays unmodified`() = withCatalog { catalog ->
        val id = catalog.idOf("broccoli")

        catalog.repository.learnUnit(id, "  Large   Bunch ", 500.0)

        assertEquals(
            listOf(Triple("head", 300.0, true), Triple("large bunch", 500.0, false)),
            catalog.units(id),
        )
        assertFalse(catalog.db.ingredientDao().getById(id)!!.userModified)
    }

    @Test
    fun `a unit the ingredient already has, as the converter reads names, is kept`() = withCatalog { catalog ->
        val id = catalog.idOf("broccoli")
        catalog.repository.learnUnit(id, "tablespoon", 5.0)

        assertEquals(LearnUnitResult.AlreadyKnown, catalog.repository.learnUnit(id, "tbsp", 7.0))
        assertEquals(LearnUnitResult.AlreadyKnown, catalog.repository.learnUnit(id, "Heads", 100.0))

        assertEquals(listOf(Triple("head", 300.0, true), Triple("tablespoon", 5.0, false)), catalog.units(id))
    }

    @Test
    fun `nothing is learned for a missing ingredient`() = withCatalog { catalog ->
        assertEquals(LearnUnitResult.NotFound, catalog.repository.learnUnit(9_999, "cup", 90.0))
        assertTrue(catalog.db.ingredientUnitDao().getForIngredient(9_999).isEmpty())
    }

    @Test
    fun `a blank name or a factor that isn't positive is refused`() = withCatalog { catalog ->
        val id = catalog.idOf("broccoli")
        listOf("" to 1.0, "  " to 1.0, "." to 1.0, "cup" to 0.0, "cup" to -1.0, "cup" to Double.NaN, "cup" to Double.POSITIVE_INFINITY)
            .forEach { (unit, factor) ->
                val error = runCatching { catalog.repository.learnUnit(id, unit, factor) }.exceptionOrNull()
                assertTrue("$unit = $factor", error is IllegalArgumentException)
            }
        assertEquals(listOf(Triple("head", 300.0, true)), catalog.units(id))
    }

    @Test
    fun `a learned unit survives seed updates and Reset to default`() = withCatalog { catalog ->
        val id = catalog.idOf("broccoli")
        catalog.repository.learnUnit(id, "cup", 90.0)

        assertTrue(catalog.merge(seed(version = 2, headGrams = 350.0)))
        assertEquals(listOf(Triple("cup", 90.0, false), Triple("head", 350.0, true)), catalog.units(id))

        val ingredient = catalog.repository.observeIngredient(id).first()!!.ingredient
        catalog.repository.updateIngredient(ingredient.copy(fridgeDays = 2))
        assertEquals(ResetIngredientResult.Reset, catalog.repository.resetIngredient(id))
        assertEquals(listOf(Triple("cup", 90.0, false), Triple("head", 350.0, true)), catalog.units(id))
    }
}
