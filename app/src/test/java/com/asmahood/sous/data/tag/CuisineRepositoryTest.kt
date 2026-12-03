package com.asmahood.sous.data.tag

import com.asmahood.sous.data.catalog.assertThrowsIllegalArgument
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.assertConstraintViolation
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.engine.model.Cuisine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Cuisines: the seeded list plus custom ones, assigning them to recipes, rename, merge and delete. */
@RunWith(RobolectricTestRunner::class)
class CuisineRepositoryTest {

    private lateinit var db: SousDatabase
    private lateinit var repository: OfflineTagRepository
    private var italian = 0L
    private var thai = 0L
    private var pasta = 0L
    private var curry = 0L

    @Before
    fun setUp() = runTest {
        db = inMemoryDatabase()
        repository = OfflineTagRepository(db)
        italian = db.cuisineDao().insert(CuisineEntity(name = "Italian", isSeeded = true))
        thai = db.cuisineDao().insert(CuisineEntity(name = "Thai", isSeeded = true))
        pasta = db.insertRecipe("Pasta")
        curry = db.insertRecipe("Green curry")
    }

    @After
    fun tearDown() = db.close()

    private suspend fun names() = repository.observeCuisines().first().map { it.name }

    private suspend fun cuisinesOf(recipeId: Long) = repository.observeRecipeCuisines(recipeId).first().map { it.name }

    @Test
    fun `lists seeded and custom cuisines by name ignoring case`() = runTest {
        repository.addCuisine("peruvian")
        repository.addCuisine("Basque")

        assertEquals(listOf("Basque", "Italian", "peruvian", "Thai"), names())
        assertEquals(
            mapOf("Basque" to false, "Italian" to true, "peruvian" to false, "Thai" to true),
            repository.observeCuisines().first().associate { it.name to it.isSeeded },
        )
    }

    @Test
    fun `adding a cuisine trims it and makes a custom one`() = runTest {
        val id = repository.addCuisine("  Peruvian   Nikkei ")

        assertEquals(Cuisine(id, "Peruvian Nikkei", isSeeded = false), repository.observeCuisines().first().single { it.id == id })
    }

    @Test
    fun `adding an existing name ignoring case reuses it`() = runTest {
        val peruvian = repository.addCuisine("Peruvian")

        assertEquals(italian, repository.addCuisine("italian"))
        assertEquals(peruvian, repository.addCuisine(" PERUVIAN "))
        assertEquals(3, db.count("cuisine"))
    }

    @Test
    fun `adding a non-ASCII name matches ignoring case`() = runTest {
        val id = repository.addCuisine("Québécois")

        assertEquals(id, repository.addCuisine("QUÉBÉCOIS"))
    }

    @Test
    fun `a blank name is rejected`() = runTest {
        assertThrowsIllegalArgument { repository.addCuisine("   ") }
        val custom = repository.addCuisine("Peruvian")
        assertThrowsIllegalArgument { repository.renameCuisine(custom, " ") }
    }

    @Test
    fun `a recipe can have several cuisines and setting them replaces the old ones`() = runTest {
        val fusion = repository.addCuisine("Fusion")
        repository.setRecipeCuisines(curry, setOf(thai, italian))
        assertEquals(listOf("Italian", "Thai"), cuisinesOf(curry))

        repository.setRecipeCuisines(curry, setOf(thai, fusion))
        assertEquals(listOf("Fusion", "Thai"), cuisinesOf(curry))

        repository.setRecipeCuisines(curry, emptySet())
        assertEquals(emptyList<String>(), cuisinesOf(curry))
    }

    @Test
    fun `setting an unknown cuisine fails and keeps the old ones`() = runTest {
        repository.setRecipeCuisines(curry, setOf(thai))

        assertConstraintViolation { repository.setRecipeCuisines(curry, setOf(italian, 999L)) }

        assertEquals(listOf("Thai"), cuisinesOf(curry))
    }

    @Test
    fun `renaming a custom cuisine shows on every recipe that has it`() = runTest {
        val custom = repository.addCuisine("Szechwan")
        repository.setRecipeCuisines(pasta, setOf(custom))
        repository.setRecipeCuisines(curry, setOf(custom, thai))

        assertEquals(RenameResult.Renamed, repository.renameCuisine(custom, " Sichuan "))

        assertEquals(listOf("Sichuan"), cuisinesOf(pasta))
        assertEquals(listOf("Sichuan", "Thai"), cuisinesOf(curry))
    }

