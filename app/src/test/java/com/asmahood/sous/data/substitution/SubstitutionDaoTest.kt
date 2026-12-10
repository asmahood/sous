package com.asmahood.sous.data.substitution

import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.tag.count
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The substitution DAO's queries: which rows show for an ingredient, hiding, restoring. */
@RunWith(RobolectricTestRunner::class)
class SubstitutionDaoTest {

    private lateinit var db: SousDatabase
    private lateinit var dao: SubstitutionDao
    private lateinit var data: SubstitutionFixture
    private var buttermilk = 0L
    private var milk = 0L
    private var lemon = 0L
    private var butter = 0L
    private var oil = 0L

    @Before
    fun setUp() = runTest {
        db = inMemoryDatabase()
        dao = db.substitutionDao()
        data = SubstitutionFixture(db)
        buttermilk = data.ingredient("Buttermilk")
        milk = data.ingredient("Milk")
        lemon = data.ingredient("Lemon juice")
        butter = data.ingredient("Butter")
        oil = data.ingredient("Oil")
    }

    @After
    fun tearDown() = db.close()

    private suspend fun shownIds(ingredientId: Long) = dao.observeFor(ingredientId).first().map { it.substitution.id }.distinct()

    @Test
    fun `rows for an ingredient are its own and two-way ones it is the only part of, hidden included`() = runTest {
        val own = data.seeded("buttermilk", buttermilk, milk, lemon)
        val twoWay = data.seeded("butter-oil", butter, oil, twoWay = true)
        val oneWay = data.seeded("oil-butter", oil, butter)
        val hidden = data.seeded("milk-oil", oil, milk, twoWay = true, hidden = true)

        assertEquals(listOf(own), shownIds(buttermilk))
        assertEquals(listOf(twoWay), shownIds(butter))
        assertEquals(listOf(twoWay, oneWay, hidden), shownIds(oil))
        assertEquals(listOf(hidden), shownIds(milk))
        assertEquals(emptyList<Long>(), shownIds(lemon))
    }

    @Test
    fun `a two-way substitution with several parts shows only on its original`() = runTest {
        val id = data.seeded("buttermilk", buttermilk, milk, lemon, twoWay = true)

        assertEquals(listOf(id), shownIds(buttermilk))
        assertEquals(emptyList<Long>(), shownIds(milk))
    }

    @Test
    fun `rows carry the names and each part`() = runTest {
        data.seeded("buttermilk", buttermilk, milk, lemon)

        val rows = dao.observeFor(buttermilk).first()

        assertEquals(listOf("Buttermilk", "Buttermilk"), rows.map { it.originalName })
        assertEquals(listOf("Milk", "Lemon juice"), rows.map { it.partName })
        assertEquals(listOf(milk, lemon), rows.map { it.partIngredientId })
    }

    @Test
    fun `restoring un-hides only seeded ones that show for the ingredient`() = runTest {
        val mine = data.seeded("butter-oil", butter, oil, twoWay = true, hidden = true)
        val reversed = data.seeded("oil-milk", milk, butter, twoWay = true, hidden = true)
        val elsewhere = data.seeded("buttermilk", buttermilk, milk, hidden = true)

        assertEquals(2, dao.restoreHidden(butter))

        assertEquals(false, dao.get(mine)!!.hidden)
        assertEquals(false, dao.get(reversed)!!.hidden)
        assertEquals(true, dao.get(elsewhere)!!.hidden)
    }

    @Test
    fun `deleting a substitution deletes its parts`() = runTest {
        val id = data.seeded("buttermilk", buttermilk, milk, lemon)

        assertEquals(1, dao.delete(id))

        assertEquals(0, db.count("substitution_part"))
        assertTrue(dao.getParts(id).isEmpty())
    }
}
