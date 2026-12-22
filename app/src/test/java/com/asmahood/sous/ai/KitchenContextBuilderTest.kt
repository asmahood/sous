package com.asmahood.sous.ai

import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.RecipeCuisine
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.tags.FakeTagRepository
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The chat's kitchen context (#354): stock use-soon first, recipes with cuisine and readiness, seasonings apart. */
@RunWith(SousTestRunner::class)
class KitchenContextBuilderTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(testDispatcher = dispatcher)

    private val cuisines = listOf(Cuisine(1, "Italian"), Cuisine(2, "Cajun"), Cuisine(3, "american"))

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        f.batch(f.inventory.salsa, 300.0, useBy = f.today.plusDays(1))
        f.awaitState { state -> state.snapshot.batchesOf(f.inventory.salsa).isNotEmpty() }
    }

    @After
    fun tearDown() = f.close()

    @Test
    fun `the context lists the stock use-soon first, recipes with cuisine and missing count, and seasonings apart`() = runTest(dispatcher) {
        f.recipe("Honey glaze", RecipeType.GLAZE)
        val now = f.awaitState { state -> state.snapshot.recipes.any { it.name == "Honey glaze" } }
        val state = now.copy(
            snapshot = now.snapshot.copy(
                recipeCuisines = listOf(
                    RecipeCuisine(f.garlicChicken, 2),
                    RecipeCuisine(f.garlicChicken, 1),
                    RecipeCuisine(f.garlicBread, 1),
                    RecipeCuisine(f.cajunRub, 2),
                    RecipeCuisine(f.bigFeast, 99),
                ),
            ),
        )

        val context = KitchenContextBuilder.of(state, cuisines)

        assertEquals(KitchenInventory.lines(state), context.inStock)
        assertEquals("Salsa", context.inStock.first().name)
        assertEquals(true, context.inStock.first().useSoon)
        assertEquals(
            listOf(
                KitchenRecipe("Big feast", RecipeType.MAIN, null, state.matches.getValue(f.bigFeast).missingCount),
                KitchenRecipe("Chicken stew", RecipeType.MAIN, null, state.matches.getValue(f.chickenStew).missingCount),
                KitchenRecipe("Garlic bread", RecipeType.SIDE, "Italian", 0),
                KitchenRecipe("Garlic chicken", RecipeType.MAIN, "Cajun", 0),
            ),
            context.recipes,
        )
        // Glazes and dressings too (#367).
        assertEquals(listOf(KitchenRecipe("Cajun rub", RecipeType.SPICE_RUB), KitchenRecipe("Honey glaze", RecipeType.GLAZE)), context.seasonings)
        assertEquals(listOf("american", "Cajun", "Italian"), context.cuisines)
    }

    @Test
    fun `snacks and desserts are in the recipes with the Matcher's missing count (#371)`() = runTest(dispatcher) {
        val shake = f.recipe("Protein shake", RecipeType.SNACK)
        val brownies = f.recipe("Brownies", RecipeType.DESSERT)
        val state = f.awaitState { now -> now.snapshot.recipes.any { it.id == brownies } && now.matches.containsKey(brownies) }

        val recipes = KitchenContextBuilder.of(state, cuisines).recipes

        assertTrue(KitchenRecipe("Brownies", RecipeType.DESSERT, null, state.matches.getValue(brownies).missingCount) in recipes)
        assertTrue(KitchenRecipe("Protein shake", RecipeType.SNACK, null, state.matches.getValue(shake).missingCount) in recipes)
    }

    @Test
    fun `build reads the kitchen now`() = runTest(dispatcher) {
        val tags = FakeTagRepository().apply { this.cuisines.tryEmit(this@KitchenContextBuilderTest.cuisines) }
        val builder = KitchenContextBuilder(f.repository, tags)

        val context = builder.build()

        assertEquals(4, context.recipes.size)
        assertEquals(listOf("american", "Cajun", "Italian"), context.cuisines)
    }
}
