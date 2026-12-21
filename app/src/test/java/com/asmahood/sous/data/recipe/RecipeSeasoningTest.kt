package com.asmahood.sous.data.recipe

import com.asmahood.sous.data.catalog.assertThrowsIllegalArgument
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.data.recipe.RecipeField.MARINATE_MAX_HOURS
import com.asmahood.sous.data.recipe.RecipeField.MARINATE_MIN_HOURS
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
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

/** A main or side's seasoning and a marinade's marinating hours: saving, validation, editing and copying. */
@RunWith(SousTestRunner::class)
class RecipeSeasoningTest {

    private val dispatcher = StandardTestDispatcher()

    private val now = Instant.parse("2026-12-10T18:00:00Z")
    private lateinit var db: SousDatabase
    private lateinit var repository: OfflineRecipeRepository
    private var garlic = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        db = inMemoryDatabase(dispatcher)
        repository = recipeRepository(db, Clock.fixed(now, ZoneOffset.UTC), dispatcher)
        val categoryId = db.categoryDao().insertAll(listOf(category())).single()
        garlic = db.ingredientDao().insert(ingredient(categoryId, "Garlic"))
    }

    @After
    fun tearDown() = db.close()

    private fun draft(
        type: RecipeType,
        seasoning: Seasoning = Seasoning.NONE,
        min: Double? = null,
        max: Double? = null,
    ) = RecipeDraft(
        name = "Garlic thing",
        type = type,
        servings = 4,
        lines = listOf(IngredientLineDraft("2 cloves garlic", garlic, 2.0, "clove")),
        seasoning = seasoning,
        marinateMinHours = min,
        marinateMaxHours = max,
    )

    private suspend fun saved(draft: RecipeDraft): Long = (repository.createRecipe(draft) as SaveRecipeResult.Saved).id

    private suspend fun invalid(draft: RecipeDraft): SaveRecipeResult.Invalid =
        repository.createRecipe(draft) as SaveRecipeResult.Invalid

    private suspend fun recipe(id: Long) = db.recipeDao().getById(id)!!

    private fun recipeCount(): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM recipe").use { it.moveToFirst(); it.getInt(0) }

    // --- Seasoning ---

    @Test
    fun `a main or side saves its seasoning`() = runTest(dispatcher) {
        assertEquals(Seasoning.RUBBED, recipe(saved(draft(RecipeType.MAIN, Seasoning.RUBBED))).seasoning)
        assertEquals(Seasoning.MARINATED, recipe(saved(draft(RecipeType.MAIN, Seasoning.MARINATED))).seasoning)
        assertEquals(Seasoning.SEASONED, recipe(saved(draft(RecipeType.SIDE, Seasoning.SEASONED))).seasoning)
        assertEquals(Seasoning.GLAZED, recipe(saved(draft(RecipeType.SIDE, Seasoning.GLAZED))).seasoning)
        assertEquals(Seasoning.DRESSED, recipe(saved(draft(RecipeType.SIDE, Seasoning.DRESSED))).seasoning)
    }

    @Test
    fun `a side can't be marinated and a main can't be glazed or dressed (#364)`() = runTest(dispatcher) {
        assertEquals(Seasoning.NONE, recipe(saved(draft(RecipeType.SIDE, Seasoning.MARINATED))).seasoning)
        assertEquals(Seasoning.SEASONED, recipe(saved(draft(RecipeType.SIDE, Seasoning.RUBBED))).seasoning)
        assertEquals(Seasoning.NONE, recipe(saved(draft(RecipeType.MAIN, Seasoning.GLAZED))).seasoning)
        assertEquals(Seasoning.RUBBED, recipe(saved(draft(RecipeType.MAIN, Seasoning.SEASONED))).seasoning)
    }

    @Test
    fun `a rub, marinade, glaze or dressing saves no seasoning`() = runTest(dispatcher) {
        assertEquals(Seasoning.NONE, recipe(saved(draft(RecipeType.SPICE_RUB, Seasoning.RUBBED))).seasoning)
        assertEquals(Seasoning.NONE, recipe(saved(draft(RecipeType.MARINADE, Seasoning.MARINATED))).seasoning)
        assertEquals(Seasoning.NONE, recipe(saved(draft(RecipeType.GLAZE, Seasoning.GLAZED))).seasoning)
        assertEquals(Seasoning.NONE, recipe(saved(draft(RecipeType.DRESSING, Seasoning.DRESSED))).seasoning)
    }

    // --- Marinating hours ---

    @Test
    fun `a marinade saves its minimum and maximum hours`() = runTest(dispatcher) {
        val saved = recipe(saved(draft(RecipeType.MARINADE, min = 4.0, max = 24.0)))
        assertEquals(4.0, saved.marinateMinHours)
        assertEquals(24.0, saved.marinateMaxHours)
    }

    @Test
    fun `a marinade saves a minimum alone, a fractional one, or none`() = runTest(dispatcher) {
        val minOnly = recipe(saved(draft(RecipeType.MARINADE, min = 0.5)))
        assertEquals(0.5, minOnly.marinateMinHours)
        assertNull(minOnly.marinateMaxHours)
        val none = recipe(saved(draft(RecipeType.MARINADE)))
        assertNull(none.marinateMinHours)
        assertNull(none.marinateMaxHours)
    }

    @Test
    fun `a maximum equal to the minimum is fine`() = runTest(dispatcher) {
        assertEquals(6.0, recipe(saved(draft(RecipeType.MARINADE, min = 6.0, max = 6.0))).marinateMaxHours)
    }

    @Test
    fun `other types save no marinating hours`() = runTest(dispatcher) {
        RecipeType.entries.filter { it != RecipeType.MARINADE }.forEach { type ->
            val saved = recipe(saved(draft(type, min = 4.0, max = 2.0)))
            assertNull(type.name, saved.marinateMinHours)
            assertNull(type.name, saved.marinateMaxHours)
        }
    }

    @Test
    fun `a maximum below the minimum is out of range and nothing is saved`() = runTest(dispatcher) {
        val result = invalid(draft(RecipeType.MARINADE, min = 8.0, max = 4.0))
        assertEquals(setOf(MARINATE_MAX_HOURS), result.outOfRange)
        assertEquals(emptySet<RecipeField>(), result.missing)
        assertEquals(0, recipeCount())
    }

    @Test
    fun `hours that aren't positive are out of range`() = runTest(dispatcher) {
        assertEquals(setOf(MARINATE_MIN_HOURS), invalid(draft(RecipeType.MARINADE, min = 0.0)).outOfRange)
        assertEquals(
            setOf(MARINATE_MIN_HOURS, MARINATE_MAX_HOURS),
            invalid(draft(RecipeType.MARINADE, min = 0.0, max = 0.0)).outOfRange,
        )
        assertEquals(0, recipeCount())
    }

    @Test
    fun `a maximum without a minimum leaves the minimum missing`() = runTest(dispatcher) {
        val result = invalid(draft(RecipeType.MARINADE, max = 12.0))
        assertEquals(setOf(MARINATE_MIN_HOURS), result.missing)
        assertEquals(emptySet<RecipeField>(), result.outOfRange)
    }

    @Test
    fun `hours errors come with the other missing fields`() = runTest(dispatcher) {
        val result = invalid(draft(RecipeType.MARINADE, min = 8.0, max = 4.0).copy(name = " "))
        assertEquals(setOf(RecipeField.NAME), result.missing)
        assertEquals(setOf(MARINATE_MAX_HOURS), result.outOfRange)
    }

    @Test
    fun `hours that aren't finite throw`() = runTest(dispatcher) {
        assertThrowsIllegalArgument { repository.createRecipe(draft(RecipeType.MARINADE, min = Double.NaN)) }
        assertThrowsIllegalArgument { repository.createRecipe(draft(RecipeType.MARINADE, min = 1.0, max = Double.POSITIVE_INFINITY)) }
    }

    // --- Editing and copying ---

    @Test
    fun `the draft carries the seasoning and hours`() = runTest(dispatcher) {
        val main = repository.getRecipeDraft(saved(draft(RecipeType.MAIN, Seasoning.MARINATED)))!!
        assertEquals(Seasoning.MARINATED, main.seasoning)
        val marinade = repository.getRecipeDraft(saved(draft(RecipeType.MARINADE, min = 2.0, max = 12.0)))!!
        assertEquals(2.0, marinade.marinateMinHours)
        assertEquals(12.0, marinade.marinateMaxHours)
    }

    @Test
    fun `updating saves the new seasoning and hours`() = runTest(dispatcher) {
        val main = saved(draft(RecipeType.MAIN, Seasoning.RUBBED))
        repository.updateRecipe(main, draft(RecipeType.MAIN, Seasoning.MARINATED))
        assertEquals(Seasoning.MARINATED, recipe(main).seasoning)

        val marinade = saved(draft(RecipeType.MARINADE, min = 2.0, max = 12.0))
        repository.updateRecipe(marinade, draft(RecipeType.MARINADE, min = 4.0))
        assertEquals(4.0, recipe(marinade).marinateMinHours)
        assertNull(recipe(marinade).marinateMaxHours)
    }

    @Test
    fun `updating validates the hours and keeps the saved recipe`() = runTest(dispatcher) {
        val marinade = saved(draft(RecipeType.MARINADE, min = 2.0))
        val result = repository.updateRecipe(marinade, draft(RecipeType.MARINADE, min = 6.0, max = 3.0))
        assertEquals(setOf(MARINATE_MAX_HOURS), (result as SaveRecipeResult.Invalid).outOfRange)
        assertEquals(2.0, recipe(marinade).marinateMinHours)
    }

    @Test
    fun `changing the type clears what the new type doesn't have`() = runTest(dispatcher) {
        val main = saved(draft(RecipeType.MAIN, Seasoning.RUBBED))
        repository.updateRecipe(main, draft(RecipeType.MARINADE, Seasoning.RUBBED, min = 4.0))
        assertEquals(Seasoning.NONE, recipe(main).seasoning)
        assertEquals(4.0, recipe(main).marinateMinHours)

        repository.updateRecipe(main, draft(RecipeType.SIDE, Seasoning.GLAZED, min = 4.0))
        assertEquals(Seasoning.GLAZED, recipe(main).seasoning)
        assertNull(recipe(main).marinateMinHours)

        // A side can't be marinated (#364).
        repository.updateRecipe(main, draft(RecipeType.SIDE, Seasoning.MARINATED))
        assertEquals(Seasoning.NONE, recipe(main).seasoning)
    }

    @Test
    fun `a copy keeps the seasoning and hours`() = runTest(dispatcher) {
        val main = repository.duplicateRecipe(saved(draft(RecipeType.MAIN, Seasoning.MARINATED)))!!
        assertEquals(Seasoning.MARINATED, recipe(main).seasoning)
        val marinade = repository.duplicateRecipe(saved(draft(RecipeType.MARINADE, min = 4.0, max = 24.0)))!!
        assertEquals(4.0, recipe(marinade).marinateMinHours)
        assertEquals(24.0, recipe(marinade).marinateMaxHours)
    }
}
