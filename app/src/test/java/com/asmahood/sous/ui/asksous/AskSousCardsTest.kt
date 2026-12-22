package com.asmahood.sous.ui.asksous

import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.ChatCard
import com.asmahood.sous.ai.ChatReply
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.recipes.DraftLine
import com.asmahood.sous.ui.recipes.DraftLineStatus
import com.asmahood.sous.ui.tags.FakeTagRepository
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Ask Sous cards checked against the kitchen with the app's own matching (#356, #353 AC2). */
@RunWith(SousTestRunner::class)
class AskSousCardsTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(testDispatcher = dispatcher)
    private val tags = FakeTagRepository()
    private val subject = AskSousCards(f.repository, FakeCatalogRepository(), tags)

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        tags.cuisines.tryEmit(listOf(Cuisine(4, "Chinese"), Cuisine(5, "Korean")))
        f.awaitState { it.snapshot.recipes.size == 5 }
    }

    @After
    fun tearDown() = f.close()

    private suspend fun resolve(vararg cards: ChatCard) = subject.resolve(ChatReply("x", cards.toList()))

    @Test
    fun `my recipe cards take the recipe's id, the Matcher's bucket and what's missing`() = runTest(dispatcher) {
        val cards = resolve(ChatCard.MyRecipe("Garlic chicken"), ChatCard.MyRecipe("Chicken stew"), ChatCard.MyRecipe("Cajun rub"))

        val (chicken, stew, rub) = cards.map { it as AskCard.MyRecipe }
        assertEquals(AskCard.MyRecipe(ChatCard.MyRecipe("Garlic chicken"), f.garlicChicken, "Garlic chicken", RecipeType.MAIN, Bucket.READY, emptyList()), chicken)
        assertEquals(f.chickenStew, stew.recipeId)
        assertEquals(Bucket.ALMOST, stew.bucket)
        assertEquals(2, stew.missing.size)
        assertEquals(RecipeType.SPICE_RUB, rub.type)
        assertEquals(f.cajunRub, rub.recipeId)
    }

    @Test
    fun `a card naming nothing saved is dropped, and so is a second card for the same recipe`() = runTest(dispatcher) {
        val cards = resolve(
            ChatCard.MyRecipe("Lasagne"),
            ChatCard.MyRecipe("Garlic chicken"),
            ChatCard.NewRecipe(AiRecipeDraft(name = "garlic chicken ", ingredientLines = listOf("salt"))),
            ChatCard.Compose("Martian"),
        )

        assertEquals(listOf(f.garlicChicken), cards.map { (it as AskCard.MyRecipe).recipeId })
    }

    @Test
    fun `a new recipe named like a saved one shows that recipe`() = runTest(dispatcher) {
        val cards = resolve(ChatCard.NewRecipe(AiRecipeDraft(name = "Garlic Bread", type = RecipeType.SIDE, ingredientLines = listOf("salt"))))

        val card = cards.single() as AskCard.MyRecipe
        assertEquals(ChatCard.MyRecipe("Garlic bread"), card.card)
        assertEquals(f.garlicBread, card.recipeId)
    }

    @Test
    fun `a new recipe's bucket, lines and missing come from the Matcher, at the kitchen's portions when AI gave none`() = runTest(dispatcher) {
        val draft = AiRecipeDraft(
            name = " Sumac chicken ",
            ingredientLines = listOf("200 g chicken thigh", "1 tsp sumac"),
            cuisine = "chinese",
        )

        val card = resolve(ChatCard.NewRecipe(draft)).single() as AskCard.NewRecipe

        val portions = f.repository.computeNow().portions
        assertEquals(portions, card.portions)
        assertEquals("Sumac chicken", card.draft.name)
        assertEquals(RecipeType.MAIN, card.type)
        assertEquals(Bucket.ALMOST, card.bucket)
        assertEquals(listOf("sumac"), card.missing)
        assertEquals(
            listOf(DraftLine("200 g chicken thigh", DraftLineStatus.InStock), DraftLine("1 tsp sumac", DraftLineStatus.NotInCatalog)),
            card.lines,
        )
        assertEquals("Chinese", card.cuisine)
    }

    @Test
    fun `a snack or dessert keeps its type, its bucket from the Matcher (#371)`() = runTest(dispatcher) {
        val shake = AiRecipeDraft(name = "Chicken shake", type = RecipeType.SNACK, portions = 1, ingredientLines = listOf("200 g chicken thigh"))
        val treat = AiRecipeDraft(name = "Sumac treat", type = RecipeType.DESSERT, portions = 1, ingredientLines = listOf("1 tsp sumac"))

        val cards = resolve(ChatCard.NewRecipe(shake), ChatCard.NewRecipe(treat)).map { it as AskCard.NewRecipe }

        assertEquals(listOf(RecipeType.SNACK, RecipeType.DESSERT), cards.map { it.type })
        assertEquals(listOf(Bucket.READY, Bucket.ALMOST), cards.map { it.bucket })
    }

    @Test
    fun `a new recipe keeps the portions AI gave`() = runTest(dispatcher) {
        val draft = AiRecipeDraft(name = "Big chicken", type = RecipeType.MAIN, portions = 1, ingredientLines = listOf("550 g chicken thigh"))

        val card = resolve(ChatCard.NewRecipe(draft)).single() as AskCard.NewRecipe

        assertEquals(1, card.portions)
        // 550 g for one portion is still 550 g, and 600 g is in stock.
        assertEquals(Bucket.READY, card.bucket)
    }

    @Test
    fun `a seasoning's lines and missing come from the Matcher, with what it suits`() = runTest(dispatcher) {
        val draft = AiRecipeDraft(
            name = "Sumac salt",
            type = RecipeType.SPICE_RUB,
            ingredientLines = listOf("1 tsp salt", "1 tsp sumac"),
            suits = setOf(Protein.CHICKEN, Protein.NONE),
            cuisine = "Thai",
        )

        val card = resolve(ChatCard.Seasoning(draft)).single() as AskCard.Seasoning

        assertEquals(listOf(DraftLine("1 tsp salt", DraftLineStatus.InStock), DraftLine("1 tsp sumac", DraftLineStatus.NotInCatalog)), card.lines)
        assertEquals(listOf("sumac"), card.missing)
        assertEquals(listOf(Protein.CHICKEN), card.suits)
        assertEquals(SeasoningKind.RUB, card.kind)
        assertEquals(null, card.cuisine)
        assertEquals(f.repository.computeNow().portions, card.portions)
    }

    @Test
    fun `a glaze card keeps its kind and is checked as a glaze (#367)`() = runTest(dispatcher) {
        val draft = AiRecipeDraft(name = "Honey glaze", type = RecipeType.GLAZE, ingredientLines = listOf("1 tsp salt"), suits = setOf(Protein.VEGETABLES))

        val card = resolve(ChatCard.Seasoning(draft, SeasoningKind.GLAZE)).single() as AskCard.Seasoning

        assertEquals(SeasoningKind.GLAZE, card.kind)
        assertEquals(RecipeType.GLAZE, card.type)
        assertEquals(RecipeType.GLAZE, card.draft.type)
        assertEquals(listOf(Protein.VEGETABLES), card.suits)
    }

    @Test
    fun `a compose card takes its cuisine's id`() = runTest(dispatcher) {
        val card = resolve(ChatCard.Compose("Korean")).single()

        assertEquals(AskCard.Compose(ChatCard.Compose("Korean"), cuisineId = 5, cuisine = "Korean"), card)
    }

    @Test
    fun `a reply without cards doesn't read the kitchen`() = runTest(dispatcher) {
        val failing = object : KitchenStateRepository by FakeKitchenStateRepository() {
            override suspend fun computeNow(): KitchenState = error("not read")
        }
        assertEquals(emptyList<AskCard>(), AskSousCards(failing, FakeCatalogRepository(), tags).resolve(ChatReply("Hi")))
    }
}
