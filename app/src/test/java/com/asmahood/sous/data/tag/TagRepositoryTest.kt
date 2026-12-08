package com.asmahood.sous.data.tag

import com.asmahood.sous.data.catalog.assertThrowsIllegalArgument
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.assertConstraintViolation
import com.asmahood.sous.data.db.entity.TagEntity
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.engine.model.Tag
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Free-form tags: assigning them by name, autocomplete, rename, merge and delete. */
@RunWith(RobolectricTestRunner::class)
class TagRepositoryTest {

    private lateinit var db: SousDatabase
    private lateinit var repository: OfflineTagRepository
    private var pasta = 0L
    private var curry = 0L
    private var salad = 0L

    @Before
    fun setUp() = runTest {
        db = inMemoryDatabase()
        repository = OfflineTagRepository(db)
        pasta = db.insertRecipe("Pasta")
        curry = db.insertRecipe("Green curry")
        salad = db.insertRecipe("Salad")
    }

    @After
    fun tearDown() = db.close()

    private suspend fun tags() = repository.observeTags().first().map { it.name }

    private suspend fun tagsOf(recipeId: Long) = repository.observeRecipeTags(recipeId).first().map { it.name }

    private suspend fun suggest(query: String, limit: Int = 10) = repository.suggestTags(query, limit).first().map { it.name }

    private suspend fun tagId(name: String) = repository.observeTags().first().single { it.name == name }.id

    @Test
    fun `setting tags creates them, tidied, once each, keeping the first spelling`() = runTest {
        repository.setRecipeTags(pasta, listOf("  week   night ", "Quick", "", "  ", "quick", "QUICK"))

        assertEquals(listOf("Quick", "week night"), tagsOf(pasta))
        assertEquals(2, db.count("tag"))
    }

    @Test
    fun `setting tags reuses existing ones ignoring case`() = runTest {
        repository.setRecipeTags(pasta, listOf("Weeknight"))
        val id = tagId("Weeknight")

        repository.setRecipeTags(curry, listOf("WEEKNIGHT", "Spicy"))

        assertEquals(listOf("Spicy", "Weeknight"), tagsOf(curry))
        assertEquals(id, repository.observeRecipeTags(curry).first().single { it.name == "Weeknight" }.id)
        assertEquals(2, db.count("tag"))
    }

    @Test
    fun `setting tags replaces the old ones and deletes tags no recipe uses`() = runTest {
        repository.setRecipeTags(pasta, listOf("Weeknight", "Kids"))
        repository.setRecipeTags(curry, listOf("Weeknight"))

        repository.setRecipeTags(pasta, listOf("Date night"))

        assertEquals(listOf("Date night"), tagsOf(pasta))
        assertEquals(listOf("Date night", "Weeknight"), tags())
        assertEquals(2, db.count("tag"))

        repository.setRecipeTags(pasta, emptyList())
        assertEquals(emptyList<String>(), tagsOf(pasta))
        assertEquals(listOf("Weeknight"), tags())
    }

    @Test
    fun `setting tags on an unknown recipe fails and changes nothing`() = runTest {
        repository.setRecipeTags(pasta, listOf("Weeknight"))

        assertConstraintViolation { repository.setRecipeTags(999L, listOf("Spicy")) }

        assertEquals(listOf("Weeknight"), tags())
        assertEquals(1, db.count("tag"))
    }

    @Test
    fun `the tag list only has tags in use`() = runTest {
        repository.setRecipeTags(pasta, listOf("Weeknight"))
        db.tagDao().insert(TagEntity(name = "Orphan"))

        assertEquals(listOf("Weeknight"), tags())
        assertEquals(emptyList<String>(), suggest("orph"))
    }

    @Test
    fun `suggestions match anywhere ignoring case, prefix matches first, then most used`() = runTest {
        repository.setRecipeTags(pasta, listOf("Weeknight", "Date night", "Nightshade-free"))
        repository.setRecipeTags(curry, listOf("Weeknight", "Date night"))
        repository.setRecipeTags(salad, listOf("Weeknight", "Summer"))

        assertEquals(listOf("Nightshade-free", "Weeknight", "Date night"), suggest("NIGHT"))
        assertEquals(listOf("Summer"), suggest("  sum "))
        assertEquals(emptyList<String>(), suggest("brunch"))
    }

    @Test
    fun `a blank query suggests the most used tags, up to the limit`() = runTest {
        repository.setRecipeTags(pasta, listOf("Weeknight", "Date night", "Kids"))
        repository.setRecipeTags(curry, listOf("Weeknight", "Date night"))
        repository.setRecipeTags(salad, listOf("Weeknight"))

        assertEquals(listOf("Weeknight", "Date night", "Kids"), suggest(""))
        assertEquals(listOf("Weeknight", "Date night"), suggest(" ", limit = 2))
    }

    @Test
    fun `suggestions ignore case for non-ASCII names too`() = runTest {
        repository.setRecipeTags(pasta, listOf("Québécois", "Crème brûlée"))
        repository.setRecipeTags(curry, listOf("Weeknight"))

        assertEquals(listOf("Québécois"), suggest("QUÉ"))
        assertEquals(listOf("Crème brûlée"), suggest("BRÛL"))
    }

