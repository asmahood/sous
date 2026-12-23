package com.asmahood.sous.ui.suggest

import com.asmahood.sous.ai.AiDishSeasoningDraft
import com.asmahood.sous.ai.AiMealDraft
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiSideDraft
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.FakeAiProvider
import com.asmahood.sous.ai.IdeaKind
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.data.grocery.FakeGroceryAdds
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.recipe.recipeRepository
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.data.tag.OfflineTagRepository
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.grocery.FakeGroceryRepository
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A meal idea's direct save and Add missing (#399): new dishes save with their linked lines only
 * (the rest left out and listed), a new seasoning as a trial that the dish comes with, the user's
 * sides by id; Add missing saves nothing.
 */
@RunWith(SousTestRunner::class)
class SuggestedMealsTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(testDispatcher = dispatcher)
    private val provider = FakeAiProvider(name = "Gemini", tasks = setOf(AiTask.RECIPES))
    private val tags by lazy { OfflineTagRepository(f.db) }
    private val recipes by lazy { recipeRepository(f.db, f.clock) }
    private val grocery = FakeGroceryRepository()
    private val groceryAdds = FakeGroceryAdds()
    private val ideas by lazy {
        AiRecipeIdeas(AiRouter(FakeSettingsRepository(Settings()), setOf(provider)), FakeCatalogRepository(), f.repository, tags)
    }
    private val subject by lazy { SuggestedMeals(f.repository, FakeCatalogRepository(), recipes, tags, grocery, groceryAdds) }

    private val ask = IdeaAsk(IdeaKind.MEAL, cuisine = "Mexican", maxMinutes = 45, portions = 2, mustUse = emptyList())

    private var limeDressing = 0L
    private var mexican = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        val i = f.inventory
        f.batch(i.salsa, 100.0, useBy = f.today.plusDays(5))
        limeDressing = f.recipe("Lime dressing", RecipeType.DRESSING)
        f.lines(limeDressing, KitchenFixture.Line(i.oil, null), KitchenFixture.Line(i.soySauce, null))
        mexican = tags.addCuisine("Mexican")
        // Mexican, so it's sent first ("L1").
        tags.setRecipeCuisines(limeDressing, setOf(mexican))
        f.awaitState { state -> state.snapshot.cuisinesOf(limeDressing).isNotEmpty() && state.snapshot.batchesOf(i.salsa).isNotEmpty() }
        provider.meals = AiResult.Success(
            listOf(
                AiMealDraft(
                    main = draft("Salsa chicken", "200 g chicken thigh", "300 ml salsa", "1 tbsp gochugaru", prep = 10, cook = 25),
                    mainSeasoning = AiDishSeasoningDraft.New(SeasoningKind.MARINADE, draft("Garlic marinade", "1 bulb garlic", "salt")),
                    marinateHours = 2.0,
                    sides = listOf(
                        AiSideDraft.Existing("S1", "Crunchy."),
                        AiSideDraft.New(draft("Sumac salad", "1 tsp sumac", "2 cloves garlic"), AiDishSeasoningDraft.Library(SeasoningKind.DRESSING, "L1")),
                    ),
                ),
            ),
        )
    }

    @After
    fun tearDown() = f.close()

    private fun draft(name: String, vararg lines: String, prep: Int? = null, cook: Int? = null) =
        AiRecipeDraft(name = name, prepMinutes = prep, cookMinutes = cook, ingredientLines = lines.toList(), steps = listOf(" Cook. "))

    private suspend fun idea(): MealIdea = (ideas.suggestMeals(ask) as AiResult.Success).value.single()

    @Test
    fun `saving a meal saves the new dishes with their linked lines and lists what was left out`() = runTest(dispatcher) {
        val saved = subject.save(idea(), ask)

        val (marinade, main, salad) = saved.dishes
        assertEquals(SavedDish("Garlic marinade", marinade.recipeId, trial = true), marinade)
        assertEquals(SavedDish("Salsa chicken", main.recipeId, leftOut = listOf("1 tbsp gochugaru")), main)
        assertEquals(SavedDish("Sumac salad", salad.recipeId, leftOut = listOf("1 tsp sumac")), salad)
        assertEquals(main.recipeId, saved.mainId)
        // The user's garlic bread by id, then the new salad.
        assertEquals(listOf(f.garlicBread, salad.recipeId!!), saved.sideIds)
        assertEquals(2, saved.portions)

        val mainDraft = recipes.getRecipeDraft(main.recipeId!!)!!
        assertEquals(RecipeType.MAIN, mainDraft.type)
        assertEquals(listOf(f.inventory.chicken, f.inventory.salsa), mainDraft.lines.map { it.ingredientId })
        assertEquals(listOf("Cook."), mainDraft.steps)
        assertEquals(10, mainDraft.prepMinutes)
        assertEquals(25, mainDraft.cookMinutes)
        assertEquals(Seasoning.MARINATED, mainDraft.seasoning)
        assertEquals(2.0, mainDraft.marinateMinHours)
        assertEquals(marinade.recipeId, mainDraft.defaultSeasoningId)
        assertEquals(LibraryStatus.LIBRARY, mainDraft.libraryStatus)
        assertEquals(RecipeSource.AI, mainDraft.source)

        val marinadeDraft = recipes.getRecipeDraft(marinade.recipeId!!)!!
        assertEquals(RecipeType.MARINADE, marinadeDraft.type)
        assertEquals(LibraryStatus.TRIAL, marinadeDraft.libraryStatus)

        val saladDraft = recipes.getRecipeDraft(salad.recipeId)!!
        assertEquals(RecipeType.SIDE, saladDraft.type)
        assertEquals(listOf(f.inventory.garlic), saladDraft.lines.map { it.ingredientId })
        assertEquals(Seasoning.DRESSED, saladDraft.seasoning)
        assertEquals(limeDressing, saladDraft.defaultSeasoningId)

        // AI gave no cuisine: the one picked.
        assertEquals(listOf("Mexican"), tags.observeRecipeCuisines(main.recipeId).first().map { it.name })
        // The garlic bread isn't saved again.
        assertEquals(1, f.repository.computeNow().snapshot.recipes.count { it.name == "Garlic bread" })
    }

    @Test
    fun `a dish with no line in the catalog isn't saved, nor is its seasoning`() = runTest(dispatcher) {
        provider.meals = AiResult.Success(
            listOf(
                AiMealDraft(
                    main = draft("Gochugaru stew", "1 tbsp gochugaru"),
                    mainSeasoning = AiDishSeasoningDraft.New(SeasoningKind.MARINADE, draft("Garlic marinade", "1 bulb garlic", "salt")),
                ),
            ),
        )

        val saved = subject.save(idea(), ask)

        assertNull(saved.mainId)
        assertEquals(listOf(SavedDish("Gochugaru stew", null, leftOut = listOf("1 tbsp gochugaru"))), saved.dishes)
        assertTrue(f.repository.computeNow().snapshot.recipes.none { it.name == "Garlic marinade" || it.name == "Gochugaru stew" })
    }

    @Test
    fun `Add missing puts the meal's shortfall on the list, saving nothing`() = runTest(dispatcher) {
        val before = f.repository.computeNow().snapshot.recipes.size

        val added = subject.addMissing(idea(), ask)

        assertEquals(before, f.repository.computeNow().snapshot.recipes.size)
        // The salsa short for the new main (300 ml less the 100 ml there) and the line not in the catalog.
        assertTrue(grocery.calls.toString(), "addIngredient(${f.inventory.salsa},200.0,ml,Salsa chicken,null)" in grocery.calls)
        assertTrue(grocery.calls.toString(), "addText(gochugaru,null,null,Salsa chicken)" in grocery.calls)
        assertTrue(grocery.calls.toString(), "addText(sumac,null,null,Salsa chicken)" in grocery.calls)
        // The library dressing's shortfall, for it.
        assertEquals(listOf(limeDressing), groceryAdds.recipeAdds.map { it.recipeId })
        assertTrue(groceryAdds.recipeAdds.all { it.note == "Salsa chicken" })
        assertEquals(grocery.calls.size + groceryAdds.recipeAdds.sumOf { it.needs.size }, added)
    }
}
