package com.asmahood.sous.data.note

import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.entity.CookNoteEntity
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.data.kitchen.MutableClock
import com.asmahood.sous.data.recipe.IngredientLineDraft
import com.asmahood.sous.data.recipe.MealFixtures
import com.asmahood.sous.data.recipe.OfflineRecipeRepository
import com.asmahood.sous.data.recipe.RecipeDraft
import com.asmahood.sous.data.recipe.SaveRecipeResult
import com.asmahood.sous.data.recipe.recipeRepository
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.RecipeType
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Adding, editing and deleting cook notes over a real database (#247). */
@RunWith(RobolectricTestRunner::class)
class CookNoteRepositoryTest {

    private val start = Instant.parse("2026-12-02T18:00:00Z")
    private val clock = MutableClock(start)
    private lateinit var db: SousDatabase
    private lateinit var recipes: OfflineRecipeRepository
    private lateinit var repository: OfflineCookNoteRepository
    private lateinit var meals: MealFixtures
    private var recipeId = 0L
    private var otherRecipeId = 0L

    @Before
    fun setUp() = runBlocking {
        db = inMemoryDatabase()
        recipes = recipeRepository(db, clock)
        repository = OfflineCookNoteRepository(db, clock)
        meals = MealFixtures(db)
        val categoryId = db.categoryDao().insertAll(listOf(category())).single()
        val salt = db.ingredientDao().insert(ingredient(categoryId, "Salt"))
        recipeId = create("Roast chicken", salt)
        otherRecipeId = create("Rice", salt)
    }

    @After
    fun tearDown() = db.close()

    private suspend fun create(name: String, salt: Long): Long {
        val draft = RecipeDraft(name = name, type = RecipeType.MAIN, servings = 2, lines = listOf(IngredientLineDraft("salt", salt)))
        return (recipes.createRecipe(draft) as SaveRecipeResult.Saved).id
    }

    private suspend fun note(id: Long): CookNoteEntity? = db.cookNoteDao().getById(id)

    private suspend fun add(text: String, mealId: Long? = null): Long =
        (repository.add(recipeId, text, mealId) as NoteResult.Saved).id

    private suspend fun awaitNotes(predicate: (List<String>) -> Boolean): List<String> =
        withTimeout(5.seconds) {
            recipes.observeRecipeExtras(recipeId).first { it != null && predicate(it.notes.map { n -> n.text }) }
        }!!.notes.map { it.text }

    /** A cooked meal with [recipeId] as its main. */
    private fun cookedMeal(recipe: Long = recipeId): Long {
        val mealId = meals.meal(MealStatus.COOKED)
        meals.dish(mealId, recipe, "dish", DishRole.MAIN)
        return mealId
    }

    @Test
    fun `add saves the trimmed text unlinked, created and updated now`() = runBlocking<Unit> {
        val id = add("  More garlic next time.  ")

        val saved = note(id)!!
        assertEquals(recipeId, saved.recipeId)
        assertNull(saved.mealId)
        assertEquals("More garlic next time.", saved.text)
        assertEquals(start, saved.createdAt)
        assertEquals(start, saved.updatedAt)
    }

    @Test
    fun `add with a cook links the note to it`() = runBlocking<Unit> {
        val mealId = cookedMeal()

        val id = add("Rest it longer.", mealId)

        assertEquals(mealId, note(id)!!.mealId)
    }

    @Test
    fun `add with a cook that's gone saves the note unlinked`() = runBlocking<Unit> {
        val id = add("Rest it longer.", mealId = 999)

        val saved = note(id)!!
        assertNull(saved.mealId)
        assertEquals("Rest it longer.", saved.text)
    }

    @Test
    fun `add with a cook of another recipe throws and saves nothing`() = runBlocking<Unit> {
        val mealId = cookedMeal(otherRecipeId)

        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.add(recipeId, "Nope", mealId) } }
        assertTrue(awaitNotes { true }.isEmpty())
    }

    @Test
    fun `add with blank text throws`() {
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.add(recipeId, "   ") } }
    }

    @Test
    fun `add to a recipe that's gone is RecipeNotFound`() = runBlocking<Unit> {
        assertEquals(NoteResult.RecipeNotFound, repository.add(42, "Lost"))
    }

    @Test
    fun `update changes the text and updated-at, keeping the rest and the order`() = runBlocking<Unit> {
        val mealId = cookedMeal()
        val first = add("First", mealId)
        clock.now = start.plus(Duration.ofHours(1))
        add("Second")
        awaitNotes { it == listOf("Second", "First") }
        val later = start.plus(Duration.ofDays(1))
        clock.now = later

        assertEquals(NoteResult.Saved(first), repository.update(first, " First, edited "))

        val edited = note(first)!!
        assertEquals("First, edited", edited.text)
        assertEquals(later, edited.updatedAt)
        assertEquals(start, edited.createdAt)
        assertEquals(mealId, edited.mealId)
        assertEquals(recipeId, edited.recipeId)
        awaitNotes { it == listOf("Second", "First, edited") }
    }

    @Test
    fun `update with the same text changes nothing`() = runBlocking<Unit> {
        val id = add("Same")
        clock.now = start.plus(Duration.ofDays(1))

        assertEquals(NoteResult.Saved(id), repository.update(id, "Same "))

        assertEquals(start, note(id)!!.updatedAt)
    }

    @Test
    fun `update of a note that's gone is NoteNotFound`() = runBlocking<Unit> {
        assertEquals(NoteResult.NoteNotFound, repository.update(42, "Lost"))
    }

    @Test
    fun `update with blank text throws and keeps the note`() = runBlocking<Unit> {
        val id = add("Keep me")

        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.update(id, "") } }
        assertEquals("Keep me", note(id)!!.text)
    }

    @Test
    fun `delete removes the note, and deleting again is ignored`() = runBlocking<Unit> {
        val id = add("Bye")

        repository.delete(id)
        repository.delete(id)

        assertNull(note(id))
    }

    @Test
    fun `the recipe's notes re-emit on add, edit and delete, newest first`() = runBlocking<Unit> {
        assertEquals(emptyList<String>(), awaitNotes { true })

        val first = add("First")
        awaitNotes { it == listOf("First") }
        clock.now = start.plus(Duration.ofHours(1))
        val second = add("Second")
        awaitNotes { it == listOf("Second", "First") }

        repository.update(first, "First, edited")
        awaitNotes { it == listOf("Second", "First, edited") }

        repository.delete(second)
        assertEquals(listOf("First, edited"), awaitNotes { it == listOf("First, edited") })
    }

    @Test
    fun `deleting the cook unlinks its notes and deleting the recipe removes them`() = runBlocking<Unit> {
        val mealId = cookedMeal()
        val id = add("Linked", mealId)

        db.openHelper.writableDatabase.execSQL("DELETE FROM meal WHERE id = $mealId")
        assertNull(note(id)!!.mealId)

        recipes.deleteRecipe(recipeId)
        assertNull(note(id))
    }
}
