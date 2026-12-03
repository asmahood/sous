package com.asmahood.sous.data.recipe

import app.cash.turbine.test
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.engine.model.RecipeType
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Listing recipes for the Recipes tab. */
@RunWith(RobolectricTestRunner::class)
class RecipeSummariesTest {

    private lateinit var db: SousDatabase
    private lateinit var repository: OfflineRecipeRepository
    private var garlic = 0L

    @Before
    fun setUp() = runTest {
        db = inMemoryDatabase()
        repository = OfflineRecipeRepository(db, Clock.fixed(Instant.parse("2026-12-02T18:00:00Z"), ZoneOffset.UTC))
        val categoryId = db.categoryDao().insertAll(listOf(category())).single()
        garlic = db.ingredientDao().insert(ingredient(categoryId, "Garlic"))
    }

    @After
    fun tearDown() = db.close()

    private suspend fun create(name: String, type: RecipeType): Long {
        val draft = RecipeDraft(
            name = name,
            type = type,
            servings = 4,
            lines = listOf(IngredientLineDraft("1 bulb garlic", garlic, 1.0, "bulb")),
        )
        return (repository.createRecipe(draft) as SaveRecipeResult.Saved).id
    }

    @Test
    fun `no recipes lists nothing`() = runTest {
        assertEquals(emptyList<RecipeSummary>(), repository.observeRecipeSummaries().first())
    }

    @Test
    fun `recipes are listed by name ignoring case, with their type`() = runTest {
        val rub = create("smoky rub", RecipeType.SPICE_RUB)
        val chicken = create("Garlic chicken", RecipeType.MAIN)
        val beans = create("Baked beans", RecipeType.SIDE)
        val marinade = create("Teriyaki marinade", RecipeType.MARINADE)

        assertEquals(
            listOf(
                RecipeSummary(beans, "Baked beans", RecipeType.SIDE),
                RecipeSummary(chicken, "Garlic chicken", RecipeType.MAIN),
                RecipeSummary(rub, "smoky rub", RecipeType.SPICE_RUB),
                RecipeSummary(marinade, "Teriyaki marinade", RecipeType.MARINADE),
            ),
            repository.observeRecipeSummaries().first(),
        )
    }

    @Test
    fun `recipes with the same name keep the order they were created in`() = runTest {
        val first = create("Chili", RecipeType.MAIN)
        val second = create("chili", RecipeType.SIDE)

        assertEquals(listOf(first, second), repository.observeRecipeSummaries().first().map { it.id })
    }

    @Test
    fun `an open list re-emits when a recipe is saved`() = runTest {
        repository.observeRecipeSummaries().test {
            assertEquals(emptyList<RecipeSummary>(), awaitItem())

            val id = create("Garlic chicken", RecipeType.MAIN)

            assertEquals(listOf(RecipeSummary(id, "Garlic chicken", RecipeType.MAIN)), awaitItem())
        }
    }
}
