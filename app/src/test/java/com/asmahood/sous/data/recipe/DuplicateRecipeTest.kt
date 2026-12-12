package com.asmahood.sous.data.recipe

import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.entity.RecipeSuitsEntity
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.data.tag.OfflineTagRepository
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.testing.SousTestRunner
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** Duplicating a recipe: everything copied, including tags and the photo file; history isn't. */
@RunWith(SousTestRunner::class)
class DuplicateRecipeTest {

    private val dispatcher = StandardTestDispatcher()

    @get:Rule val folder = TemporaryFolder()

    private val created = Instant.parse("2026-12-01T18:00:00Z")
    private val now = Instant.parse("2026-12-02T18:00:00Z")
    private lateinit var db: SousDatabase
    private lateinit var repository: OfflineRecipeRepository
    private lateinit var tags: OfflineTagRepository
    private var garlic = 0L
    private var chicken = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        db = inMemoryDatabase(dispatcher)
        tags = OfflineTagRepository(db)
        val categoryId = db.categoryDao().insertAll(listOf(category())).single()
        garlic = db.ingredientDao().insert(ingredient(categoryId, "Garlic"))
        chicken = db.ingredientDao().insert(ingredient(categoryId, "Chicken thigh"))
    }

    @After
    fun tearDown() = db.close()

    private suspend fun create(photoPath: String? = null): Long {
        val draft = RecipeDraft(
            name = "Roast chicken",
            servings = 4,
            prepMinutes = 15,
            cookMinutes = 60,
            photoPath = photoPath,
            leftoversKeepDays = 2,
            freezesWell = true,
            lines = listOf(
                IngredientLineDraft("1 bulb garlic", garlic, 1.0, "bulb", "halved"),
                IngredientLineDraft("Chicken", chicken, null, null, null, optional = true),
            ),
            steps = listOf("Season", "Roast"),
        )
        val id = (recipeRepository(db, Clock.fixed(created, ZoneOffset.UTC), dispatcher).createRecipe(draft) as SaveRecipeResult.Saved).id
        repository = recipeRepository(db, Clock.fixed(now, ZoneOffset.UTC), dispatcher)
        return id
    }

    @Test
    fun duplicate_copiesTheRecipeAsCopy() = runTest(dispatcher) {
        val id = create()
        val original = db.recipeDao().getById(id)!!
        db.recipeDao().update(original.copy(mainProtein = Protein.CHICKEN))

        val copyId = repository.duplicateRecipe(id)!!

        assertNotEquals(id, copyId)
        assertEquals(
            original.copy(id = copyId, name = "Roast chicken (copy)", mainProtein = Protein.CHICKEN, createdAt = now, updatedAt = now),
            db.recipeDao().getById(copyId),
        )
    }

    @Test
    fun duplicate_copiesLinesStepsAndSuits() = runTest(dispatcher) {
        val id = create()
        db.recipeDao().insertSuits(listOf(RecipeSuitsEntity(id, Protein.FISH)))

        val copyId = repository.duplicateRecipe(id)!!

        val lines = db.recipeDao().getIngredients(id)
        val copied = db.recipeDao().getIngredients(copyId)
        assertEquals(lines.map { it.copy(id = 0, recipeId = copyId) }, copied.map { it.copy(id = 0) })
        assertTrue(copied.none { line -> lines.any { it.id == line.id } })
        assertEquals(listOf("Season", "Roast"), db.recipeDao().getSteps(copyId).map { it.text })
        assertEquals(listOf(RecipeSuitsEntity(copyId, Protein.FISH)), db.recipeDao().getSuits(copyId))
    }

    @Test
    fun duplicate_copiesCuisinesAndTags() = runTest(dispatcher) {
        val id = create()
        val italian = tags.addCuisine("Italian")
        tags.setRecipeCuisines(id, setOf(italian))
        tags.setRecipeTags(id, listOf("Weeknight", "Sunday"))

        val copyId = repository.duplicateRecipe(id)!!

        assertEquals(listOf("Italian"), tags.observeRecipeCuisines(copyId).first().map { it.name })
        assertEquals(listOf("Sunday", "Weeknight"), tags.observeRecipeTags(copyId).first().map { it.name })
        assertEquals(listOf("Sunday", "Weeknight"), tags.observeRecipeTags(id).first().map { it.name })
        assertEquals(2, tags.observeTags().first().size)
    }

    @Test
    fun duplicate_copiesThePhotoFile() = runTest(dispatcher) {
        val photo = folder.newFile("roast.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val id = create(photo.path)

        val copyId = repository.duplicateRecipe(id)!!

        val copyPath = db.recipeDao().getById(copyId)!!.photoPath!!
        assertNotEquals(photo.path, copyPath)
        assertTrue(copyPath.endsWith(".jpg"))
        assertEquals(photo.parentFile, File(copyPath).parentFile)
        assertArrayEquals(byteArrayOf(1, 2, 3), File(copyPath).readBytes())
        assertTrue(photo.exists())
    }

    @Test
    fun duplicate_missingPhotoFile_copyHasNoPhoto() = runTest(dispatcher) {
        val id = create(File(folder.root, "gone.jpg").path)

        val copyId = repository.duplicateRecipe(id)!!

        assertNull(db.recipeDao().getById(copyId)!!.photoPath)
    }

    @Test
    fun duplicate_doesNotCopyHistory() = runTest(dispatcher) {
        val id = create()
        val meals = MealFixtures(db)
        meals.dish(meals.meal(MealStatus.COOKED), id, "Roast chicken", DishRole.MAIN, Rating.UP)

        val copyId = repository.duplicateRecipe(id)!!

        assertEquals(0, meals.count("SELECT COUNT(*) FROM meal_dish WHERE recipe_id = $copyId"))
        assertEquals(1, meals.count("SELECT COUNT(*) FROM meal_dish WHERE recipe_id = $id"))
    }

    @Test
    fun duplicate_unknownId_isNull() = runTest(dispatcher) {
        create()
        assertNull(repository.duplicateRecipe(99))
        assertEquals(1, MealFixtures(db).count("SELECT COUNT(*) FROM recipe"))
    }
}
