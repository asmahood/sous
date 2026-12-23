package com.asmahood.sous.data.recipe

import com.asmahood.sous.data.catalog.assertThrowsIllegalArgument
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.data.recipe.RecipeField.MARINATE_MAX_HOURS
import com.asmahood.sous.data.recipe.RecipeField.MARINATE_MIN_HOURS
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.testing.SousTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A main or side's seasoning, a marinated main's marinating hours (#387) and what it comes with,
 * and library status: saving, validation, editing and copying.
 */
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

    /** A marinated main: the marinating hours are the dish's (#387). */
    private fun marinated(min: Double? = null, max: Double? = null) = draft(RecipeType.MAIN, Seasoning.MARINATED, min, max)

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
        assertEquals(Seasoning.SAUCED, recipe(saved(draft(RecipeType.MAIN, Seasoning.SAUCED))).seasoning)
        assertEquals(Seasoning.SAUCED, recipe(saved(draft(RecipeType.SIDE, Seasoning.SAUCED))).seasoning)
    }

    @Test
    fun `a side can't be marinated and a main can't be glazed or dressed (#364)`() = runTest(dispatcher) {
        assertEquals(Seasoning.NONE, recipe(saved(draft(RecipeType.SIDE, Seasoning.MARINATED))).seasoning)
        assertEquals(Seasoning.SEASONED, recipe(saved(draft(RecipeType.SIDE, Seasoning.RUBBED))).seasoning)
        assertEquals(Seasoning.NONE, recipe(saved(draft(RecipeType.MAIN, Seasoning.GLAZED))).seasoning)
        assertEquals(Seasoning.RUBBED, recipe(saved(draft(RecipeType.MAIN, Seasoning.SEASONED))).seasoning)
    }

    @Test
    fun `a rub, marinade, glaze, dressing or sauce saves no seasoning`() = runTest(dispatcher) {
        assertEquals(Seasoning.NONE, recipe(saved(draft(RecipeType.SAUCE, Seasoning.SAUCED))).seasoning)
        assertEquals(Seasoning.NONE, recipe(saved(draft(RecipeType.SPICE_RUB, Seasoning.RUBBED))).seasoning)
        assertEquals(Seasoning.NONE, recipe(saved(draft(RecipeType.MARINADE, Seasoning.MARINATED))).seasoning)
        assertEquals(Seasoning.NONE, recipe(saved(draft(RecipeType.GLAZE, Seasoning.GLAZED))).seasoning)
        assertEquals(Seasoning.NONE, recipe(saved(draft(RecipeType.DRESSING, Seasoning.DRESSED))).seasoning)
    }

    @Test
    fun `observeSuits gives each seasoning's suits, and follows edits (#388)`() = runTest(dispatcher) {
        val sauce = saved(draft(RecipeType.SAUCE).copy(suits = setOf(Protein.CHICKEN, Protein.PORK)))
        val rub = saved(draft(RecipeType.SPICE_RUB))
        assertEquals(mapOf(sauce to setOf(Protein.CHICKEN, Protein.PORK)), repository.observeSuits().first())
        assertTrue(rub !in repository.observeSuits().first())

        repository.updateRecipe(rub, draft(RecipeType.SPICE_RUB).copy(suits = setOf(Protein.BEEF)))
        assertEquals(setOf(Protein.BEEF), repository.observeSuits().first()[rub])
    }

    // --- Marinating hours ---

    @Test
    fun `a marinated main saves its minimum and maximum hours`() = runTest(dispatcher) {
        val saved = recipe(saved(marinated(min = 4.0, max = 24.0)))
        assertEquals(4.0, saved.marinateMinHours)
        assertEquals(24.0, saved.marinateMaxHours)
    }

    @Test
    fun `a marinated main saves a minimum alone, a fractional one, or none`() = runTest(dispatcher) {
        val minOnly = recipe(saved(marinated(min = 0.5)))
        assertEquals(0.5, minOnly.marinateMinHours)
        assertNull(minOnly.marinateMaxHours)
        val none = recipe(saved(marinated()))
        assertNull(none.marinateMinHours)
        assertNull(none.marinateMaxHours)
    }

    @Test
    fun `a maximum equal to the minimum is fine`() = runTest(dispatcher) {
        assertEquals(6.0, recipe(saved(marinated(min = 6.0, max = 6.0))).marinateMaxHours)
    }

    @Test
    fun `only a marinated main saves marinating hours, never a marinade`() = runTest(dispatcher) {
        RecipeType.entries.forEach { type ->
            val saved = recipe(saved(draft(type, min = 4.0, max = 2.0)))
            assertNull(type.name, saved.marinateMinHours)
            assertNull(type.name, saved.marinateMaxHours)
        }
        assertNull(recipe(saved(draft(RecipeType.MAIN, Seasoning.RUBBED, min = 4.0))).marinateMinHours)
        assertNull(recipe(saved(draft(RecipeType.SIDE, Seasoning.MARINATED, min = 4.0))).marinateMinHours)
    }

    @Test
    fun `a maximum below the minimum is out of range and nothing is saved`() = runTest(dispatcher) {
        val result = invalid(marinated(min = 8.0, max = 4.0))
        assertEquals(setOf(MARINATE_MAX_HOURS), result.outOfRange)
        assertEquals(emptySet<RecipeField>(), result.missing)
        assertEquals(0, recipeCount())
    }

    @Test
    fun `hours that aren't positive are out of range`() = runTest(dispatcher) {
        assertEquals(setOf(MARINATE_MIN_HOURS), invalid(marinated(min = 0.0)).outOfRange)
        assertEquals(
            setOf(MARINATE_MIN_HOURS, MARINATE_MAX_HOURS),
            invalid(marinated(min = 0.0, max = 0.0)).outOfRange,
        )
        assertEquals(0, recipeCount())
    }

    @Test
    fun `a maximum without a minimum leaves the minimum missing`() = runTest(dispatcher) {
        val result = invalid(marinated(max = 12.0))
        assertEquals(setOf(MARINATE_MIN_HOURS), result.missing)
        assertEquals(emptySet<RecipeField>(), result.outOfRange)
    }

    @Test
    fun `hours errors come with the other missing fields`() = runTest(dispatcher) {
        val result = invalid(marinated(min = 8.0, max = 4.0).copy(name = " "))
        assertEquals(setOf(RecipeField.NAME), result.missing)
        assertEquals(setOf(MARINATE_MAX_HOURS), result.outOfRange)
    }

    @Test
    fun `hours that aren't finite throw`() = runTest(dispatcher) {
        assertThrowsIllegalArgument { repository.createRecipe(marinated(min = Double.NaN)) }
        assertThrowsIllegalArgument { repository.createRecipe(marinated(min = 1.0, max = Double.POSITIVE_INFINITY)) }
    }

    // --- Editing and copying ---

    @Test
    fun `the draft carries the seasoning and hours`() = runTest(dispatcher) {
        val main = repository.getRecipeDraft(saved(marinated(min = 2.0, max = 12.0)))!!
        assertEquals(Seasoning.MARINATED, main.seasoning)
        assertEquals(2.0, main.marinateMinHours)
        assertEquals(12.0, main.marinateMaxHours)
    }

    @Test
    fun `updating saves the new seasoning and hours`() = runTest(dispatcher) {
        val main = saved(draft(RecipeType.MAIN, Seasoning.RUBBED))
        repository.updateRecipe(main, marinated(min = 2.0, max = 12.0))
        assertEquals(Seasoning.MARINATED, recipe(main).seasoning)
        repository.updateRecipe(main, marinated(min = 4.0))
        assertEquals(4.0, recipe(main).marinateMinHours)
        assertNull(recipe(main).marinateMaxHours)
    }

    @Test
    fun `updating validates the hours and keeps the saved recipe`() = runTest(dispatcher) {
        val marinade = saved(marinated(min = 2.0))
        val result = repository.updateRecipe(marinade, marinated(min = 6.0, max = 3.0))
        assertEquals(setOf(MARINATE_MAX_HOURS), (result as SaveRecipeResult.Invalid).outOfRange)
        assertEquals(2.0, recipe(marinade).marinateMinHours)
    }

    @Test
    fun `changing the type clears what the new type doesn't have`() = runTest(dispatcher) {
        val main = saved(marinated(min = 4.0))
        assertEquals(4.0, recipe(main).marinateMinHours)
        repository.updateRecipe(main, draft(RecipeType.MARINADE, Seasoning.MARINATED, min = 4.0))
        assertEquals(Seasoning.NONE, recipe(main).seasoning)
        assertNull(recipe(main).marinateMinHours)

        repository.updateRecipe(main, draft(RecipeType.SIDE, Seasoning.GLAZED, min = 4.0))
        assertEquals(Seasoning.GLAZED, recipe(main).seasoning)
        assertNull(recipe(main).marinateMinHours)

        // A side can't be marinated (#364).
        repository.updateRecipe(main, draft(RecipeType.SIDE, Seasoning.MARINATED))
        assertEquals(Seasoning.NONE, recipe(main).seasoning)
    }

    @Test
    fun `a copy keeps the seasoning and hours`() = runTest(dispatcher) {
        val marinade = saved(draft(RecipeType.MARINADE))
        val main = repository.duplicateRecipe(saved(marinated(min = 4.0, max = 24.0).copy(defaultSeasoningId = marinade)))!!
        assertEquals(Seasoning.MARINATED, recipe(main).seasoning)
        assertEquals(4.0, recipe(main).marinateMinHours)
        assertEquals(24.0, recipe(main).marinateMaxHours)
        assertEquals(marinade, recipe(main).defaultSeasoningId)
    }

    // --- Comes with (#387) ---

    @Test
    fun `a seasoned main or side saves what it comes with, of its paired type`() = runTest(dispatcher) {
        val marinade = saved(draft(RecipeType.MARINADE))
        val sauce = saved(draft(RecipeType.SAUCE))
        assertEquals(marinade, recipe(saved(marinated().copy(defaultSeasoningId = marinade))).defaultSeasoningId)
        assertEquals(sauce, recipe(saved(draft(RecipeType.SIDE, Seasoning.SAUCED).copy(defaultSeasoningId = sauce))).defaultSeasoningId)
        assertEquals(marinade, repository.getRecipeDraft(saved(marinated().copy(defaultSeasoningId = marinade)))!!.defaultSeasoningId)
    }

    @Test
    fun `a comes-with of the wrong type, missing, itself or discarded is saved as none`() = runTest(dispatcher) {
        val sauce = saved(draft(RecipeType.SAUCE))
        val discarded = saved(draft(RecipeType.MARINADE).copy(libraryStatus = LibraryStatus.DISCARDED))
        assertNull(recipe(saved(marinated().copy(defaultSeasoningId = sauce))).defaultSeasoningId)
        assertNull(recipe(saved(marinated().copy(defaultSeasoningId = 999))).defaultSeasoningId)
        assertNull(recipe(saved(marinated().copy(defaultSeasoningId = discarded))).defaultSeasoningId)
        assertNull(recipe(saved(draft(RecipeType.MAIN).copy(defaultSeasoningId = sauce))).defaultSeasoningId)
        val main = saved(draft(RecipeType.MAIN, Seasoning.SAUCED))
        repository.updateRecipe(main, draft(RecipeType.MAIN, Seasoning.SAUCED).copy(defaultSeasoningId = main))
        assertNull(recipe(main).defaultSeasoningId)
    }

    @Test
    fun `changing the seasoning to another kind clears what it comes with`() = runTest(dispatcher) {
        val sauce = saved(draft(RecipeType.SAUCE))
        val main = saved(draft(RecipeType.MAIN, Seasoning.SAUCED).copy(defaultSeasoningId = sauce))
        repository.updateRecipe(main, draft(RecipeType.SIDE, Seasoning.SAUCED).copy(defaultSeasoningId = sauce))
        assertEquals(sauce, recipe(main).defaultSeasoningId)
        repository.updateRecipe(main, draft(RecipeType.SIDE, Seasoning.GLAZED).copy(defaultSeasoningId = sauce))
        assertNull(recipe(main).defaultSeasoningId)
    }

    @Test
    fun `deleting the recipe it comes with clears the link`() = runTest(dispatcher) {
        val sauce = saved(draft(RecipeType.SAUCE))
        val main = saved(draft(RecipeType.MAIN, Seasoning.SAUCED).copy(defaultSeasoningId = sauce))
        repository.deleteRecipe(sauce)
        assertNull(recipe(main).defaultSeasoningId)
    }

    // --- Library status (#387) ---

    @Test
    fun `a trial is saved as one, kept by an edit, and kept or discarded through its status`() = runTest(dispatcher) {
        val trial = saved(draft(RecipeType.SPICE_RUB).copy(libraryStatus = LibraryStatus.TRIAL))
        assertEquals(LibraryStatus.TRIAL, recipe(trial).libraryStatus)
        assertEquals(LibraryStatus.LIBRARY, recipe(saved(draft(RecipeType.SPICE_RUB))).libraryStatus)
        repository.updateRecipe(trial, draft(RecipeType.SPICE_RUB).copy(name = "Renamed"))
        assertEquals(LibraryStatus.TRIAL, recipe(trial).libraryStatus)

        assertTrue(repository.setLibraryStatus(trial, LibraryStatus.LIBRARY))
        assertEquals(LibraryStatus.LIBRARY, recipe(trial).libraryStatus)
        assertTrue(repository.setLibraryStatus(trial, LibraryStatus.DISCARDED))
        assertEquals(LibraryStatus.DISCARDED, recipe(trial).libraryStatus)
        assertFalse(repository.setLibraryStatus(999, LibraryStatus.LIBRARY))
    }

    @Test
    fun `the library lists no trial and nothing discarded, but every recipe is still listed for names`() = runTest(dispatcher) {
        val rub = saved(draft(RecipeType.SPICE_RUB).copy(name = "Cajun rub"))
        val trial = saved(draft(RecipeType.SPICE_RUB).copy(name = "AI rub", libraryStatus = LibraryStatus.TRIAL))
        val gone = saved(draft(RecipeType.SPICE_RUB).copy(name = "Old AI rub", libraryStatus = LibraryStatus.DISCARDED))
        assertEquals(listOf(rub), repository.observeLibrarySummaries().first().map { it.id })
        assertEquals(listOf(trial, rub, gone), repository.observeRecipeSummaries().first().map { it.id })
    }
}
