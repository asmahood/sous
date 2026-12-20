package com.asmahood.sous.data.substitution

import com.asmahood.sous.data.catalog.assertThrowsIllegalArgument
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.tag.count
import com.asmahood.sous.engine.model.SubstitutionSource
import com.asmahood.sous.testing.SousTestRunner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Reading, adding, editing, deleting and restoring an ingredient's substitutions. */
@RunWith(SousTestRunner::class)
class SubstitutionRepositoryTest {

    private lateinit var db: SousDatabase
    private lateinit var repository: OfflineSubstitutionRepository
    private lateinit var data: SubstitutionFixture
    private var buttermilk = 0L
    private var milk = 0L
    private var lemon = 0L
    private var butter = 0L
    private var oil = 0L

    @Before
    fun setUp() = runTest {
        db = inMemoryDatabase()
        repository = OfflineSubstitutionRepository(db)
        data = SubstitutionFixture(db)
        buttermilk = data.ingredient("Buttermilk")
        milk = data.ingredient("Milk")
        lemon = data.ingredient("Lemon juice")
        butter = data.ingredient("Butter")
        oil = data.ingredient("Oil")
    }

    @After
    fun tearDown() = db.close()

    private suspend fun shown(ingredientId: Long) = repository.observeFor(ingredientId).first()

    private fun buttermilkDraft(note: String? = "baking only", twoWay: Boolean = false) = SubstitutionDraft(
        original = amount(buttermilk),
        parts = listOf(amount(milk), amount(lemon, 1.0, "tbsp")),
        note = note,
        twoWay = twoWay,
    )

    // observeFor

    @Test
    fun `an ingredient shows the substitutions that replace it, with names, amounts and note`() = runTest {
        val id = repository.create(buttermilkDraft())

        val result = shown(buttermilk)

        assertEquals(0, result.hiddenSeeded)
        val substitution = result.substitutions.single()
        assertEquals(id, substitution.id)
        assertEquals(NamedAmount(buttermilk, "Buttermilk", 1.0, "cup"), substitution.original)
        assertEquals(
            listOf(NamedAmount(milk, "Milk", 1.0, "cup"), NamedAmount(lemon, "Lemon juice", 1.0, "tbsp")),
            substitution.parts,
        )
        assertEquals("baking only", substitution.note)
        assertFalse(substitution.twoWay)
        assertFalse(substitution.reversed)
        assertFalse(substitution.seeded)
        assertEquals(SubstitutionSource.USER, substitution.source)
    }

    @Test
    fun `a two-way substitution shows reversed on its only part`() = runTest {
        val id = repository.create(
            SubstitutionDraft(original = amount(butter, 1.0, "cup"), parts = listOf(amount(oil, 0.75, "cup")), twoWay = true),
        )

        val onOil = shown(oil).substitutions.single()

        assertEquals(id, onOil.id)
        assertTrue(onOil.reversed)
        assertEquals(NamedAmount(oil, "Oil", 0.75, "cup"), onOil.original)
        assertEquals(listOf(NamedAmount(butter, "Butter", 1.0, "cup")), onOil.parts)
        assertFalse(shown(butter).substitutions.single().reversed)
    }

    @Test
    fun `one-way and multi-part two-way substitutions don't show on their parts`() = runTest {
        repository.create(SubstitutionDraft(original = amount(butter), parts = listOf(amount(oil))))
        repository.create(buttermilkDraft(twoWay = true))

        assertTrue(shown(oil).substitutions.isEmpty())
        assertTrue(shown(milk).substitutions.isEmpty())
    }

    @Test
    fun `own substitutions come before reversed ones, each by first part name`() = runTest {
        val reversed = data.seeded("oil-butter", oil, butter, twoWay = true)
        val toOil = repository.create(SubstitutionDraft(original = amount(butter), parts = listOf(amount(oil))))
        val toMilk = repository.create(SubstitutionDraft(original = amount(butter), parts = listOf(amount(milk))))

        assertEquals(listOf(toMilk, toOil, reversed), shown(butter).substitutions.map { it.id })
    }

    @Test
    fun `hidden substitutions are left out and counted when seeded`() = runTest {
        data.seeded("buttermilk", buttermilk, milk, lemon, hidden = true)
        data.seeded("butter-buttermilk", butter, buttermilk, twoWay = true, hidden = true)
        val visible = data.seeded("buttermilk-2", buttermilk, milk)

        val result = shown(buttermilk)

        assertEquals(listOf(visible), result.substitutions.map { it.id })
        assertTrue(result.substitutions.single().seeded)
        assertEquals(2, result.hiddenSeeded)
    }

    @Test
    fun `the list follows creates, edits and deletes`() = runTest {
        val id = repository.create(buttermilkDraft())
        repository.update(id, buttermilkDraft(note = "any recipe"))
        assertEquals("any recipe", shown(buttermilk).substitutions.single().note)

        repository.delete(id)
        assertTrue(shown(buttermilk).substitutions.isEmpty())
    }

