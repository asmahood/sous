package com.asmahood.sous.data.catalog

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.seed.AssetSeedFile
import com.asmahood.sous.data.seed.SeedDatabase
import com.asmahood.sous.data.seed.SeedMerger
import com.asmahood.sous.data.settings.OfflineSettingsRepository
import com.asmahood.sous.engine.recipes.IngredientLineParser
import com.asmahood.sous.testing.SousTestRunner
import java.io.File
import java.time.Clock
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

/** Match suggestions against the bundled seed catalog. */
@RunWith(SousTestRunner::class)
class MatchSuggestionTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun withSeededCatalog(block: suspend TestScope.(CatalogRepository, SousDatabase) -> Unit) = runTest {
        val seed = SeedDatabase(AssetSeedFile(ApplicationProvider.getApplicationContext()))
        val db = inMemoryDatabase()
        val settings = OfflineSettingsRepository(
            PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "settings.preferences_pb") },
        )
        try {
            assertTrue(SeedMerger(db, seed, settings).mergeIfNeeded())
            block(OfflineCatalogRepository(db, seed, Clock.systemUTC()), db)
        } finally {
            db.close()
        }
    }

    private suspend fun CatalogRepository.best(text: String): String? = suggestMatch(text).best?.name

    private suspend fun CatalogRepository.candidates(text: String): List<String> =
        suggestMatch(text).candidates.map { it.name }

    @Test
    fun `typed names and aliases suggest their ingredient`() = withSeededCatalog { catalog, _ ->
        assertEquals("Green onion", catalog.best("scallions"))
        assertEquals("Garlic", catalog.best("garlic"))
        assertEquals("Chicken thigh", catalog.best("boneless skinless chicken thighs"))
        assertEquals("Jalapeño", catalog.best("jalapenos"))
    }

    @Test
    fun `a parsed line's ingredient text is matched`() = withSeededCatalog { catalog, _ ->
        val line = IngredientLineParser.parse("2 cloves garlic, minced")
        assertEquals("Garlic", catalog.best(line.ingredient))
        assertEquals("Egg", catalog.best(IngredientLineParser.parse("3 medium eggs").ingredient))
    }

    @Test
    fun `words before the head noun don't stop a match`() = withSeededCatalog { catalog, _ ->
        assertEquals("Olive oil", catalog.best("cold-pressed olive oil"))
    }

    @Test
    fun `a generic head noun after another ingredient's word is offered, not pre-selected`() = withSeededCatalog { catalog, _ ->
        assertNull(catalog.best("garlic salt"))
        assertTrue("Salt" in catalog.candidates("garlic salt"))
        assertNull(catalog.best("cashew milk"))
        assertTrue("Milk" in catalog.candidates("cashew milk"))
    }

    @Test
    fun `the shortlist ranks the best match first`() = withSeededCatalog { catalog, _ ->
        val suggestion = catalog.suggestMatch("onion")
        assertEquals("Onion", suggestion.best?.name)
        assertEquals(suggestion.best, suggestion.candidates.first())
        assertTrue(suggestion.candidates.size <= 5)
        assertTrue(suggestion.candidates.map { it.name }.containsAll(listOf("Green onion", "Red onion")))

        assertEquals(listOf("Garlic powder", "Garlic"), catalog.candidates("garlic powder").take(2))
    }

    @Test
    fun `text naming nothing in the catalog has no suggestion`() = withSeededCatalog { catalog, _ ->
        assertEquals(MatchSuggestion(null, emptyList()), catalog.suggestMatch("dragonfruit"))
        assertEquals(MatchSuggestion(null, emptyList()), catalog.suggestMatch("   "))
    }

    @Test
    fun `an alias the user added is matched`() = withSeededCatalog { catalog, db ->
        assertNull(catalog.best("spring garlic shoots"))

        val garlicId = db.ingredientDao().getAll().single { it.name == "Garlic" }.id
        catalog.addAlias(garlicId, "Spring garlic shoots")

        assertEquals("Garlic", catalog.best("spring garlic shoots"))
    }

    @Test
    fun `exact names and aliases are confident, partial matches are not`() = withSeededCatalog { catalog, db ->
        assertTrue(catalog.suggestMatch("scallions").confident)
        assertTrue(catalog.suggestMatch(IngredientLineParser.parse("3 medium eggs").ingredient).confident)

        val olive = catalog.suggestMatch("cold-pressed olive oil")
        assertEquals("Olive oil", olive.best?.name)
        assertFalse(olive.confident)

        assertFalse(catalog.suggestMatch("garlic salt").confident)
        assertFalse(catalog.suggestMatch("dragonfruit").confident)
        assertFalse(catalog.suggestMatch("   ").confident)

        assertFalse(catalog.suggestMatch("spring garlic shoots").confident)
        val garlicId = db.ingredientDao().getAll().single { it.name == "Garlic" }.id
        catalog.addAlias(garlicId, "Spring garlic shoots")
        assertTrue(catalog.suggestMatch("spring garlic shoots").confident)
    }
}