    @Test
    fun `wildcards in the query match literally`() = runTest {
        repository.setRecipeTags(pasta, listOf("100% rye", "1000 cal", "low_fat", "lowfat", "back\\slash"))

        assertEquals(listOf("100% rye"), suggest("100%"))
        assertEquals(listOf("low_fat"), suggest("w_f"))
        assertEquals(listOf("back\\slash"), suggest("k\\s"))
    }

    @Test
    fun `renaming a tag shows on every recipe that has it`() = runTest {
        repository.setRecipeTags(pasta, listOf("Weeknite"))
        repository.setRecipeTags(curry, listOf("Weeknite", "Spicy"))

        assertEquals(RenameResult.Renamed, repository.renameTag(tagId("Weeknite"), " Weeknight "))

        assertEquals(listOf("Weeknight"), tagsOf(pasta))
        assertEquals(listOf("Spicy", "Weeknight"), tagsOf(curry))
    }

    @Test
    fun `a case-only rename renames in place`() = runTest {
        repository.setRecipeTags(pasta, listOf("bbq"))

        assertEquals(RenameResult.Renamed, repository.renameTag(tagId("bbq"), "BBQ"))
        assertEquals(listOf("BBQ"), tags())
    }

    @Test
    fun `renaming onto a tag in use reports it and changes nothing`() = runTest {
        repository.setRecipeTags(pasta, listOf("veggie"))
        repository.setRecipeTags(curry, listOf("Vegetarian"))
        val vegetarian = tagId("Vegetarian")

        assertEquals(
            RenameResult.NameTaken(Tag(vegetarian, "Vegetarian")),
            repository.renameTag(tagId("veggie"), "vegetarian"),
        )
        assertEquals(listOf("Vegetarian", "veggie"), tags())
        assertEquals(listOf("veggie"), tagsOf(pasta))
    }

    @Test
    fun `renaming onto a tag no recipe uses takes its name`() = runTest {
        repository.setRecipeTags(pasta, listOf("veggie"))
        db.tagDao().insert(TagEntity(name = "Vegetarian"))

        assertEquals(RenameResult.Renamed, repository.renameTag(tagId("veggie"), "vegetarian"))
        assertEquals(listOf("vegetarian"), tagsOf(pasta))
        assertEquals(1, db.count("tag"))
    }

    @Test
    fun `a blank rename is rejected`() = runTest {
        repository.setRecipeTags(pasta, listOf("Weeknight"))

        assertThrowsIllegalArgument { repository.renameTag(tagId("Weeknight"), "  ") }
    }

    @Test
    fun `merging moves every recipe to the target and deletes the old tag`() = runTest {
        repository.setRecipeTags(pasta, listOf("veggie"))
        repository.setRecipeTags(curry, listOf("veggie", "Vegetarian"))
        repository.setRecipeTags(salad, listOf("Vegetarian", "Summer"))
        val vegetarian = tagId("Vegetarian")

        assertEquals(MergeResult.Merged, repository.mergeTag(tagId("veggie"), vegetarian))

        assertEquals(listOf("Vegetarian"), tagsOf(pasta))
        assertEquals(listOf("Vegetarian"), tagsOf(curry))
        assertEquals(listOf("Summer", "Vegetarian"), tagsOf(salad))
        assertEquals(listOf("Summer", "Vegetarian"), tags())
        assertEquals(3, repository.countRecipesWithTag(vegetarian))
    }

    @Test
    fun `a tag can't merge into itself`() = runTest {
        repository.setRecipeTags(pasta, listOf("Weeknight"))

        assertThrowsIllegalArgument { repository.mergeTag(tagId("Weeknight"), tagId("Weeknight")) }
    }

    @Test
    fun `deleting a tag removes it from every recipe and keeps the recipes`() = runTest {
        repository.setRecipeTags(pasta, listOf("Kids", "Weeknight"))
        repository.setRecipeTags(curry, listOf("Kids"))
        val kids = tagId("Kids")
        assertEquals(2, repository.countRecipesWithTag(kids))

        assertEquals(DeleteResult.Deleted, repository.deleteTag(kids))

        assertEquals(listOf("Weeknight"), tagsOf(pasta))
        assertEquals(emptyList<String>(), tagsOf(curry))
        assertEquals(3, db.count("recipe"))
    }

    @Test
    fun `missing tags report not found`() = runTest {
        repository.setRecipeTags(pasta, listOf("Weeknight"))
        val weeknight = tagId("Weeknight")

        assertEquals(RenameResult.NotFound, repository.renameTag(999L, "Anything"))
        assertEquals(DeleteResult.NotFound, repository.deleteTag(999L))
        assertEquals(MergeResult.NotFound, repository.mergeTag(999L, weeknight))
        assertEquals(MergeResult.NotFound, repository.mergeTag(weeknight, 999L))
        assertEquals(listOf("Weeknight"), tags())
    }

    @Test
    fun `recipe tag ids follow the links`() = runTest {
        assertEquals(emptyMap<Long, Set<Long>>(), repository.observeRecipeTagIds().first())

        repository.setRecipeTags(pasta, listOf("Weeknight", "Quick"))
        repository.setRecipeTags(curry, listOf("Weeknight"))
        val weeknight = tagId("Weeknight")
        val quick = tagId("Quick")

        assertEquals(
            mapOf(pasta to setOf(weeknight, quick), curry to setOf(weeknight)),
            repository.observeRecipeTagIds().first(),
        )
    }
}