    // create

    @Test
    fun `creating stores the parts, trims units and drops a blank note`() = runTest {
        val id = repository.create(
            SubstitutionDraft(
                original = amount(buttermilk, 2.0, " cup "),
                parts = listOf(amount(milk, 2.0, "cup "), amount(lemon, 2.0, " tbsp")),
                note = "   ",
            ),
        )

        val stored = db.substitutionDao().get(id)!!
        assertEquals(SubstitutionSource.USER, stored.source)
        assertNull(stored.seedKey)
        assertNull(stored.note)
        assertFalse(stored.twoWay)
        assertFalse(stored.hidden)
        assertEquals("cup", stored.originalUnit)
        assertEquals(listOf("cup", "tbsp"), db.substitutionDao().getParts(id).map { it.unit })
    }

    @Test
    fun `invalid drafts are rejected and write nothing`() = runTest {
        val invalid = listOf(
            buttermilkDraft().copy(original = amount(buttermilk, 0.0)),
            buttermilkDraft().copy(original = amount(buttermilk, Double.NaN)),
            buttermilkDraft().copy(parts = listOf(amount(milk, -1.0))),
            buttermilkDraft().copy(parts = listOf(amount(milk, Double.POSITIVE_INFINITY))),
            buttermilkDraft().copy(parts = emptyList()),
            buttermilkDraft().copy(parts = listOf(amount(milk), amount(buttermilk))),
            buttermilkDraft().copy(original = amount(buttermilk, 1.0, " ")),
            buttermilkDraft().copy(parts = listOf(amount(milk, 1.0, ""))),
        )
        val id = repository.create(buttermilkDraft())

        invalid.forEach { draft ->
            assertThrowsIllegalArgument { repository.create(draft) }
            assertThrowsIllegalArgument { repository.update(id, draft) }
        }

        assertEquals(1, db.count("substitution"))
        assertEquals(2, db.count("substitution_part"))
        assertEquals("baking only", shown(buttermilk).substitutions.single().note)
    }

    @Test
    fun `problems names each rule the draft breaks`() {
        assertEquals(emptySet<SubstitutionProblem>(), buttermilkDraft().problems())
        assertEquals(
            setOf(
                SubstitutionProblem.ORIGINAL_AMOUNT,
                SubstitutionProblem.PART_AMOUNT,
                SubstitutionProblem.PART_IS_ORIGINAL,
                SubstitutionProblem.BLANK_UNIT,
            ),
            SubstitutionDraft(original = amount(buttermilk, 0.0), parts = listOf(amount(buttermilk, 0.0, ""))).problems(),
        )
        assertEquals(
            setOf(SubstitutionProblem.NO_PARTS),
            SubstitutionDraft(original = amount(buttermilk), parts = emptyList()).problems(),
        )
    }

    // update

    @Test
    fun `updating replaces the original, parts, note and two-way`() = runTest {
        val id = repository.create(buttermilkDraft())

        val result = repository.update(
            id,
            SubstitutionDraft(original = amount(butter, 1.0, "cup"), parts = listOf(amount(oil, 0.75, "cup")), twoWay = true),
        )

        assertEquals(SaveSubstitutionResult.Saved, result)
        assertTrue(shown(buttermilk).substitutions.isEmpty())
        val updated = shown(butter).substitutions.single()
        assertEquals(id, updated.id)
        assertEquals(listOf(NamedAmount(oil, "Oil", 0.75, "cup")), updated.parts)
        assertNull(updated.note)
        assertTrue(updated.twoWay)
        assertEquals(1, db.count("substitution_part"))
    }

    @Test
    fun `editing a seeded substitution makes it the user's and keeps its seed key`() = runTest {
        val id = data.seeded("buttermilk", buttermilk, milk)

        repository.update(id, buttermilkDraft())

        val stored = db.substitutionDao().get(id)!!
        assertEquals(SubstitutionSource.USER, stored.source)
        assertEquals("buttermilk", stored.seedKey)
        assertTrue(shown(buttermilk).substitutions.single().seeded)
    }

    @Test
    fun `updating a missing substitution is not found`() = runTest {
        assertEquals(SaveSubstitutionResult.NotFound, repository.update(99, buttermilkDraft()))
        assertEquals(0, db.count("substitution"))
    }

    // delete, undo and restore

    @Test
    fun `deleting the user's own substitution removes it and its parts`() = runTest {
        val id = repository.create(buttermilkDraft())

        assertTrue(repository.delete(id) is DeleteSubstitutionResult.Deleted)

        assertEquals(0, db.count("substitution"))
        assertEquals(0, db.count("substitution_part"))
        assertEquals(0, shown(buttermilk).hiddenSeeded)
    }

