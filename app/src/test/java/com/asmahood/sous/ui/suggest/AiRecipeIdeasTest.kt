package com.asmahood.sous.ui.suggest

import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.FakeAiProvider
import com.asmahood.sous.ai.InventoryLine
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import com.asmahood.sous.ui.recipes.DraftLine
import com.asmahood.sous.ui.recipes.DraftLineStatus
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Asking AI for new recipe ideas (#49 AC3-AC5): the request carries the constraints, the unreserved
 * stock with use-soon items flagged and the recipes to avoid; each idea's readiness is the Matcher's.
 */
@RunWith(SousTestRunner::class)
class AiRecipeIdeasTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(testDispatcher = dispatcher)
    private val provider = FakeAiProvider(name = "Gemini", tasks = setOf(AiTask.RECIPES))
    private val subject = AiRecipeIdeas(AiRouter(FakeSettingsRepository(Settings()), setOf(provider)), FakeCatalogRepository(), f.repository)

    private val ask = IdeaAsk(RecipeType.MAIN, cuisine = "Mexican", maxMinutes = 30, portions = 2, mustUse = listOf("Salsa"))

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        // Salsa is due tomorrow: use soon. The chicken stew planned today, for the household's 4
        // portions, reserves 600 g of the 900 g chicken and 200 ml of the 300 ml salsa.
        f.batch(f.inventory.salsa, 300.0, useBy = f.today.plusDays(1))
        f.batch(f.inventory.chicken, 300.0, useBy = f.today.plusDays(10))
        f.level(f.inventory.oil, Level.LOW)
        f.meal(f.chickenStew, MealStatus.PLANNED, f.today)
        f.awaitState { state -> state.snapshot.batchesOf(f.inventory.oil).isNotEmpty() && state.simulation.reservations.isNotEmpty() }
    }

    @After
    fun tearDown() = f.close()

    private fun draft(name: String, vararg lines: String, portions: Int? = null) =
        AiRecipeDraft(name = name, description = "Nice.", type = RecipeType.SIDE, minutes = 25, portions = portions, ingredientLines = lines.toList(), steps = listOf("Cook."))

    private fun AiResult<List<RecipeIdea>>.value(): List<RecipeIdea> = (this as AiResult.Success).value

    @Test
    fun `the request carries the constraints, the unreserved stock use-soon first, and the mains and sides to avoid`() = runTest(dispatcher) {
        subject.suggest(ask)

        assertEquals(
            listOf(
                RecipeIdeasRequest(
                    type = RecipeType.MAIN,
                    cuisine = "Mexican",
                    maxMinutes = 30,
                    portions = 2,
                    mustUse = listOf("Salsa"),
                    inventory = listOf(
                        InventoryLine("Salsa", 100.0, "ml", useSoon = true),
                        InventoryLine("Chicken thigh", 300.0, "g"),
                        InventoryLine("Garlic", 1.0, "bulb"),
                        InventoryLine("Olive oil"),
                        InventoryLine("Salt"),
                    ),
                    // Not the Cajun rub: a rub isn't a main or side.
                    avoidNames = listOf("Big feast", "Chicken stew", "Garlic bread", "Garlic chicken"),
                ),
            ),
            provider.requests,
        )
    }

    @Test
    fun `an ingredient the plan has wholly reserved is left out`() = runTest(dispatcher) {
        f.meal(f.garlicChicken, MealStatus.PLANNED, f.today.plusDays(1))
        f.awaitState { it.simulation.availableNow(f.inventory.chicken).amount == 0.0 }

        subject.suggest(ask)

        val request = provider.requests.single() as RecipeIdeasRequest
        assertEquals(listOf("Salsa", "Garlic", "Olive oil", "Salt"), request.inventory.map { it.name })
    }

    @Test
    fun `bucket, line status and what's missing come from the Matcher, lines outside the catalog included`() = runTest(dispatcher) {
        provider.recipes = AiResult.Success(
            listOf(
                draft("Salt chicken", "200 g chicken thigh", "salt"),
                draft("Salsa chicken", "200 g chicken thigh", "1 bulb garlic", "300 ml salsa", "1 tsp sumac"),
                draft("Shopping list", "1 tsp sumac", "1 lime", "2 tortillas", "1 avocado"),
            ),
        )

        val ideas = subject.suggest(ask).value()

        assertEquals(listOf(Bucket.READY, Bucket.ALMOST, Bucket.NEEDS_SHOPPING), ideas.map { it.bucket })
        assertEquals(
            listOf(
                DraftLine("200 g chicken thigh", DraftLineStatus.InStock),
                DraftLine("1 bulb garlic", DraftLineStatus.InStock),
                // 100 ml unreserved of 300 ml.
                DraftLine("300 ml salsa", DraftLineStatus.Short),
                DraftLine("1 tsp sumac", DraftLineStatus.NotInCatalog),
            ),
            ideas[1].lines,
        )
        assertEquals(listOf("Salsa", "sumac"), ideas[1].missing)
        assertEquals(emptyList<String>(), ideas[0].missing)
        assertEquals(4, ideas[2].missing.size)
    }

    @Test
    fun `ideas named like a saved recipe, an earlier idea or nothing are dropped, at most 3 kept, typed as asked`() = runTest(dispatcher) {
        provider.recipes = AiResult.Success(
            listOf(
                draft("Garlic bread ", "1 bulb garlic"),
                draft(" ", "1 bulb garlic"),
                draft("Salt chicken", "200 g chicken thigh", portions = 4),
                draft("salt chicken", "200 g chicken thigh"),
                draft("Two", "salt"),
                draft("Three", "salt"),
                draft("Four", "salt"),
            ),
        )

        val ideas = subject.suggest(ask).value()

        assertEquals(listOf("Salt chicken", "Two", "Three"), ideas.map { it.draft.name })
        assertEquals(listOf(RecipeType.MAIN), ideas.map { it.draft.type }.distinct())
        // AI's own portions when it gave them, else those asked.
        assertEquals(listOf(4, 2, 2), ideas.map { it.draft.portions })
    }

    @Test
    fun `a failure or unavailability is passed on`() = runTest(dispatcher) {
        provider.recipes = AiResult.Failed(AiFailure.BadOutput)
        assertEquals(AiResult.Failed(AiFailure.BadOutput), subject.suggest(ask))

        provider.availability.value = AiAvailability.NeedsConsent
        assertEquals(AiResult.Unavailable(AiAvailability.NeedsConsent), subject.suggest(ask))
    }

    @Test
    fun `a snack ask sends a snack, avoids saved snacks and desserts, and types its ideas as snacks with the Matcher's bucket (#371)`() = runTest(dispatcher) {
        f.recipe("Protein shake", RecipeType.SNACK)
        f.recipe("Brownies", RecipeType.DESSERT)
        f.awaitState { state -> state.snapshot.recipes.any { it.name == "Brownies" } }
        provider.recipes = AiResult.Success(listOf(draft("Salsa dip", "300 ml salsa", portions = 1)))

        val ideas = subject.suggest(ask.copy(type = RecipeType.SNACK, cuisine = null)).value()

        val request = provider.requests.single() as RecipeIdeasRequest
        assertEquals(RecipeType.SNACK, request.type)
        assertEquals(listOf("Big feast", "Brownies", "Chicken stew", "Garlic bread", "Garlic chicken", "Protein shake"), request.avoidNames)
        val idea = ideas.single()
        assertEquals(RecipeType.SNACK, idea.draft.type)
        // 100 ml unreserved of 300 ml.
        assertEquals(Bucket.ALMOST, idea.bucket)
    }

    @Test
    fun `ideas can be asked for as a main, side, snack or dessert, never a seasoning (#371)`() {
        IdeaAsk.TYPES.forEach { IdeaAsk(it, null, null, 2, emptyList()) }
        assertEquals(listOf(RecipeType.MAIN, RecipeType.SIDE, RecipeType.SNACK, RecipeType.DESSERT), IdeaAsk.TYPES)
        assertThrows(IllegalArgumentException::class.java) { IdeaAsk(RecipeType.SPICE_RUB, null, null, 2, emptyList()) }
    }
}