    @Test
    fun `a case-only rename renames in place`() = runTest {
        val custom = repository.addCuisine("basque")

        assertEquals(RenameResult.Renamed, repository.renameCuisine(custom, "Basque"))
        assertEquals(listOf("Basque", "Italian", "Thai"), names())
    }

    @Test
    fun `renaming onto another cuisine's name reports it and changes nothing`() = runTest {
        val custom = repository.addCuisine("Roman")
        repository.setRecipeCuisines(pasta, setOf(custom))

        assertEquals(
            RenameResult.NameTaken(Cuisine(italian, "Italian", isSeeded = true)),
            repository.renameCuisine(custom, "ITALIAN"),
        )
        assertEquals(listOf("Roman"), cuisinesOf(pasta))
        assertEquals(listOf("Italian", "Roman", "Thai"), names())
    }

    @Test
    fun `seeded cuisines can't be renamed or deleted`() = runTest {
        repository.setRecipeCuisines(pasta, setOf(italian))

        assertEquals(RenameResult.Seeded, repository.renameCuisine(italian, "Tuscan"))
        assertEquals(DeleteResult.Seeded, repository.deleteCuisine(italian))
        assertEquals(listOf("Italian"), cuisinesOf(pasta))
    }

    @Test
    fun `missing cuisines report not found`() = runTest {
        assertEquals(RenameResult.NotFound, repository.renameCuisine(999L, "Anything"))
        assertEquals(DeleteResult.NotFound, repository.deleteCuisine(999L))
        assertEquals(MergeResult.NotFound, repository.mergeCuisine(999L, italian))
        assertEquals(MergeResult.NotFound, repository.mergeCuisine(repository.addCuisine("Roman"), 999L))
    }

    @Test
    fun `merging moves every recipe to the target and deletes the custom cuisine`() = runTest {
        val roman = repository.addCuisine("Roman")
        val other = db.insertRecipe("Carbonara")
        repository.setRecipeCuisines(pasta, setOf(roman))
        repository.setRecipeCuisines(other, setOf(roman, italian))
        repository.setRecipeCuisines(curry, setOf(thai))

        assertEquals(MergeResult.Merged, repository.mergeCuisine(roman, italian))

        assertEquals(listOf("Italian"), cuisinesOf(pasta))
        assertEquals(listOf("Italian"), cuisinesOf(other))
        assertEquals(listOf("Thai"), cuisinesOf(curry))
        assertEquals(listOf("Italian", "Thai"), names())
        assertEquals(2, repository.countRecipesWithCuisine(italian))
    }

    @Test
    fun `a seeded cuisine can't be merged away and a cuisine can't merge into itself`() = runTest {
        val roman = repository.addCuisine("Roman")

        assertEquals(MergeResult.Seeded, repository.mergeCuisine(italian, roman))
        assertEquals(listOf("Italian", "Roman", "Thai"), names())
        assertThrowsIllegalArgument { repository.mergeCuisine(roman, roman) }
    }

    @Test
    fun `deleting a custom cuisine removes it from every recipe and keeps the recipes`() = runTest {
        val custom = repository.addCuisine("Fusion")
        repository.setRecipeCuisines(pasta, setOf(custom, italian))
        repository.setRecipeCuisines(curry, setOf(custom))
        assertEquals(2, repository.countRecipesWithCuisine(custom))

        assertEquals(DeleteResult.Deleted, repository.deleteCuisine(custom))

        assertEquals(listOf("Italian"), cuisinesOf(pasta))
        assertEquals(emptyList<String>(), cuisinesOf(curry))
        assertEquals(2, db.count("recipe"))
        assertEquals(0, repository.countRecipesWithCuisine(custom))
    }

    @Test
    fun `deleting a recipe removes its cuisine links but keeps custom cuisines`() = runTest {
        val custom = repository.addCuisine("Fusion")
        repository.setRecipeCuisines(pasta, setOf(custom))

        db.openHelper.writableDatabase.execSQL("DELETE FROM recipe WHERE id = $pasta")

        assertEquals(0, db.count("recipe_cuisine"))
        assertEquals(listOf("Fusion", "Italian", "Thai"), names())
    }
}
