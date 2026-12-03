package com.asmahood.sous.data.catalog

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.seed.SeedDatabase
import com.asmahood.sous.data.seed.SeedMerger
import com.asmahood.sous.data.seed.TestSeed
import com.asmahood.sous.data.settings.OfflineSettingsRepository
import java.io.File
import java.time.Clock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Learning a recipe line's ingredient text as an alias when the user corrects its match. */
@RunWith(RobolectricTestRunner::class)
class AliasLearningTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun seed(version: Int, chickpeaFridgeDays: Int = 5) = TestSeed(version)
        .category("Produce")
        .category("Pantry")
        .ingredient("green-onion", "Green onion", aliases = listOf("scallion", "spring onion"))
        .ingredient("leek", "Leek")
        .ingredient("chickpea", "Chickpea", "Pantry", fridgeDays = chickpeaFridgeDays)
        .ingredient("cilantro", "Cilantro", aliases = listOf("coriander"))

    private class Catalog(
        val db: SousDatabase,
        val repository: CatalogRepository,
        val merge: suspend (TestSeed) -> Boolean,
    ) {
        suspend fun idOf(seedKey: String): Long = db.ingredientDao().getAll().single { it.seedKey == seedKey }.id

        suspend fun aliases(id: Long): List<Pair<String, Boolean>> =
            db.ingredientAliasDao().getForIngredient(id).map { it.alias to it.isSeeded }

        suspend fun allAliases(): List<String> = db.ingredientAliasDao().getAll().map { it.alias }.sorted()

        suspend fun best(text: String): String? = repository.suggestMatch(text).best?.name

        suspend fun search(query: String): List<String> = repository.search(query).first().map { it.name }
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

    // --- learning ---

    @Test
    fun `a corrected line's text matches the chosen ingredient next time`() = withCatalog { catalog ->
        val chickpea = catalog.idOf("chickpea")
        assertNull(catalog.best("garbanzo beans"))

        val result = catalog.repository.learnAlias(chickpea, "garbanzo beans")

        assertTrue(result is LearnAliasResult.Learned)
        assertEquals("Chickpea", catalog.best("garbanzo beans"))
        assertEquals("Chickpea", catalog.best("garbanzo bean"))
    }

    @Test
    fun `a learned alias is the user's, lowercase with single spaces`() = withCatalog { catalog ->
        val chickpea = catalog.idOf("chickpea")

        val result = catalog.repository.learnAlias(chickpea, "  Garbanzo   Beans ")

        val stored = catalog.db.ingredientAliasDao().getForIngredient(chickpea).single()
        assertEquals(LearnAliasResult.Learned(stored.id), result)
        assertEquals("garbanzo beans", stored.alias)
        assertFalse(stored.isSeeded)
    }

    @Test
    fun `search finds the ingredient by a learned alias`() = withCatalog { catalog ->
        assertEquals(emptyList<String>(), catalog.search("garbanzo"))

        catalog.repository.learnAlias(catalog.idOf("chickpea"), "garbanzo beans")

        assertEquals(listOf("Chickpea"), catalog.search("garbanzo"))
        assertEquals("garbanzo beans", catalog.db.ingredientSearchDao().row(catalog.idOf("chickpea"))?.aliases)
    }

    @Test
    fun `learning doesn't mark a seeded ingredient user-modified`() = withCatalog { catalog ->
        val chickpea = catalog.idOf("chickpea")

        catalog.repository.learnAlias(chickpea, "garbanzo beans")

        assertFalse(catalog.db.ingredientDao().getById(chickpea)!!.userModified)
    }

    // --- skipped text ---

    @Test
    fun `the ingredient's own name is already known`() = withCatalog { catalog ->
        val greenOnion = catalog.idOf("green-onion")
        val before = catalog.allAliases()

        assertEquals(LearnAliasResult.AlreadyKnown, catalog.repository.learnAlias(greenOnion, "Green onion"))
        assertEquals(LearnAliasResult.AlreadyKnown, catalog.repository.learnAlias(greenOnion, "green onions"))

        assertEquals(before, catalog.allAliases())
    }

    @Test
    fun `the ingredient's own alias is already known, singular or plural`() = withCatalog { catalog ->
        val greenOnion = catalog.idOf("green-onion")
        val before = catalog.allAliases()

        assertEquals(LearnAliasResult.AlreadyKnown, catalog.repository.learnAlias(greenOnion, "scallion"))
        assertEquals(LearnAliasResult.AlreadyKnown, catalog.repository.learnAlias(greenOnion, "Scallions"))
        assertEquals(LearnAliasResult.AlreadyKnown, catalog.repository.learnAlias(greenOnion, "spring  onions"))

        assertEquals(before, catalog.allAliases())
    }

    @Test
    fun `a learned alias is known the second time`() = withCatalog { catalog ->
        val chickpea = catalog.idOf("chickpea")
        catalog.repository.learnAlias(chickpea, "garbanzo beans")

        assertEquals(LearnAliasResult.AlreadyKnown, catalog.repository.learnAlias(chickpea, "garbanzo bean"))
        assertEquals(listOf("garbanzo beans" to false), catalog.aliases(chickpea))
    }

    @Test
    fun `another ingredient's alias stays with it`() = withCatalog { catalog ->
        val leek = catalog.idOf("leek")
        val before = catalog.allAliases()

        val result = catalog.repository.learnAlias(leek, "scallions")

        assertTrue(result is LearnAliasResult.BelongsToOther)
        val duplicate = (result as LearnAliasResult.BelongsToOther).duplicate
        assertEquals("Green onion", duplicate.ingredient.name)
        assertEquals("scallion", duplicate.matchedAlias)
        assertEquals(before, catalog.allAliases())
        assertEquals("Green onion", catalog.best("scallions"))
    }

    @Test
    fun `another ingredient's name stays with it`() = withCatalog { catalog ->
        val result = catalog.repository.learnAlias(catalog.idOf("cilantro"), "leeks")

        assertTrue(result is LearnAliasResult.BelongsToOther)
        val duplicate = (result as LearnAliasResult.BelongsToOther).duplicate
        assertEquals("Leek", duplicate.ingredient.name)
        assertNull(duplicate.matchedAlias)
        assertEquals(emptyList<Pair<String, Boolean>>(), catalog.aliases(catalog.idOf("leek")))
        assertEquals(listOf("coriander" to true), catalog.aliases(catalog.idOf("cilantro")))
    }

    @Test
    fun `blank or wordless text and unknown ingredients save nothing`() = withCatalog { catalog ->
        val before = catalog.allAliases()

        assertEquals(LearnAliasResult.Blank, catalog.repository.learnAlias(catalog.idOf("chickpea"), "   "))
        assertEquals(LearnAliasResult.NotFound, catalog.repository.learnAlias(9_999L, "garbanzo beans"))
        repeat(2) {
            assertEquals(LearnAliasResult.Blank, catalog.repository.learnAlias(catalog.idOf("chickpea"), "-"))
            assertEquals(LearnAliasResult.Blank, catalog.repository.learnAlias(catalog.idOf("chickpea"), " & … "))
        }

        assertEquals(before, catalog.allAliases())
    }

    // --- surviving seed updates and reset ---

    @Test
    fun `a learned alias survives a seed update`() = withCatalog { catalog ->
        val chickpea = catalog.idOf("chickpea")
        catalog.repository.learnAlias(chickpea, "garbanzo beans")

        assertTrue(catalog.merge(seed(version = 2, chickpeaFridgeDays = 9)))

        assertEquals(9, catalog.db.ingredientDao().getById(chickpea)!!.fridgeDays)
        assertEquals(listOf("garbanzo beans" to false), catalog.aliases(chickpea))
        assertEquals("Chickpea", catalog.best("garbanzo beans"))
        assertEquals(listOf("Chickpea"), catalog.search("garbanzo"))
    }

    @Test
    fun `a learned alias survives Reset to default`() = withCatalog { catalog ->
        val greenOnion = catalog.idOf("green-onion")
        catalog.repository.learnAlias(greenOnion, "green shallots")
        val edited = catalog.db.ingredientDao().getById(greenOnion)!!
        catalog.repository.updateIngredient(
            catalog.repository.observeIngredient(greenOnion).first()!!.ingredient.copy(fridgeDays = edited.fridgeDays!! + 3),
        )

        assertEquals(ResetIngredientResult.Reset, catalog.repository.resetIngredient(greenOnion))

        assertEquals(
            listOf("green shallots" to false, "scallion" to true, "spring onion" to true),
            catalog.aliases(greenOnion),
        )
        assertEquals("Green onion", catalog.best("green shallots"))
    }
}
