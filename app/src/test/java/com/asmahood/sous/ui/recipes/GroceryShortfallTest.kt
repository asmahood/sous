package com.asmahood.sous.ui.recipes

import com.asmahood.sous.data.grocery.GroceryNeed
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.kitchen.KitchenFixture.Line
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousTestRunner
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What Add missing to list asks for (#33 AC2), from real matches. The fixture has 600 g of chicken,
 * one garlic bulb and salt at Full; nothing else. Room and the kitchen repository run on one test
 * scheduler, so waits suspend on virtual time (docs/TESTING.md rule 5).
 */
@RunWith(SousTestRunner::class)
class GroceryShortfallTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(testDispatcher = dispatcher)
    private val i get() = f.inventory

    @Before
    fun setUp() = runTest(dispatcher) { f.seed() }

    @After
    fun tearDown() = f.close()

    private suspend fun match(vararg lines: Line, portions: Int = 2): RecipeMatch {
        val recipeId = f.recipe("Test", RecipeType.MAIN, servings = 2)
        f.lines(recipeId, *lines)
        return f.repository.observeMatch(recipeId, portions).filterNotNull().first()
    }

    @Test
    fun `short lines ask for the rest, missing ones for all of it, staples and to-taste for no amount`() = runTest(dispatcher) {
        val match = match(
            // 500 g is in stock; the second line has 100 g left of the 300 g it needs.
            Line(i.chicken, 500.0, "g"),
            Line(i.chicken, 300.0, "g"),
            Line(i.salsa, 100.0, "ml"),
            // In stock: not asked for.
            Line(i.garlic, 3.0, "clove"),
            // A staple that's Out, and a missing "to taste" line.
            Line(i.oil, null),
            Line(i.cannedTomatoes, null),
            // A staple that's there.
            Line(i.salt, null),
        )

        assertEquals(
            listOf(
                GroceryNeed(i.chicken, 200.0, "g"),
                GroceryNeed(i.salsa, 100.0, "ml"),
                GroceryNeed(i.oil, null, null),
                GroceryNeed(i.cannedTomatoes, null, null),
            ),
            GroceryShortfall.of(match),
        )
    }

    @Test
    fun `amounts follow the portions matched at`() = runTest(dispatcher) {
        val match = match(Line(i.chicken, 500.0, "g"), Line(i.chicken, 300.0, "g"), Line(i.salsa, 100.0, "ml"), portions = 4)

        // 1.6 kg needed, 600 g there.
        assertEquals(
            listOf(GroceryNeed(i.chicken, 1000.0, "g"), GroceryNeed(i.salsa, 200.0, "ml")),
            GroceryShortfall.of(match),
        )
    }

    @Test
    fun `a slightly short line isn't asked for`() = runTest(dispatcher) {
        f.batch(i.salsa, 90.0, useBy = f.today.plusDays(30))

        assertEquals(emptyList<GroceryNeed>(), GroceryShortfall.of(match(Line(i.salsa, 100.0, "ml"))))
    }

    @Test
    fun `a missing line in a unit that doesn't convert asks in that unit, adding up only in the same one`() = runTest(dispatcher) {
        assertEquals(
            listOf(GroceryNeed(i.cannedTomatoes, 3.0, "jar")),
            GroceryShortfall.of(match(Line(i.cannedTomatoes, 2.0, "jar"), Line(i.cannedTomatoes, 1.0, "jars"))),
        )
        assertEquals(
            listOf(GroceryNeed(i.cannedTomatoes, null, null)),
            GroceryShortfall.of(match(Line(i.cannedTomatoes, 2.0, "jar"), Line(i.cannedTomatoes, 1.0, "box"))),
        )
    }

    @Test
    fun `a line on its own asks for all of it, whatever's in stock`() = runTest(dispatcher) {
        val match = match(Line(i.chicken, 500.0, "g"), Line(i.garlic, 3.0, "clove"), Line(i.salt, null), Line(i.cannedTomatoes, null))

        assertEquals(GroceryNeed(i.chicken, 500.0, "g"), GroceryShortfall.ofLine(match.lines[0]))
        assertEquals(i.garlic, GroceryShortfall.ofLine(match.lines[1]).ingredientId)
        assertEquals(0.3, GroceryShortfall.ofLine(match.lines[1]).amount!!, 1e-9)
        assertEquals("each", GroceryShortfall.ofLine(match.lines[1]).unit)
        assertEquals(GroceryNeed(i.salt, null, null), GroceryShortfall.ofLine(match.lines[2]))
        assertEquals(GroceryNeed(i.cannedTomatoes, null, null), GroceryShortfall.ofLine(match.lines[3]))
    }
}
