package com.asmahood.sous.data.recipe

import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.data.tag.OfflineTagRepository
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.testing.SousTestRunner
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** Deleting a recipe: upcoming plans lose it, history and pairing ratings keep its name. */
@RunWith(SousTestRunner::class)
class DeleteRecipeTest {

    private val dispatcher = StandardTestDispatcher()

    @get:Rule val folder = TemporaryFolder()

    private val today = LocalDate.of(2026, 12, 2)
    private lateinit var db: SousDatabase
    private lateinit var repository: OfflineRecipeRepository
    private lateinit var meals: MealFixtures
    private var garlic = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        db = inMemoryDatabase(dispatcher)
        // 23:30 UTC still counts as the 2nd.
        repository = recipeRepository(db, Clock.fixed(Instant.parse("2026-12-02T23:30:00Z"), ZoneOffset.UTC), dispatcher)
        meals = MealFixtures(db)
        val categoryId = db.categoryDao().insertAll(listOf(category())).single()
        garlic = db.ingredientDao().insert(ingredient(categoryId, "Garlic"))
    }

    @After
    fun tearDown() = db.close()

    private suspend fun create(name: String, type: RecipeType = RecipeType.MAIN, photoPath: String? = null): Long {
        val draft = RecipeDraft(
            name = name,
            type = type,
            servings = 4,
            photoPath = photoPath,
            lines = listOf(IngredientLineDraft("garlic", garlic, 1.0)),
            steps = listOf("Cook"),
        )
        return (repository.createRecipe(draft) as SaveRecipeResult.Saved).id
    }

    @Test
    fun delete_removesTheRecipeAndItsParts() = runTest(dispatcher) {
        val id = create("Roast chicken")

        assertEquals(DeleteRecipeResult.Deleted(emptyList()), repository.deleteRecipe(id))

        assertNull(db.recipeDao().getById(id))
        assertTrue(db.recipeDao().getIngredients(id).isEmpty())
        assertTrue(db.recipeDao().getSteps(id).isEmpty())
        assertTrue(repository.observeRecipeSummaries().first().isEmpty())
    }

    @Test
    fun delete_unknownId_isNotFound() = runTest(dispatcher) {
        assertEquals(DeleteRecipeResult.NotFound, repository.deleteRecipe(99))
    }

    @Test
    fun delete_upcomingMealItIsTheMainOf_removesTheMealAndItsLeftoversDays() = runTest(dispatcher) {
        val id = create("Roast chicken")
        val side = create("Greens", RecipeType.SIDE)
        val mealId = meals.plannedMeal(id, "Roast chicken", today)
        meals.dish(mealId, side, "Greens", DishRole.SIDE)
        meals.slot(mealId, today.plusDays(1), SlotKind.LEFTOVERS, MealType.LUNCH)
        val other = meals.plannedMeal(side, "Greens", today.plusDays(3))

        val result = repository.deleteRecipe(id)

        assertEquals(DeleteRecipeResult.Deleted(listOf(today, today.plusDays(1))), result)
        assertFalse(meals.exists("meal", mealId))
        assertEquals(listOf(today.plusDays(3)), meals.slotDays())
        assertTrue(meals.exists("meal", other))
    }

    @Test
    fun delete_sideOrSeasoning_removesOnlyTheDish() = runTest(dispatcher) {
        val main = create("Steak")
        val side = create("Chips", RecipeType.SIDE)
        val rub = create("Pepper rub", RecipeType.SPICE_RUB)
        val withSide = meals.plannedMeal(main, "Steak", today.plusDays(1))
        val sideDish = meals.dish(withSide, side, "Chips", DishRole.SIDE)
        meals.slot(withSide, today.plusDays(2), SlotKind.LEFTOVERS)
        val withRub = meals.plannedMeal(main, "Steak", today.plusDays(4))
        val rubDish = meals.dish(withRub, rub, "Pepper rub", DishRole.SEASONING)

        assertEquals(
            DeleteRecipeResult.Deleted(listOf(today.plusDays(1), today.plusDays(2))),
            repository.deleteRecipe(side),
        )
        assertEquals(DeleteRecipeResult.Deleted(listOf(today.plusDays(4))), repository.deleteRecipe(rub))

        assertTrue(meals.exists("meal", withSide))
        assertTrue(meals.exists("meal", withRub))
        assertFalse(meals.exists("meal_dish", sideDish))
        assertFalse(meals.exists("meal_dish", rubDish))
        assertEquals(1, meals.dishIds(withSide).size)
        assertEquals(listOf(today.plusDays(1), today.plusDays(2), today.plusDays(4)), meals.slotDays())
    }

    @Test
    fun delete_mealLeftWithNoDishes_isRemoved() = runTest(dispatcher) {
        val side = create("Chips", RecipeType.SIDE)
        val mealId = meals.plannedMeal(side, "Chips", today, DishRole.SIDE)

        assertEquals(DeleteRecipeResult.Deleted(listOf(today)), repository.deleteRecipe(side))

        assertFalse(meals.exists("meal", mealId))
        assertTrue(meals.slotDays().isEmpty())
    }

    @Test
    fun delete_historyAndPairingRatingsKeepTheName() = runTest(dispatcher) {
        val main = create("Steak")
        val rub = create("Pepper rub", RecipeType.SPICE_RUB)
        val cooked = meals.meal(MealStatus.COOKED)
        meals.slot(cooked, today.minusDays(3))
        val mainDish = meals.dish(cooked, main, "Steak", DishRole.MAIN, Rating.UP)
        val rubDish = meals.dish(cooked, rub, "Pepper rub", DishRole.SEASONING, Rating.DOWN)

        assertEquals(DeleteRecipeResult.Deleted(emptyList()), repository.deleteRecipe(rub))
        assertEquals(DeleteRecipeResult.Deleted(emptyList()), repository.deleteRecipe(main))

        assertEquals(Triple(null, "Steak", "UP"), meals.dishRow(mainDish))
        assertEquals(Triple(null, "Pepper rub", "DOWN"), meals.dishRow(rubDish))
        assertTrue(repository.observeRecipeSummaries().first().isEmpty())
    }

    @Test
    fun delete_pastPlannedMeal_isLeftWithTheName() = runTest(dispatcher) {
        val id = create("Roast chicken")
        val past = meals.plannedMeal(id, "Roast chicken", today.minusDays(1))
        // Leftovers today of a meal planned yesterday: still not upcoming.
        meals.slot(past, today, SlotKind.LEFTOVERS, MealType.LUNCH)
        val dish = meals.dishIds(past).single()

        assertEquals(DeleteRecipeResult.Deleted(emptyList()), repository.deleteRecipe(id))

        assertTrue(meals.exists("meal", past))
        assertEquals(Triple(null, "Roast chicken", null), meals.dishRow(dish))
    }

    @Test
    fun delete_cookedMealOnAnUpcomingDay_isHistory() = runTest(dispatcher) {
        val id = create("Roast chicken")
        val cooked = meals.meal(MealStatus.COOKED)
        meals.slot(cooked, today)
        val dish = meals.dish(cooked, id, "Roast chicken", DishRole.MAIN)

        assertEquals(DeleteRecipeResult.Deleted(emptyList()), repository.deleteRecipe(id))

        assertEquals(Triple(null, "Roast chicken", null), meals.dishRow(dish))
    }

    @Test
    fun upcomingPlannedDays_matchesWhatDeleteReturns() = runTest(dispatcher) {
        val id = create("Roast chicken")
        val side = create("Greens", RecipeType.SIDE)
        val first = meals.plannedMeal(id, "Roast chicken", today.plusDays(5))
        meals.slot(first, today.plusDays(6), SlotKind.LEFTOVERS)
        val second = meals.plannedMeal(side, "Greens", today.plusDays(1))
        meals.dish(second, id, "Roast chicken", DishRole.SIDE)
        meals.plannedMeal(id, "Roast chicken", today.minusDays(2))

        val days = repository.upcomingPlannedDays(id)

        assertEquals(listOf(today.plusDays(1), today.plusDays(5), today.plusDays(6)), days)
        assertEquals(DeleteRecipeResult.Deleted(days), repository.deleteRecipe(id))
    }

    @Test
    fun delete_removesTagsNothingElseUses() = runTest(dispatcher) {
        val tags = OfflineTagRepository(db)
        val id = create("Roast chicken")
        val other = create("Steak")
        tags.setRecipeTags(id, listOf("Sunday", "Weeknight"))
        tags.setRecipeTags(other, listOf("Weeknight"))

        repository.deleteRecipe(id)

        assertEquals(listOf("Weeknight"), tags.observeTags().first().map { it.name })
    }

    @Test
    fun delete_deletesThePhotoFile() = runTest(dispatcher) {
        val photo = folder.newFile("roast.jpg")
        val id = create("Roast chicken", photoPath = photo.path)

        repository.deleteRecipe(id)

        assertFalse(File(photo.path).exists())
    }
}
