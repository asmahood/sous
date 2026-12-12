package com.asmahood.sous.data.recipe

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.testing.SousTestRunner
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Sweeping up photo files no recipe stores. */
@RunWith(SousTestRunner::class)
class OrphanPhotosTest {

    private val dispatcher = StandardTestDispatcher()

    private val now = Instant.parse("2026-12-07T12:00:00Z")
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val photosDir = File(context.filesDir, RecipePhotos.DIRECTORY)
    private lateinit var db: SousDatabase
    private lateinit var repository: OfflineRecipeRepository
    private var garlic = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        db = inMemoryDatabase(dispatcher)
        repository = recipeRepository(db, Clock.fixed(now, ZoneOffset.UTC), dispatcher)
        val categoryId = db.categoryDao().insertAll(listOf(category())).single()
        garlic = db.ingredientDao().insert(ingredient(categoryId, "Garlic"))
        photosDir.mkdirs()
    }

    @After
    fun tearDown() {
        db.close()
        photosDir.deleteRecursively()
    }

    private fun photo(name: String, age: java.time.Duration): File =
        File(photosDir, name).apply {
            writeText("photo")
            setLastModified((now - age).toEpochMilli())
        }

    private suspend fun create(photoPath: String) {
        repository.createRecipe(
            RecipeDraft(
                name = "Roast chicken",
                servings = 4,
                photoPath = photoPath,
                lines = listOf(IngredientLineDraft("garlic", garlic, 1.0)),
            ),
        )
    }

    @Test
    fun `deletes old photos no recipe stores and keeps the rest`() = runTest(dispatcher) {
        val twoDays = java.time.Duration.ofDays(2)
        val saved = photo("saved.jpg", twoDays)
        val orphan = photo("orphan.jpg", twoDays)
        val justImported = photo("new.jpg", java.time.Duration.ofMinutes(5))
        create(saved.path)

        repository.deleteOrphanPhotos()

        assertTrue(saved.exists())
        assertFalse(orphan.exists())
        assertTrue(justImported.exists())
    }
}
