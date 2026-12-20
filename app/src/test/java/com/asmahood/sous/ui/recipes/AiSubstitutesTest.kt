package com.asmahood.sous.ui.recipes

import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiSubstituteDraft
import com.asmahood.sous.ai.AiSubstitutePart
import com.asmahood.sous.ai.FakeAiProvider
import com.asmahood.sous.ai.IngredientAmount
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.kitchen.KitchenFixture.Line
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Asking AI for substitutes (#50 AC2, AC4): the request carries only what's in stock, and only
 * suggestions made of catalog ingredients in stock, in units that convert, are offered.
 */
@RunWith(SousTestRunner::class)
class AiSubstitutesTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(testDispatcher = dispatcher)
    private val provider = FakeAiProvider(name = "Gemini Nano")
    private val catalog = FakeCatalogRepository()
    private val subject = aiSubstitutes(provider, catalog = catalog)

    private var buttermilk = 0L
    private var milk = 0L
    private var lemonJuice = 0L
    private var pancakes = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        buttermilk = ingredient("Buttermilk")
        milk = ingredient("Milk")
        lemonJuice = ingredient("Lemon juice")
        pancakes = f.recipe("Pancakes", RecipeType.SIDE)
        f.lines(pancakes, Line(buttermilk, 250.0, "ml"))
        f.batch(milk, 1000.0, useBy = f.today.plusDays(5))
        f.batch(lemonJuice, 100.0, useBy = f.today.plusDays(20))
        // Expired, so not in stock.
        f.batch(f.inventory.salsa, 200.0, useBy = f.today.minusDays(1))
        f.level(f.inventory.oil, Level.OUT)
    }

    @After
    fun tearDown() = f.close()

    /** An ml ingredient like salsa, named [name]. */
    private suspend fun ingredient(name: String): Long {
        val salsa = f.db.ingredientDao().getById(f.inventory.salsa)!!
        return f.db.ingredientDao().insert(salsa.copy(id = 0, name = name))
    }

    private suspend fun snapshot(): KitchenSnapshot =
        f.awaitState { it.snapshot.batchesOf(lemonJuice).isNotEmpty() && it.snapshot.recipe(pancakes) != null }.snapshot

    private suspend fun suggest(amount: Double? = 250.0, unit: String? = "ml"): AiResult<List<AiSuggestion>> {
        val snapshot = snapshot()
        return subject.suggest(snapshot, snapshot.recipe(pancakes)!!, snapshot.ingredient(buttermilk)!!, amount, unit)
    }

    private fun AiResult<List<AiSuggestion>>.value(): List<AiSuggestion> = (this as AiResult.Success).value

    private fun AiSuggestion.parts(): List<Triple<String, Double, String>> = parts.map { Triple(it.ingredient.name, it.amount, it.unit) }

    @Test
    fun `the request names the missing line, the recipe and only the catalog ingredients in stock`() = runTest(dispatcher) {
        suggest()

        assertEquals(
            listOf(
                SubstituteRequest(
                    missing = IngredientAmount("Buttermilk", 250.0, "ml"),
                    recipeName = "Pancakes",
                    dishRole = DishRole.SIDE,
                    // Garlic and chicken from the kitchen, salt at full; not the buttermilk, the expired salsa or the oil that's out.
                    inStock = listOf("Chicken thigh", "Garlic", "Lemon juice", "Milk", "Salt"),
                    maxSuggestions = 3,
                ),
            ),
            provider.requests,
        )
    }

    @Test
    fun `a one-to-one and a two-part suggestion become drafts in the catalog's ingredients`() = runTest(dispatcher) {
        provider.substitutes = AiResult.Success(
            listOf(
                AiSubstituteDraft("lemon juice", 1.0, "much sharper"),
                AiSubstituteDraft(
                    listOf(AiSubstitutePart("Milk", 1.0, "cup"), AiSubstitutePart("Lemon juice", 1.0, "tbsp")),
                    forAmount = 1.0,
                    forUnit = "cup",
                    note = "a little thinner",
                ),
            ),
        )

        val (lemon, combined) = suggest().value()

        // A ratio is per 1 unit of the line's own.
        assertEquals(SuggestedAmount(lemon.original.ingredient, 1.0, "ml"), lemon.original)
        assertEquals(listOf(Triple("Lemon juice", 1.0, "ml")), lemon.parts())
        assertEquals("much sharper", lemon.note)
        assertEquals("Buttermilk", combined.original.ingredient.name)
        assertEquals(1.0 to "cup", combined.original.amount to combined.original.unit)
        assertEquals(listOf(Triple("Milk", 1.0, "cup"), Triple("Lemon juice", 1.0, "tbsp")), combined.parts())
        val draft = combined.toDraft()
        assertEquals(buttermilk, draft.original.ingredientId)
        assertEquals(listOf(milk, lemonJuice), draft.parts.map { it.ingredientId })
        assertEquals("a little thinner", draft.note)
    }

    /** A counted lemon in stock, with the seed's units: a whole one weighs 100 g, and [juiceMl] its juice. */
    private suspend fun countedLemon(juiceMl: Double?): Long {
        val garlic = f.db.ingredientDao().getById(f.inventory.garlic)!!
        val lemon = f.db.ingredientDao().insert(garlic.copy(id = 0, name = "Lemon", eachUnitName = "lemon"))
        f.db.ingredientUnitDao().insert(IngredientUnitEntity(ingredientId = lemon, unit = "g", factor = 0.01, isSeeded = true))
        juiceMl?.let {
            f.db.ingredientUnitDao().insert(IngredientUnitEntity(ingredientId = lemon, unit = "ml", factor = 1 / it, isSeeded = true))
        }
        f.batch(lemon, 2.0, useBy = f.today.plusDays(20))
        f.awaitState { it.snapshot.batchesOf(lemon).isNotEmpty() }
        return lemon
    }

    private val milkAndLemon = AiResult.Success(
        listOf(
            AiSubstituteDraft(
                listOf(AiSubstitutePart("Milk", 1.0, "cup"), AiSubstitutePart("lemon", 1.0, "tbsp")),
                forAmount = 1.0,
                forUnit = "cup",
            ),
        ),
    )

    @Test
    fun `milk and a spoon of lemon survives when lemons convert by their juice (#345)`() = runTest(dispatcher) {
        countedLemon(juiceMl = 45.0)
        provider.substitutes = milkAndLemon

        val combined = suggest().value().single()

        assertEquals(listOf(Triple("Milk", 1.0, "cup"), Triple("Lemon", 1.0, "tbsp")), combined.parts())
    }

    @Test
    fun `milk and a spoon of lemon is dropped when lemons convert by weight only`() = runTest(dispatcher) {
        countedLemon(juiceMl = null)
        provider.substitutes = milkAndLemon

        assertEquals(emptyList<AiSuggestion>(), suggest().value())
    }

    @Test
    fun `parts with their own units but no amount they're for replace the line's amount`() = runTest(dispatcher) {
        provider.substitutes = AiResult.Success(listOf(AiSubstituteDraft(listOf(AiSubstitutePart("Milk", 200.0, "ml")))))

        val suggestion = suggest().value().single()

        assertEquals(250.0 to "ml", suggestion.original.amount to suggestion.original.unit)
    }

    @Test
    fun `anything that isn't a catalog ingredient in stock is dropped, and none left is an empty answer`() = runTest(dispatcher) {
        provider.substitutes = AiResult.Success(
            listOf(
                AiSubstituteDraft("Sour cream", 1.0),
                AiSubstituteDraft("Salsa", 1.0),
                AiSubstituteDraft("Olive oil", 1.0),
                AiSubstituteDraft("Buttermilk", 1.0),
                AiSubstituteDraft(listOf(AiSubstitutePart("Milk", 1.0, "cup"), AiSubstitutePart("Vinegar", 1.0, "tbsp"))),
            ),
        )

        assertEquals(emptyList<AiSuggestion>(), suggest().value())
    }

    @Test
    fun `a name is matched through the catalog's aliases, in stock only`() = runTest(dispatcher) {
        catalog.aliases.value = mapOf(milk to listOf("whole milk"))
        provider.substitutes = AiResult.Success(listOf(AiSubstituteDraft("Whole milk", 1.0), AiSubstituteDraft("Milks", 1.0)))

        val suggestions = suggest().value()

        assertEquals(listOf("Milk"), suggestions.map { it.parts.single().ingredient.name })
    }

    @Test
    fun `a unit that doesn't convert for its ingredient drops the suggestion`() = runTest(dispatcher) {
        provider.substitutes = AiResult.Success(
            listOf(
                AiSubstituteDraft(listOf(AiSubstitutePart("Milk", 2.0, "handfuls"))),
                AiSubstituteDraft(listOf(AiSubstitutePart("Milk", 1.0, "cup")), forAmount = 1.0, forUnit = "bunch"),
                AiSubstituteDraft(listOf(AiSubstitutePart("Salt", 1.0, "pinch"))),
            ),
        )

        // Salt is level-tracked, so it's never measured: its pinch is fine.
        assertEquals(listOf("Salt"), suggest().value().map { it.parts.single().ingredient.name })
    }

    @Test
    fun `the same ingredients are offered once, and at most three`() = runTest(dispatcher) {
        provider.substitutes = AiResult.Success(
            listOf(
                AiSubstituteDraft("Milk", 1.0, "first"),
                AiSubstituteDraft("milk", 0.9, "again"),
                AiSubstituteDraft("Lemon juice", 1.0),
                AiSubstituteDraft("Salt", 1.0),
                AiSubstituteDraft(listOf(AiSubstitutePart("Garlic", 1.0, "clove"))),
            ),
        )

        val suggestions = suggest().value()

        assertEquals(listOf("Milk", "Lemon juice", "Salt"), suggestions.map { it.parts.single().ingredient.name })
        assertEquals("first", suggestions.first().note)
    }

    @Test
    fun `a to-taste line asks without an amount`() = runTest(dispatcher) {
        suggest(amount = null, unit = null)

        assertEquals(IngredientAmount("Buttermilk"), (provider.requests.single() as SubstituteRequest).missing)
    }

    @Test
    fun `a failure comes back as it is`() = runTest(dispatcher) {
        provider.substitutes = AiResult.Failed(AiFailure.BadOutput)

        assertEquals(AiResult.Failed(AiFailure.BadOutput), suggest())
        assertFalse(provider.requests.isEmpty())
    }
}
