package com.asmahood.sous.data.recipe

import android.database.sqlite.SQLiteException
import com.asmahood.sous.data.catalog.assertThrowsIllegalArgument
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.data.recipe.RecipeField.INGREDIENTS
import com.asmahood.sous.data.recipe.RecipeField.NAME
import com.asmahood.sous.data.recipe.RecipeField.SERVINGS
import com.asmahood.sous.data.recipe.RecipeField.TYPE
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeSource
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Saving a new recipe: every field, validation, leftovers defaults and the single transaction. */
@RunWith(SousTestRunner::class)
class CreateRecipeTest {

    private val dispatcher = StandardTestDispatcher()

    private val now = Instant.parse("2026-12-02T18:00:00Z")
    private lateinit var db: SousDatabase
    private lateinit var repository: OfflineRecipeRepository
    private var garlic = 0L
    private var chicken = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        db = inMemoryDatabase(dispatcher)
        repository = recipeRepository(db, Clock.fixed(now, ZoneOffset.UTC), dispatcher)
        val categoryId = db.categoryDao().insertAll(listOf(category())).single()
        garlic = db.ingredientDao().insert(ingredient(categoryId, "Garlic"))
        chicken = db.ingredientDao().insert(ingredient(categoryId, "Chicken thigh"))
    }

    @After
    fun tearDown() = db.close()

    private fun garlicLine() = IngredientLineDraft("2 cloves garlic, minced", garlic, 2.0, "clove", "minced")

    private fun draft(type: RecipeType? = RecipeType.MAIN) = RecipeDraft(
        name = "Garlic chicken",
        type = type,
        servings = 4,
        lines = listOf(garlicLine()),
    )

    private suspend fun saved(draft: RecipeDraft): Long = (repository.createRecipe(draft) as SaveRecipeResult.Saved).id

    private suspend fun invalid(draft: RecipeDraft): SaveRecipeResult.Invalid =
        repository.createRecipe(draft) as SaveRecipeResult.Invalid

    private fun count(table: String): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }

    private fun assertNothingSaved() {
        assertEquals(0, count("recipe"))
        assertEquals(0, count("recipe_ingredient"))
        assertEquals(0, count("recipe_step"))
    }

    // --- Saving ---

    @Test
    fun `a full recipe is saved with every field, its lines and its steps in order`() = runTest(dispatcher) {
        val id = saved(
            RecipeDraft(
                name = "  Garlic chicken  ",
                type = RecipeType.MAIN,
                servings = 4,
                prepMinutes = 15,
                cookMinutes = 40,
                photoPath = "photos/garlic-chicken.jpg",
                leftoversKeepDays = 2,
                freezesWell = true,
                lines = listOf(
                    IngredientLineDraft("4 chicken thighs", chicken, 4.0, null),
                    garlicLine(),
                ),
                steps = listOf("Brown the chicken.", "Add the garlic.", "Roast 30 minutes."),
            ),
        )

        val recipe = db.recipeDao().getById(id)!!
        assertEquals("Garlic chicken", recipe.name)
        assertEquals(RecipeType.MAIN, recipe.type)
        assertEquals(4, recipe.servings)
        assertEquals(15, recipe.prepMinutes)
        assertEquals(40, recipe.cookMinutes)
        assertEquals("photos/garlic-chicken.jpg", recipe.photoPath)
        assertEquals(2, recipe.leftoversKeepDays)
        assertTrue(recipe.freezesWell)
        assertEquals(RecipeSource.MANUAL, recipe.source)
        assertEquals(Seasoning.NONE, recipe.seasoning)
        assertNull(recipe.mainProtein)
        assertEquals(now, recipe.createdAt)
        assertEquals(now, recipe.updatedAt)

        val lines = db.recipeDao().getIngredients(id)
        assertEquals(listOf(0, 1), lines.map { it.position })
        assertEquals(listOf(chicken, garlic), lines.map { it.ingredientId })
        assertEquals(listOf("4 chicken thighs", "2 cloves garlic, minced"), lines.map { it.originalText })
        assertEquals(listOf(4.0, 2.0), lines.map { it.amount })
        assertEquals(listOf(null, "clove"), lines.map { it.unit })
        assertEquals(listOf(null, "minced"), lines.map { it.prepNote })

        val steps = db.recipeDao().getSteps(id)
        assertEquals(listOf(0, 1, 2), steps.map { it.position })
        assertEquals(listOf("Brown the chicken.", "Add the garlic.", "Roast 30 minutes."), steps.map { it.text })
    }

    @Test
    fun `a to-taste line is saved without amount or unit, keeping its prep note and optional flag`() = runTest(dispatcher) {
        val id = saved(
            draft().copy(
                lines = listOf(garlicLine(), IngredientLineDraft("salt, to taste", garlic, prepNote = " flaky ", optional = true)),
            ),
        )

        val line = db.recipeDao().getIngredients(id)[1]
        assertNull(line.amount)
        assertNull(line.unit)
        assertEquals("flaky", line.prepNote)
        assertTrue(line.optional)
        assertEquals("salt, to taste", line.originalText)
    }

    @Test
    fun `blank units and prep notes are stored as null`() = runTest(dispatcher) {
        val id = saved(draft().copy(lines = listOf(IngredientLineDraft("2 garlic", garlic, 2.0, "  ", "  "))))

        val line = db.recipeDao().getIngredients(id).single()
        assertNull(line.unit)
        assertNull(line.prepNote)
    }

    @Test
    fun `steps are optional`() = runTest(dispatcher) {
        val id = saved(draft(RecipeType.SPICE_RUB).copy(steps = emptyList()))

        assertTrue(db.recipeDao().getSteps(id).isEmpty())
    }

    @Test
    fun `blank steps and empty ingredient rows are skipped and positions stay contiguous`() = runTest(dispatcher) {
        val id = saved(
            draft().copy(
                lines = listOf(IngredientLineDraft(" "), garlicLine(), IngredientLineDraft(""), garlicLine()),
                steps = listOf("", "Mix.", "   ", " Rest. "),
            ),
        )

        assertEquals(listOf(0, 1), db.recipeDao().getIngredients(id).map { it.position })
        val steps = db.recipeDao().getSteps(id)
        assertEquals(listOf(0, 1), steps.map { it.position })
        assertEquals(listOf("Mix.", "Rest."), steps.map { it.text })
    }

    // --- Main protein and suits ---

    @Test
    fun `a main or side saves its main protein and no suits`() = runTest(dispatcher) {
        val main = saved(draft().copy(mainProtein = Protein.CHICKEN, suits = setOf(Protein.FISH)))
        val side = saved(draft(RecipeType.SIDE).copy(mainProtein = Protein.NONE))

        assertEquals(Protein.CHICKEN, db.recipeDao().getById(main)!!.mainProtein)
        assertEquals(Protein.NONE, db.recipeDao().getById(side)!!.mainProtein)
        assertEquals(0, count("recipe_suits"))
    }

    @Test
    fun `a rub or marinade saves its suits and no main protein`() = runTest(dispatcher) {
        val rub = saved(draft(RecipeType.SPICE_RUB).copy(mainProtein = Protein.BEEF, suits = setOf(Protein.BEEF, Protein.VEGETABLES)))
        val marinade = saved(draft(RecipeType.MARINADE))

        assertNull(db.recipeDao().getById(rub)!!.mainProtein)
        assertEquals(setOf(Protein.BEEF, Protein.VEGETABLES), db.recipeDao().getSuits(rub).map { it.protein }.toSet())
        assertTrue(db.recipeDao().getSuits(marinade).isEmpty())
    }

    // --- Source ---

    @Test
    fun `an imported recipe saves its source and normalised source URL`() = runTest(dispatcher) {
        val id = saved(
            draft().copy(source = RecipeSource.URL, sourceUrl = "  http://Example.com/dal/?utm_source=share&id=4#step-3 "),
        )

        val recipe = db.recipeDao().getById(id)!!
        assertEquals(RecipeSource.URL, recipe.source)
        assertEquals("https://example.com/dal?id=4", recipe.sourceUrl)
        val draft = repository.getRecipeDraft(id)!!
        assertEquals(RecipeSource.URL, draft.source)
        assertEquals("https://example.com/dal?id=4", draft.sourceUrl)
    }

    @Test
    fun `a recipe entered by hand is manual with no source URL`() = runTest(dispatcher) {
        val id = saved(draft())

        val recipe = db.recipeDao().getById(id)!!
        assertEquals(RecipeSource.MANUAL, recipe.source)
        assertNull(recipe.sourceUrl)
        val draft = repository.getRecipeDraft(id)!!
        assertEquals(RecipeSource.MANUAL, draft.source)
        assertNull(draft.sourceUrl)
    }

    @Test
    fun `a blank source URL is stored as null`() = runTest(dispatcher) {
        val id = saved(draft().copy(source = RecipeSource.URL, sourceUrl = "  "))

        assertNull(db.recipeDao().getById(id)!!.sourceUrl)
    }

    // --- Validation ---

    @Test
    fun `a blank name is named as missing`() = runTest(dispatcher) {
        assertEquals(setOf(NAME), invalid(draft().copy(name = "   ")).missing)
        assertNothingSaved()
    }

    @Test
    fun `a missing type is named as missing`() = runTest(dispatcher) {
        assertEquals(setOf(TYPE), invalid(draft(type = null)).missing)
        assertNothingSaved()
    }

    @Test
    fun `missing or zero servings are named as missing`() = runTest(dispatcher) {
        assertEquals(setOf(SERVINGS), invalid(draft().copy(servings = null)).missing)
        assertEquals(setOf(SERVINGS), invalid(draft().copy(servings = 0)).missing)
        assertNothingSaved()
    }

    @Test
    fun `no ingredient lines, or only empty rows, are named as missing`() = runTest(dispatcher) {
        assertEquals(setOf(INGREDIENTS), invalid(draft().copy(lines = emptyList())).missing)
        assertEquals(setOf(INGREDIENTS), invalid(draft().copy(lines = listOf(IngredientLineDraft("  ")))).missing)
        assertNothingSaved()
    }

    @Test
    fun `every missing field is named at once`() = runTest(dispatcher) {
        val result = invalid(RecipeDraft(name = "", type = null, servings = null))

        assertEquals(setOf(NAME, TYPE, SERVINGS, INGREDIENTS), result.missing)
        assertTrue(result.unlinkedLines.isEmpty())
        assertNothingSaved()
    }

    @Test
    fun `lines with text but no linked ingredient are reported by their row index`() = runTest(dispatcher) {
        val result = invalid(
            draft().copy(
                lines = listOf(
                    IngredientLineDraft("1 shallot"),
                    garlicLine(),
                    IngredientLineDraft(""),
                    IngredientLineDraft("pinch of sumac"),
                ),
            ),
        )

        assertTrue(result.missing.isEmpty())
        assertEquals(listOf(0, 3), result.unlinkedLines)
        assertNothingSaved()
    }

    @Test
    fun `unlinked lines are reported along with missing fields`() = runTest(dispatcher) {
        val result = invalid(draft().copy(name = "", lines = listOf(IngredientLineDraft("1 shallot"))))

        assertEquals(setOf(NAME), result.missing)
        assertEquals(listOf(0), result.unlinkedLines)
    }

    @Test
    fun `values the form never sends are refused as programming errors`() = runTest(dispatcher) {
        assertThrowsIllegalArgument { repository.createRecipe(draft().copy(prepMinutes = -1)) }
        assertThrowsIllegalArgument { repository.createRecipe(draft().copy(cookMinutes = -1)) }
        assertThrowsIllegalArgument { repository.createRecipe(draft().copy(leftoversKeepDays = 0)) }
        assertThrowsIllegalArgument {
            repository.createRecipe(draft().copy(lines = listOf(IngredientLineDraft("0 garlic", garlic, 0.0))))
        }
        assertThrowsIllegalArgument {
            repository.createRecipe(draft().copy(lines = listOf(IngredientLineDraft("garlic", garlic, null, "clove"))))
        }
        assertThrowsIllegalArgument { repository.createRecipe(draft().copy(mainProtein = Protein.VEGETABLES)) }
        assertThrowsIllegalArgument {
            repository.createRecipe(draft(RecipeType.MARINADE).copy(suits = setOf(Protein.NONE)))
        }
        assertNothingSaved()
        assertEquals(0, count("recipe_suits"))
    }

    // --- Defaults ---

    @Test
    fun `a new draft is a Main`() {
        assertEquals(RecipeType.MAIN, RecipeDraft().type)
    }

    @Test
    fun `mains and sides keep leftovers for the Health Canada default unless set`() = runTest(dispatcher) {
        for (type in listOf(RecipeType.MAIN, RecipeType.SIDE)) {
            val defaulted = db.recipeDao().getById(saved(draft(type)))!!
            assertEquals(RecipeDefaults.LEFTOVERS_KEEP_DAYS, defaulted.leftoversKeepDays)
            assertEquals(3, defaulted.leftoversKeepDays)

            val set = db.recipeDao().getById(saved(draft(type).copy(leftoversKeepDays = 5, freezesWell = true)))!!
            assertEquals(5, set.leftoversKeepDays)
            assertTrue(set.freezesWell)
        }
    }

    @Test
    fun `rubs and marinades have no leftovers and don't freeze well`() = runTest(dispatcher) {
        for (type in listOf(RecipeType.SPICE_RUB, RecipeType.MARINADE)) {
            val recipe = db.recipeDao().getById(saved(draft(type).copy(leftoversKeepDays = 4, freezesWell = true)))!!
            assertNull(recipe.leftoversKeepDays)
            assertFalse(recipe.freezesWell)
        }
    }

    @Test
    fun `the default leftovers days by type`() {
        assertEquals(3, RecipeDefaults.leftoversKeepDays(RecipeType.MAIN))
        assertEquals(3, RecipeDefaults.leftoversKeepDays(RecipeType.SIDE))
        assertNull(RecipeDefaults.leftoversKeepDays(RecipeType.SPICE_RUB))
        assertNull(RecipeDefaults.leftoversKeepDays(RecipeType.MARINADE))
        assertEquals(RecipeDefaults.SNACK_KEEP_DAYS, RecipeDefaults.leftoversKeepDays(RecipeType.SNACK))
        assertEquals(RecipeDefaults.DESSERT_KEEP_DAYS, RecipeDefaults.leftoversKeepDays(RecipeType.DESSERT))
    }

    @Test
    fun `a snack or dessert keeps its servings for its type's default unless set, with no protein, suits or seasoning (#368)`() =
        runTest(dispatcher) {
            for ((type, days) in listOf(RecipeType.SNACK to RecipeDefaults.SNACK_KEEP_DAYS, RecipeType.DESSERT to RecipeDefaults.DESSERT_KEEP_DAYS)) {
                val id = saved(
                    draft(type).copy(
                        mainProtein = Protein.CHICKEN,
                        suits = setOf(Protein.BEEF),
                        seasoning = Seasoning.RUBBED,
                        freezesWell = true,
                    ),
                )
                val recipe = db.recipeDao().getById(id)!!
                assertEquals(type, recipe.type)
                assertEquals(days, recipe.leftoversKeepDays)
                assertTrue(recipe.freezesWell)
                assertNull(recipe.mainProtein)
                assertEquals(Seasoning.NONE, recipe.seasoning)
                assertTrue(db.recipeDao().getSuits(id).isEmpty())
                assertEquals(1, db.recipeDao().getById(saved(draft(type).copy(leftoversKeepDays = 1)))!!.leftoversKeepDays)
            }
        }

    // --- Stale links and blank text ---

    @Test
    fun `lines linked to an ingredient that no longer exists are reported as unlinked`() = runTest(dispatcher) {
        val shallot = db.ingredientDao().insert(ingredient(db.categoryDao().insertAll(listOf(category("Alliums", 2))).single(), "Shallot"))
        db.openHelper.writableDatabase.execSQL("DELETE FROM ingredient WHERE id = $shallot")

        val result = invalid(
            draft().copy(lines = listOf(garlicLine(), IngredientLineDraft("1 shallot", shallot, 1.0)), steps = listOf("Mix.")),
        )

        assertTrue(result.missing.isEmpty())
        assertEquals(listOf(1), result.unlinkedLines)
        assertNothingSaved()
    }

    @Test
    fun `a linked line with blank text is saved with the ingredient's name`() = runTest(dispatcher) {
        val id = saved(draft().copy(lines = listOf(IngredientLineDraft("  ", garlic, 2.0))))

        assertEquals("Garlic", db.recipeDao().getIngredients(id).single().originalText)
    }

    // --- Transaction ---

    @Test
    fun `a save that fails after the recipe and lines are written leaves nothing behind`() = runTest(dispatcher) {
        // Steps are written last; make their insert fail.
        db.openHelper.writableDatabase.execSQL(
            "CREATE TEMP TRIGGER fail_step BEFORE INSERT ON recipe_step BEGIN SELECT RAISE(ABORT, 'step write failed'); END",
        )

        try {
            repository.createRecipe(draft().copy(steps = listOf("Mix.")))
            fail("expected the step insert to fail")
        } catch (expected: SQLiteException) {
            // The trigger aborted the save.
        }

        assertNothingSaved()
    }
}
