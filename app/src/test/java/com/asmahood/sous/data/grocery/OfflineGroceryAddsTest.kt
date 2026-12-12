package com.asmahood.sous.data.grocery

import com.asmahood.sous.data.db.entity.GroceryManualItemEntity
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousTestRunner
import java.time.Duration
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Adding to the grocery list from recipes and items (#33 AC2-AC3, #26 AC4) over a real database. */
@RunWith(SousTestRunner::class)
class OfflineGroceryAddsTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(testDispatcher = dispatcher)
    private val dao = f.db.groceryDao()
    private val adds = OfflineGroceryAdds(f.db, f.clock)
    private val i get() = f.inventory

    @Before
    fun setUp() = runTest(dispatcher) { f.seed() }

    @After
    fun tearDown() = f.close()

    private suspend fun rows(): List<GroceryManualItemEntity> = dao.loadOverlays().manualItems

    @Test
    fun `a recipe's needs go on the list as manual items for it, named by the note`() = runTest(dispatcher) {
        val add = adds.addForRecipe(
            f.garlicChicken,
            "  Garlic chicken ",
            listOf(GroceryNeed(i.chicken, 200.0, "g"), GroceryNeed(i.salt, null, null)),
        )

        assertEquals(2, add.inserted.size)
        assertTrue(add.replaced.isEmpty())
        assertEquals(2, add.count)
        val rows = rows()
        assertEquals(listOf(i.chicken, i.salt), rows.map { it.ingredientId })
        assertEquals(listOf(200.0, null), rows.map { it.amount })
        assertEquals(listOf("g", null), rows.map { it.unit })
        assertTrue(rows.all { it.note == "Garlic chicken" && it.recipeId == f.garlicChicken && it.text == null })
    }

    @Test
    fun `adding for the same recipe again replaces its item instead of adding another`() = runTest(dispatcher) {
        adds.addForRecipe(f.garlicChicken, "Garlic chicken", listOf(GroceryNeed(i.chicken, 200.0, "g")))
        val first = rows().single()
        // The user wrote their own note meanwhile; it stays.
        dao.updateManualItem(first.copy(note = "the good ones"))
        f.clock.now = f.clock.now.plus(Duration.ofMinutes(5))

        val again = adds.addForRecipe(
            f.garlicChicken,
            "Garlic chicken",
            listOf(GroceryNeed(i.chicken, 1.0, "kg"), GroceryNeed(i.garlic, 2.0, "clove")),
        )

        assertEquals(1, again.inserted.size)
        assertEquals(listOf(first.copy(note = "the good ones")), again.replaced)
        val rows = rows()
        assertEquals(2, rows.size)
        val chicken = rows.single { it.ingredientId == i.chicken }
        assertEquals(first.id, chicken.id)
        assertEquals(1.0, chicken.amount)
        assertEquals("kg", chicken.unit)
        assertEquals("the good ones", chicken.note)
        assertEquals(first.createdAt, chicken.createdAt)
    }

    @Test
    fun `another recipe, or a plain add, gets its own item`() = runTest(dispatcher) {
        adds.addForRecipe(f.garlicChicken, "Garlic chicken", listOf(GroceryNeed(i.chicken, 200.0, "g")))
        adds.addForRecipe(f.chickenStew, "Chicken stew", listOf(GroceryNeed(i.chicken, 300.0, "g")))
        adds.addIngredient(i.chicken)

        assertEquals(listOf(f.garlicChicken, f.chickenStew, null), rows().map { it.recipeId })
    }

    @Test
    fun `a plain add of an ingredient already on the list on its own changes nothing`() = runTest(dispatcher) {
        // An item for a recipe doesn't count: the plain add still goes on.
        adds.addForRecipe(f.garlicChicken, "Garlic chicken", listOf(GroceryNeed(i.chicken, 200.0, "g")))
        val first = adds.addIngredient(i.chicken)
        assertEquals(1, first.inserted.size)
        assertTrue(first.changedAnything)

        val second = adds.addIngredient(i.chicken)

        assertFalse(second.changedAnything)
        assertEquals(1, second.alreadyOnList)
        assertEquals(2, rows().size)
        val plain = rows().single { it.recipeId == null }
        assertNull(plain.amount)
        assertNull(plain.note)
    }

    @Test
    fun `undo removes what was added and puts back what was replaced`() = runTest(dispatcher) {
        adds.addForRecipe(f.garlicChicken, "Garlic chicken", listOf(GroceryNeed(i.chicken, 200.0, "g")))
        val before = rows().single()
        val add = adds.addForRecipe(
            f.garlicChicken,
            "Garlic chicken",
            listOf(GroceryNeed(i.chicken, 1.0, "kg"), GroceryNeed(i.garlic, 2.0, "clove")),
        )

        adds.undo(add)

        assertEquals(listOf(before), rows())
    }

    @Test
    fun `undo leaves items the user removed since removed`() = runTest(dispatcher) {
        adds.addForRecipe(f.garlicChicken, "Garlic chicken", listOf(GroceryNeed(i.chicken, 200.0, "g")))
        val add = adds.addForRecipe(f.garlicChicken, "Garlic chicken", listOf(GroceryNeed(i.chicken, 300.0, "g")))
        dao.deleteManualItem(rows().single().id)

        adds.undo(add)

        assertTrue(rows().isEmpty())
    }

    @Test
    fun `undo of an add that changed nothing does nothing`() = runTest(dispatcher) {
        val recipe = f.recipe("Toast", RecipeType.SIDE)
        val nothing = adds.addForRecipe(recipe, "Toast", emptyList())
        assertFalse(nothing.changedAnything)

        adds.undo(nothing)

        assertTrue(rows().isEmpty())
    }

    @Test
    fun `a need's amount must be above zero`() {
        assertThrows(IllegalArgumentException::class.java) { GroceryNeed(i.chicken, 0.0, "g") }
        assertThrows(IllegalArgumentException::class.java) { GroceryNeed(i.chicken, Double.NaN, "g") }
    }
}
