package com.asmahood.sous.ui.recipes

import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.FakeAiProvider
import com.asmahood.sous.ai.RubRequest
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Asking AI for rubs and marinades (#51 AC2, AC3): the request carries the base, the spices and
 * staples in stock and the rubs and marinades to avoid; each idea's stock status is the Matcher's.
 */
@RunWith(SousTestRunner::class)
class AiRubsTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(testDispatcher = dispatcher)
    private val provider = FakeAiProvider(name = "Gemini Nano")
    private val subject = AiRubs(AiRouter(FakeSettingsRepository(Settings()), setOf(provider)), FakeCatalogRepository(), f.repository)

    private val ask = RubAsk(SeasoningKind.RUB, Protein.CHICKEN, baseCuisine = "Mexican", chosenCuisine = "Korean", portions = 4)

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        val chicken = f.db.ingredientDao().getById(f.inventory.chicken)!!
        f.db.ingredientDao().update(chicken.copy(protein = Protein.CHICKEN))
        f.recipe("Lemon marinade", RecipeType.MARINADE)
        f.batch(f.inventory.salsa, 200.0, useBy = f.today.plusDays(5))
        f.level(f.inventory.oil, Level.LOW)
        f.awaitState { state -> state.snapshot.recipes.any { it.name == "Lemon marinade" } && state.snapshot.batchesOf(f.inventory.oil).isNotEmpty() }
    }

    @After
    fun tearDown() = f.close()

    private fun draft(name: String, vararg lines: String, type: RecipeType? = RecipeType.SPICE_RUB) =
        AiRecipeDraft(name = name, type = type, ingredientLines = lines.toList(), steps = listOf("Mix."), suits = setOf(Protein.CHICKEN))

    private fun AiResult<List<RubIdea>>.value(): List<RubIdea> = (this as AiResult.Success).value

    @Test
    fun `the request names the base, the spices and staples in stock, and the rubs to avoid`() = runTest(dispatcher) {
        subject.suggest(ask)

        assertEquals(
            listOf(
                RubRequest(
                    protein = Protein.CHICKEN,
                    baseCuisine = "Mexican",
                    chosenCuisine = "Korean",
                    // Staples first; not the chicken (a protein).
                    inStock = listOf("Olive oil", "Salt", "Garlic", "Salsa"),
                    // Only names of the type asked for (#367): not the marinade.
                    avoidNames = listOf("Cajun rub"),
                    kind = SeasoningKind.RUB,
                    portions = 4,
                ),
            ),
            provider.requests,
        )
    }

    @Test
    fun `a cuisine picked that is the base's own isn't sent twice, and no protein is none`() = runTest(dispatcher) {
        subject.suggest(ask.copy(kind = SeasoningKind.MARINADE, protein = Protein.NONE, chosenCuisine = "mexican"))

        val request = provider.requests.single() as RubRequest
        assertEquals(null, request.protein)
        assertEquals(null, request.chosenCuisine)
        assertEquals(RecipeType.MARINADE, request.type)
        assertEquals(listOf("Lemon marinade"), request.avoidNames)
    }

    @Test
    fun `a side's glaze asks for glazes, avoids the user's glazes and keeps glaze ideas only (#367)`() = runTest(dispatcher) {
        f.recipe("Honey glaze", RecipeType.GLAZE)
        f.awaitState { state -> state.snapshot.recipes.any { it.name == "Honey glaze" } }
        provider.rubs = AiResult.Success(
            listOf(
                draft("honey glaze", "1 tsp salt", type = RecipeType.GLAZE),
                draft("Salt glaze", "1 tsp salt", type = RecipeType.GLAZE),
                draft("Untyped glaze", "2 tbsp olive oil", type = null),
            ),
        )

        val ideas = subject.suggest(ask.copy(kind = SeasoningKind.GLAZE, protein = Protein.VEGETABLES)).value()

        val request = provider.requests.single() as RubRequest
        assertEquals(SeasoningKind.GLAZE, request.kind)
        assertEquals(listOf("Honey glaze"), request.avoidNames)
        assertEquals(listOf("Salt glaze", "Untyped glaze"), ideas.map { it.draft.name })
        assertEquals(listOf(RecipeType.GLAZE, RecipeType.GLAZE), ideas.map { it.draft.type })
    }

    @Test
    fun `a side's seasoning avoids the user's rubs, which it reuses (#364)`() = runTest(dispatcher) {
        subject.suggest(ask.copy(kind = SeasoningKind.SEASONING, protein = Protein.VEGETABLES))

        val request = provider.requests.single() as RubRequest
        assertEquals(SeasoningKind.SEASONING, request.kind)
        assertEquals(RecipeType.SPICE_RUB, request.type)
        assertEquals(listOf("Cajun rub"), request.avoidNames)
    }

    @Test
    fun `each line's stock status comes from the Matcher, and a line not in the catalog counts as missing`() = runTest(dispatcher) {
        provider.rubs = AiResult.Success(
            listOf(draft("Garlic salt rub", "1 tsp salt", "2 tbsp olive oil", "3 cloves garlic", "500 ml salsa", "1 tsp sumac")),
        )

        val idea = subject.suggest(ask).value().single()

        assertEquals(
            listOf(
                DraftLine("1 tsp salt", DraftLineStatus.InStock),
                DraftLine("2 tbsp olive oil", DraftLineStatus.Low),
                DraftLine("3 cloves garlic", DraftLineStatus.InStock),
                DraftLine("500 ml salsa", DraftLineStatus.Short),
                DraftLine("1 tsp sumac", DraftLineStatus.NotInCatalog),
            ),
            idea.lines,
        )
        assertEquals(listOf("Salsa", "sumac"), idea.missing)
        assertEquals(RecipeType.SPICE_RUB, idea.draft.type)
    }

    @Test
    fun `repeated ingredients merge into one line before the stock check (#345)`() = runTest(dispatcher) {
        provider.rubs = AiResult.Success(
            listOf(
                draft(
                    "Repeating rub",
                    "1 tsp salt",
                    "2 tbsp olive oil",
                    "3 cloves garlic",
                    "1/2 tsp Salt",
                    "1 tsp sumac",
                    "1 tbsp olive oil",
                    "1 tsp garlic",
                    "1 pinch sumac",
                    "1 tsp paprika",
                ),
            ),
        )

        val idea = subject.suggest(ask).value().single()

        // Same unit: added up into the first line. Mixed units (in or out of the catalog): the first line stands.
        val merged = listOf("1½ tsp salt", "3 tbsp olive oil", "3 cloves garlic", "1 tsp sumac", "1 tsp paprika")
        assertEquals(merged, idea.lines.map { it.text })
        assertEquals(merged, idea.draft.ingredientLines)
        assertEquals(DraftLineStatus.InStock, idea.lines.first().status)
        assertEquals(listOf("sumac", "paprika"), idea.missing)
    }

    @Test
    fun `an idea with everything in stock has nothing missing`() = runTest(dispatcher) {
        provider.rubs = AiResult.Success(listOf(draft("Salt rub", "1 tsp salt", "garlic", type = null)))

        val idea = subject.suggest(ask).value().single()

        assertEquals(emptyList<String>(), idea.missing)
        // Untyped comes back as the kind asked for.
        assertEquals(RecipeType.SPICE_RUB, idea.draft.type)
    }

    @Test
    fun `repeats of existing rubs or earlier ideas, and ideas with nothing in the catalog, are dropped, keeping 3`() = runTest(dispatcher) {
        provider.rubs = AiResult.Success(
            listOf(
                draft("cajun rub", "1 tsp salt"),
                draft("Salt rub", "1 tsp salt"),
                draft("Salt Rub ", "1 tsp salt"),
                draft("Exotic rub", "1 tsp sumac", "1 tsp za'atar"),
                draft("Garlic rub", "2 cloves garlic"),
                draft("Oil rub", "1 tbsp olive oil"),
                draft("Salsa rub", "50 ml salsa"),
            ),
        )

        val ideas = subject.suggest(ask).value()

        assertEquals(listOf("Salt rub", "Garlic rub", "Oil rub"), ideas.map { it.draft.name })
    }

    @Test
    fun `a failure or AI that can't run comes back as it is`() = runTest(dispatcher) {
        provider.rubs = AiResult.Failed(AiFailure.BadOutput)
        assertEquals(AiResult.Failed(AiFailure.BadOutput), subject.suggest(ask))

        provider.availability.value = AiAvailability.NeedsDownload
        assertEquals(AiResult.Unavailable(AiAvailability.NeedsDownload), subject.suggest(ask))
    }
}