    @Test
    fun `deleting a seeded substitution hides it, edited or not`() = runTest {
        val seeded = data.seeded("buttermilk", buttermilk, milk)
        val edited = data.seeded("buttermilk-2", buttermilk, lemon)
        repository.update(edited, buttermilkDraft())

        assertEquals(DeleteSubstitutionResult.Hidden(seeded), repository.delete(seeded))
        assertEquals(DeleteSubstitutionResult.Hidden(edited), repository.delete(edited))

        assertEquals(2, db.count("substitution"))
        val result = shown(buttermilk)
        assertTrue(result.substitutions.isEmpty())
        assertEquals(2, result.hiddenSeeded)
    }

    @Test
    fun `hiding a two-way substitution hides it from both sides`() = runTest {
        val id = data.seeded("butter-oil", butter, oil, twoWay = true)

        repository.delete(id)

        assertTrue(shown(butter).substitutions.isEmpty())
        assertTrue(shown(oil).substitutions.isEmpty())
        assertEquals(1, shown(oil).hiddenSeeded)
    }

    @Test
    fun `deleting a missing substitution is not found`() = runTest {
        assertEquals(DeleteSubstitutionResult.NotFound, repository.delete(99))
    }

    @Test
    fun `undoing a delete puts the user's substitution back as it was`() = runTest {
        val id = repository.create(buttermilkDraft())
        val before = shown(buttermilk)

        assertTrue(repository.undoDelete(repository.delete(id)))

        assertEquals(before, shown(buttermilk))
    }

    @Test
    fun `undoing a hide shows the seeded substitution again`() = runTest {
        val id = data.seeded("buttermilk", buttermilk, milk)

        assertTrue(repository.undoDelete(repository.delete(id)))

        assertEquals(listOf(id), shown(buttermilk).substitutions.map { it.id })
        assertEquals(0, shown(buttermilk).hiddenSeeded)
    }

    @Test
    fun `undo fails without writing when an ingredient it used is gone`() = runTest {
        val id = repository.create(buttermilkDraft())
        val deleted = repository.delete(id)
        db.ingredientDao().deleteById(lemon)

        assertFalse(repository.undoDelete(deleted))
        assertFalse(repository.undoDelete(DeleteSubstitutionResult.NotFound))

        assertEquals(0, db.count("substitution"))
        assertEquals(0, db.count("substitution_part"))
    }

    @Test
    fun `restoring brings back the ingredient's hidden seeded substitutions only`() = runTest {
        val own = data.seeded("buttermilk", buttermilk, milk, hidden = true)
        val reversed = data.seeded("butter-buttermilk", butter, buttermilk, twoWay = true, hidden = true)
        data.seeded("butter-oil", butter, oil, hidden = true)

        assertEquals(2, repository.restoreHidden(buttermilk))

        assertEquals(listOf(own, reversed), shown(buttermilk).substitutions.map { it.id })
        assertEquals(1, shown(butter).hiddenSeeded)
    }

    // createFromAi (#50 AC3)

    @Test
    fun `a saved AI suggestion shows on the ingredient's screen as AI`() = runTest {
        val id = repository.createFromAi(buttermilkDraft(note = "a little thinner"), oneOff = false)

        val substitution = shown(buttermilk).substitutions.single()
        assertEquals(id, substitution.id)
        assertEquals(SubstitutionSource.AI, substitution.source)
        assertEquals("a little thinner", substitution.note)
        assertFalse(db.substitutionDao().get(id)!!.oneOff)
    }

    @Test
    fun `a one-off is kept as AI but never shows on the ingredient's screen`() = runTest {
        val id = repository.createFromAi(buttermilkDraft(), oneOff = true)

        val row = db.substitutionDao().get(id)!!
        assertTrue(row.oneOff)
        assertEquals(SubstitutionSource.AI, row.source)
        assertFalse(row.hidden)
        assertEquals(2, db.substitutionDao().getParts(id).size)
        assertTrue(shown(buttermilk).substitutions.isEmpty())
        assertTrue(shown(milk).substitutions.isEmpty())
    }

    @Test
    fun `a new one-off clears the unused ones but those kept, and leaves saved ones alone`() = runTest {
        val saved = repository.createFromAi(buttermilkDraft(), oneOff = false)
        val own = repository.create(buttermilkDraft())
        val unused = repository.createFromAi(buttermilkDraft(), oneOff = true)
        val kept = repository.createFromAi(buttermilkDraft(), oneOff = true, keep = setOf(unused))

        repository.createFromAi(buttermilkDraft(), oneOff = true, keep = setOf(kept))

        assertNull(db.substitutionDao().get(unused))
        assertTrue(db.substitutionDao().getParts(unused).isEmpty())
        assertTrue(db.substitutionDao().get(kept)!!.oneOff)
        assertEquals(setOf(saved, own), shown(buttermilk).substitutions.map { it.id }.toSet())
    }

    @Test
    fun `an AI suggestion that can't be saved is refused like the user's own`() = runTest {
        assertThrowsIllegalArgument {
            repository.createFromAi(buttermilkDraft().copy(parts = emptyList()), oneOff = true)
        }
    }
}
