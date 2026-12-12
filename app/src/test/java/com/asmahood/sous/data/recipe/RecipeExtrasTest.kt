package com.asmahood.sous.data.recipe

import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** A recipe's steps, suits and cook notes, observed for its detail screen. */
@RunWith(SousTestRunner::class)
class RecipeExtrasTest {

    private val dispatcher = StandardTestDispatcher()

    private val now = Instant.parse("2026-12-02T18:00:00Z")
    private lateinit var db: SousDatabase
    private lateinit var repository: OfflineRecipeRepository
    private lateinit var meals: MealFixtures
    private var salt = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        db = inMemoryDatabase(dispatcher)
        repository = recipeRepository(db, Clock.fixed(now, ZoneOffset.UTC), dispatcher)
        meals = MealFixtures(db)
        val categoryId = db.categoryDao().insertAll(listOf(category())).single()
        salt = db.ingredientDao().insert(ingredient(categoryId, "Salt"))
    }

    @After
    fun tearDown() = db.close()

    private suspend fun create(type: RecipeType, steps: List<String> = emptyList(), suits: Set<Protein> = emptySet()): Long {
        val draft = RecipeDraft(
            name = "Rub",
            type = type,
            servings = 2,
            lines = listOf(IngredientLineDraft("salt", salt)),
            steps = steps,
            suits = suits,
        )
        return (repository.createRecipe(draft) as SaveRecipeResult.Saved).id
    }

    private suspend fun awaitExtras(id: Long, predicate: (RecipeExtras?) -> Boolean): RecipeExtras? =
        repository.observeRecipeExtras(id).first(predicate)

    @Test
    fun `steps come in order, with suits and notes newest first`() = runTest(dispatcher) {
        val id = create(RecipeType.SPICE_RUB, steps = listOf("Mix.", "Rub on."), suits = setOf(Protein.PORK, Protein.CHICKEN))
        meals.note(id, "First", createdAt = 1_000)
        meals.note(id, "Second", createdAt = 2_000)

        val extras = awaitExtras(id) { it != null && it.notes.size == 2 }!!

        assertEquals(listOf("Mix.", "Rub on."), extras.steps)
        assertEquals(setOf(Protein.PORK, Protein.CHICKEN), extras.suits)
        assertEquals(listOf("Second", "First"), extras.notes.map { it.text })
        assertEquals(Instant.ofEpochMilli(2_000), extras.notes.first().createdAt)
    }

    @Test
    fun `a recipe with none has empty extras`() = runTest(dispatcher) {
        val id = create(RecipeType.MAIN)

        val extras = awaitExtras(id) { true }!!

        assertTrue(extras.steps.isEmpty())
        assertTrue(extras.suits.isEmpty())
        assertTrue(extras.notes.isEmpty())
    }

    @Test
    fun `re-emits when the recipe changes, and emits null once it's deleted`() = runTest(dispatcher) {
        val id = create(RecipeType.MAIN, steps = listOf("Cook."))
        awaitExtras(id) { it?.steps == listOf("Cook.") }

        val draft = checkNotNull(repository.getRecipeDraft(id)).copy(steps = listOf("Cook.", "Serve."))
        repository.updateRecipe(id, draft)
        awaitExtras(id) { it?.steps == listOf("Cook.", "Serve.") }

        meals.note(id, "Good", createdAt = 1_000)
        awaitExtras(id) { it?.notes?.map { n -> n.text } == listOf("Good") }

        repository.deleteRecipe(id)
        assertNull(awaitExtras(id) { it == null })
    }

    @Test
    fun `a recipe that doesn't exist emits null`() = runTest(dispatcher) {
        assertNull(awaitExtras(42) { true })
    }
}
