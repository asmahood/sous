package com.asmahood.sous.data.recipe

import com.asmahood.sous.data.catalog.assertThrowsIllegalArgument
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.entity.RecipeSuitsEntity
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousTestRunner
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** Editing a recipe: fields, lines kept by id, steps, and history left alone. */
@RunWith(SousTestRunner::class)
class UpdateRecipeTest {

    private val dispatcher = StandardTestDispatcher()

    @get:Rule val folder = TemporaryFolder()

    private val created = Instant.parse("2026-12-01T18:00:00Z")
    private val now = Instant.parse("2026-12-02T18:00:00Z")
    private val today = LocalDate.of(2026, 12, 2)
    private lateinit var db: SousDatabase
    private lateinit var repository: OfflineRecipeRepository
    private lateinit var meals: MealFixtures
    private var garlic = 0L
    private var chicken = 0L
    private var lemon = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        db = inMemoryDatabase(dispatcher)
        meals = MealFixtures(db)
        val categoryId = db.categoryDao().insertAll(listOf(category())).single()
        garlic = db.ingredientDao().insert(ingredient(categoryId, "Garlic"))
        chicken = db.ingredientDao().insert(ingredient(categoryId, "Chicken thigh"))
        lemon = db.ingredientDao().insert(ingredient(categoryId, "Lemon"))
    }

    @After
    fun tearDown() = db.close()

    private fun repositoryAt(instant: Instant) = recipeRepository(db, Clock.fixed(instant, ZoneOffset.UTC), dispatcher)

    private fun draft() = RecipeDraft(
        name = "Garlic chicken",
        servings = 4,
        prepMinutes = 10,
        cookMinutes = 30,
        lines = listOf(
            IngredientLineDraft("2 cloves garlic", garlic, 2.0, "clove"),
            IngredientLineDraft("4 chicken thighs", chicken, 4.0),
        ),
        steps = listOf("Brown", "Roast"),
    )

    private suspend fun create(draft: RecipeDraft = draft()): Long {
        val id = (repositoryAt(created).createRecipe(draft) as SaveRecipeResult.Saved).id
        repository = repositoryAt(now)
        return id
    }

    @Test
    fun getRecipeDraft_returnsTheSavedRecipeWithLineIds() = runTest(dispatcher) {
        val id = create(draft().copy(leftoversKeepDays = 2, freezesWell = true, photoPath = "p.jpg"))
        val lineIds = db.recipeDao().getIngredients(id).map { it.id }

        val loaded = repository.getRecipeDraft(id)!!

        assertEquals(
            draft().copy(
                type = RecipeType.MAIN,
                leftoversKeepDays = 2,
                freezesWell = true,
                photoPath = "p.jpg",
                lines = draft().lines.zip(lineIds) { line, lineId -> line.copy(id = lineId) },
            ),
            loaded,
        )
    }

    @Test
    fun getRecipeDraft_unknownId_isNull() = runTest(dispatcher) {
        repository = repositoryAt(now)
        assertNull(repository.getRecipeDraft(99))
    }

    @Test
    fun update_savesFieldsAndKeepsWhatTheFormDoesNotEdit() = runTest(dispatcher) {
        val id = create()
        val before = db.recipeDao().getById(id)!!
        db.recipeDao().update(before.copy(mainProtein = Protein.CHICKEN))

        val result = repository.updateRecipe(
            id,
            repository.getRecipeDraft(id)!!.copy(
                name = "  Lemon chicken ",
                servings = 6,
                prepMinutes = null,
                cookMinutes = 45,
                leftoversKeepDays = 4,
                freezesWell = true,
            ),
        )

        assertEquals(SaveRecipeResult.Saved(id), result)
        val after = db.recipeDao().getById(id)!!
        assertEquals(
            before.copy(
                name = "Lemon chicken",
                servings = 6,
                prepMinutes = null,
                cookMinutes = 45,
                leftoversKeepDays = 4,
                freezesWell = true,
                mainProtein = Protein.CHICKEN,
                updatedAt = now,
            ),
            after,
        )
        assertEquals(created, after.createdAt)
    }

    @Test
    fun update_toRub_dropsLeftovers() = runTest(dispatcher) {
        val id = create(draft().copy(leftoversKeepDays = 2, freezesWell = true))

        repository.updateRecipe(id, repository.getRecipeDraft(id)!!.copy(type = RecipeType.SPICE_RUB))

        val after = db.recipeDao().getById(id)!!
        assertEquals(RecipeType.SPICE_RUB, after.type)
        assertNull(after.leftoversKeepDays)
        assertFalse(after.freezesWell)
    }

    @Test
    fun update_invalid_changesNothing() = runTest(dispatcher) {
        val id = create()
        val before = db.recipeDao().getById(id)!!
        val lines = db.recipeDao().getIngredients(id)

        val result = repository.updateRecipe(
            id,
            draft().copy(name = " ", lines = listOf(IngredientLineDraft("salt"))),
        )

        assertEquals(SaveRecipeResult.Invalid(setOf(RecipeField.NAME), listOf(0)), result)
        assertEquals(before, db.recipeDao().getById(id))
        assertEquals(lines, db.recipeDao().getIngredients(id))
    }

    @Test
    fun update_badValues_throw() = runTest(dispatcher) {
        val id = create()
        assertThrowsIllegalArgument { repository.updateRecipe(id, draft().copy(cookMinutes = -1)) }
        assertThrowsIllegalArgument { repository.updateRecipe(id, draft().copy(mainProtein = Protein.VEGETABLES)) }
    }

    @Test
    fun update_unknownId_isNull() = runTest(dispatcher) {
        create()
        assertNull(repository.updateRecipe(99, draft()))
    }

    @Test
    fun update_keepsLineIdsAddsAndDeletes() = runTest(dispatcher) {
        val id = create()
        val (garlicLine, chickenLine) = db.recipeDao().getIngredients(id)
        // A 1.1 substitution on a cooked meal points at the garlic line.
        val mealId = meals.meal(MealStatus.COOKED)
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO meal_substitution (meal_id, recipe_ingredient_id) VALUES (?, ?)",
            arrayOf<Any>(mealId, garlicLine.id),
        )

        repository.updateRecipe(
            id,
            draft().copy(
                lines = listOf(
                    IngredientLineDraft("1 lemon", lemon, 1.0),
                    IngredientLineDraft("3 cloves garlic", garlic, 3.0, "clove", id = garlicLine.id),
                    IngredientLineDraft("", null),
                ),
            ),
        )

        val lines = db.recipeDao().getIngredients(id)
        assertEquals(listOf(lemon, garlic), lines.map { it.ingredientId })
        assertEquals(listOf(0, 1), lines.map { it.position })
        assertEquals(garlicLine.copy(position = 1, originalText = "3 cloves garlic", amount = 3.0), lines[1])
        assertTrue(lines[0].id != chickenLine.id)
        assertEquals(1, meals.count("SELECT COUNT(*) FROM meal_substitution"))
        assertEquals(0, meals.count("SELECT COUNT(*) FROM recipe_ingredient WHERE id = ${chickenLine.id}"))
    }

    @Test
    fun update_lineIdOfAnotherRecipe_addsANewLine() = runTest(dispatcher) {
        val other = create()
        val otherLine = db.recipeDao().getIngredients(other).first()
        val id = create()

        repository.updateRecipe(id, draft().copy(lines = listOf(IngredientLineDraft("garlic", garlic, id = otherLine.id))))

        assertEquals(otherLine, db.recipeDao().getIngredients(other).first())
        val lines = db.recipeDao().getIngredients(id)
        assertEquals(1, lines.size)
        assertTrue(lines.single().id != otherLine.id)
    }

    @Test
    fun update_sameIdTwice_updatesOnceAndAddsTheOther() = runTest(dispatcher) {
        val id = create()
        val first = db.recipeDao().getIngredients(id).first()

        repository.updateRecipe(
            id,
            draft().copy(
                lines = listOf(
                    IngredientLineDraft("garlic", garlic, id = first.id),
                    IngredientLineDraft("more garlic", garlic, id = first.id),
                ),
            ),
        )

        val lines = db.recipeDao().getIngredients(id)
        assertEquals(listOf("garlic", "more garlic"), lines.map { it.originalText })
        assertEquals(first.id, lines[0].id)
    }

    @Test
    fun update_replacesSteps() = runTest(dispatcher) {
        val id = create()

        repository.updateRecipe(id, draft().copy(steps = listOf(" Marinate ", "", "Grill")))

        assertEquals(listOf("Marinate", "Grill"), db.recipeDao().getSteps(id).map { it.text })
        assertEquals(listOf(0, 1), db.recipeDao().getSteps(id).map { it.position })
    }

    @Test
    fun update_savesMainProteinFromTheDraft() = runTest(dispatcher) {
        val id = create(draft().copy(mainProtein = Protein.CHICKEN))

        repository.updateRecipe(id, draft().copy(mainProtein = Protein.PORK))

        assertEquals(Protein.PORK, db.recipeDao().getById(id)!!.mainProtein)
    }

    @Test
    fun update_replacesSuits() = runTest(dispatcher) {
        val rub = draft().copy(type = RecipeType.SPICE_RUB, suits = setOf(Protein.FISH, Protein.CHICKEN))
        val id = create(rub)

        repository.updateRecipe(id, rub.copy(suits = setOf(Protein.VEGETABLES, Protein.CHICKEN)))

        assertEquals(setOf(Protein.VEGETABLES, Protein.CHICKEN), db.recipeDao().getSuits(id).map { it.protein }.toSet())
        assertEquals(setOf(Protein.VEGETABLES, Protein.CHICKEN), repository.getRecipeDraft(id)!!.suits)
    }

    @Test
    fun update_rubToMain_dropsSuitsAndSavesTheMainProtein() = runTest(dispatcher) {
        val id = create(draft().copy(type = RecipeType.MARINADE, suits = setOf(Protein.FISH), mainProtein = Protein.BEEF))
        assertNull(db.recipeDao().getById(id)!!.mainProtein)

        repository.updateRecipe(id, draft().copy(type = RecipeType.MAIN, suits = setOf(Protein.FISH), mainProtein = Protein.BEEF))

        assertTrue(db.recipeDao().getSuits(id).isEmpty())
        assertEquals(Protein.BEEF, db.recipeDao().getById(id)!!.mainProtein)
    }

    @Test
    fun getRecipeDraft_returnsMainProteinAndSuits() = runTest(dispatcher) {
        val main = create(draft().copy(mainProtein = Protein.LEGUMES))
        val rub = create(draft().copy(type = RecipeType.SPICE_RUB, suits = setOf(Protein.LAMB)))

        assertEquals(Protein.LEGUMES, repository.getRecipeDraft(main)!!.mainProtein)
        assertEquals(emptySet<Protein>(), repository.getRecipeDraft(main)!!.suits)
        assertNull(repository.getRecipeDraft(rub)!!.mainProtein)
        assertEquals(setOf(Protein.LAMB), repository.getRecipeDraft(rub)!!.suits)
    }

    @Test
    fun update_historyKeepsItsNameAndRating_plannedMealsShowTheNewName() = runTest(dispatcher) {
        val id = create()
        val cooked = meals.meal(MealStatus.COOKED)
        val cookedDish = meals.dish(cooked, id, "Garlic chicken", DishRole.MAIN, Rating.UP)
        val planned = meals.plannedMeal(id, "Garlic chicken", today.plusDays(2))
        val plannedDish = meals.dishIds(planned).single()

        repository.updateRecipe(id, draft().copy(name = "Lemon chicken"))

        assertEquals(Triple(id, "Garlic chicken", "UP"), meals.dishRow(cookedDish))
        assertEquals(Triple(id, "Lemon chicken", null), meals.dishRow(plannedDish))
    }

    @Test
    fun update_replacedPhoto_deletesTheOldFile() = runTest(dispatcher) {
        val old = folder.newFile("old.jpg")
        val new = folder.newFile("new.jpg")
        val id = create(draft().copy(photoPath = old.path))

        repository.updateRecipe(id, draft().copy(photoPath = new.path))

        assertFalse(old.exists())
        assertTrue(new.exists())
        assertEquals(new.path, db.recipeDao().getById(id)!!.photoPath)
    }

    @Test
    fun update_samePhoto_keepsTheFile() = runTest(dispatcher) {
        val photo = folder.newFile("photo.jpg")
        val id = create(draft().copy(photoPath = photo.path))

        repository.updateRecipe(id, draft().copy(photoPath = photo.path, name = "Renamed"))

        assertTrue(photo.exists())
    }

    @Test
    fun update_invalid_keepsThePhoto() = runTest(dispatcher) {
        val photo = folder.newFile("photo.jpg")
        val id = create(draft().copy(photoPath = photo.path))

        repository.updateRecipe(id, draft().copy(name = ""))

        assertTrue(File(photo.path).exists())
    }
}
