package com.asmahood.sous.data.recipe

import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousTestRunner
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Trials unused for 30 days are deleted at app start (#390); ones with history, kept or discarded stay. */
@RunWith(SousTestRunner::class)
class TrialCleanupTest {

    private val dispatcher = StandardTestDispatcher()

    private val now = Instant.parse("2026-12-22T12:00:00Z")
    private val today = LocalDate.of(2026, 12, 22)
    private lateinit var db: SousDatabase
    private lateinit var meals: MealFixtures
    private lateinit var cleanup: TrialCleanup
    private var garlic = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        db = inMemoryDatabase(dispatcher)
        meals = MealFixtures(db)
        val categoryId = db.categoryDao().insertAll(listOf(category())).single()
        garlic = db.ingredientDao().insert(ingredient(categoryId, "Garlic"))
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        cleanup = TrialCleanup(db, recipeRepository(db, clock, dispatcher), clock)
    }

    @After
    fun tearDown() = db.close()

    /** A marinade saved [daysAgo] days ago as [status]. */
    private suspend fun marinade(name: String, daysAgo: Long, status: LibraryStatus = LibraryStatus.TRIAL): Long {
        val repository = recipeRepository(db, Clock.fixed(now.minusSeconds(daysAgo * 86_400), ZoneOffset.UTC), dispatcher)
        val draft = RecipeDraft(
            name = name,
            type = RecipeType.MARINADE,
            servings = 4,
            lines = listOf(IngredientLineDraft("garlic", garlic, 1.0)),
            libraryStatus = status,
        )
        return (repository.createRecipe(draft) as SaveRecipeResult.Saved).id
    }

    @Test
    fun deletesOnlyTrialsWithNothingToKeep() = runTest(dispatcher) {
        val unused = marinade("Unused", daysAgo = 31)
        val recent = marinade("Recent", daysAgo = 10)
        val kept = marinade("Kept", daysAgo = 60, status = LibraryStatus.LIBRARY)
        val discarded = marinade("Discarded", daysAgo = 60, status = LibraryStatus.DISCARDED)
        val cooked = marinade("Cooked", daysAgo = 60)
        meals.meal(MealStatus.COOKED).also { meals.dish(it, cooked, "Cooked", DishRole.SEASONING) }
        val plannedLately = marinade("Planned lately", daysAgo = 60)
        meals.plannedMeal(plannedLately, "Planned lately", today.minusDays(5), role = DishRole.SEASONING)
        val plannedLongAgo = marinade("Planned long ago", daysAgo = 60)
        meals.plannedMeal(plannedLongAgo, "Planned long ago", today.minusDays(40), role = DishRole.SEASONING)

        assertEquals(2, cleanup.run())

        assertNull(db.recipeDao().getById(unused))
        assertNull(db.recipeDao().getById(plannedLongAgo))
        for (id in listOf(recent, kept, discarded, cooked, plannedLately)) assertNotNull(db.recipeDao().getById(id))
        // The old uncooked meal keeps the dish's name.
        assertEquals(1, meals.count("SELECT COUNT(*) FROM meal_dish WHERE recipe_name = 'Planned long ago' AND recipe_id IS NULL"))
        assertEquals(0, cleanup.run())
    }
}
