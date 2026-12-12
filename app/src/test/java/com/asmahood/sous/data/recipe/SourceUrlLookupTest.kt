package com.asmahood.sous.data.recipe

import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Finding a saved recipe by its source URL, for the duplicate-import warning. */
@RunWith(SousTestRunner::class)
class SourceUrlLookupTest {

    private val dispatcher = StandardTestDispatcher()

    private lateinit var db: SousDatabase
    private lateinit var repository: OfflineRecipeRepository
    private var garlic = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        db = inMemoryDatabase(dispatcher)
        repository = recipeRepository(db, Clock.fixed(Instant.parse("2026-12-02T18:00:00Z"), ZoneOffset.UTC), dispatcher)
        val categoryId = db.categoryDao().insertAll(listOf(category())).single()
        garlic = db.ingredientDao().insert(ingredient(categoryId, "Garlic"))
    }

    @After
    fun tearDown() = db.close()

    private fun draft(name: String, sourceUrl: String? = null) = RecipeDraft(
        name = name,
        type = RecipeType.MAIN,
        servings = 4,
        lines = listOf(IngredientLineDraft("2 cloves garlic", garlic, 2.0, "clove")),
        source = if (sourceUrl == null) RecipeSource.MANUAL else RecipeSource.URL,
        sourceUrl = sourceUrl,
    )

    private suspend fun saved(draft: RecipeDraft): Long = (repository.createRecipe(draft) as SaveRecipeResult.Saved).id

    @Test
    fun `a recipe is found by its source URL however the link is written`() = runTest(dispatcher) {
        val id = saved(draft("Dal", "https://example.com/recipes/dal"))

        val expected = RecipeSummary(id, "Dal", RecipeType.MAIN)
        assertEquals(expected, repository.findBySourceUrl("https://example.com/recipes/dal"))
        assertEquals(expected, repository.findBySourceUrl(" http://EXAMPLE.com:80/recipes/dal/?utm_source=share&fbclid=x#step-2 "))
    }

    @Test
    fun `nothing is found for another page, a manual recipe or a blank URL`() = runTest(dispatcher) {
        assertNull(repository.findBySourceUrl("https://example.com/recipes/dal"))

        saved(draft("Dal", "https://example.com/recipes/dal"))
        saved(draft("Stir fry"))

        assertNull(repository.findBySourceUrl("https://example.com/recipes/chana-masala"))
        assertNull(repository.findBySourceUrl("https://example.com/recipes/dal?serves=2"))
        assertNull(repository.findBySourceUrl(""))
        assertNull(repository.findBySourceUrl("   "))
    }

    @Test
    fun `the oldest of several recipes with the same source URL is found`() = runTest(dispatcher) {
        val first = saved(draft("Dal", "https://example.com/recipes/dal"))
        saved(draft("Dal again", "http://example.com/recipes/dal/"))

        assertEquals(first, repository.findBySourceUrl("https://example.com/recipes/dal")?.id)
    }

    @Test
    fun `editing a recipe keeps its source and source URL`() = runTest(dispatcher) {
        val id = saved(draft("Dal", "https://example.com/recipes/dal"))
        val loaded = repository.getRecipeDraft(id)!!

        repository.updateRecipe(id, loaded.copy(name = "Red lentil dal"))
        repository.updateRecipe(id, loaded.copy(source = RecipeSource.MANUAL, sourceUrl = "https://example.com/other"))

        val recipe = db.recipeDao().getById(id)!!
        assertEquals(RecipeSource.URL, recipe.source)
        assertEquals("https://example.com/recipes/dal", recipe.sourceUrl)
        assertEquals(id, repository.findBySourceUrl("https://example.com/recipes/dal")?.id)
        assertNull(repository.findBySourceUrl("https://example.com/other"))
    }
}
