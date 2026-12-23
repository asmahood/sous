package com.asmahood.sous.ui.suggest

import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiDishSeasoningDraft
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.AiMealDraft
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiSideDraft
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.ExistingRecipe
import com.asmahood.sous.ai.FakeAiProvider
import com.asmahood.sous.ai.IdeaKind
import com.asmahood.sous.ai.InventoryLine
import com.asmahood.sous.ai.LibraryDish
import com.asmahood.sous.ai.LibrarySeasoning
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.ai.SidesWanted
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.data.tag.OfflineTagRepository
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import com.asmahood.sous.ui.recipes.DraftLine
import com.asmahood.sous.ui.recipes.DraftLineStatus
import com.asmahood.sous.ui.recipes.SeasoningIdea
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Asking AI for new ideas (#49 AC3-AC5, #398): the request carries the constraints, the unreserved
 * stock with use-soon items flagged, the recipes to stay different from and, for a meal, the library
 * sides and seasonings by reference; each idea's readiness is the Matcher's, and ideas are sorted by
 * what they're missing.
 */
@RunWith(SousTestRunner::class)
class AiRecipeIdeasTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(testDispatcher = dispatcher)
    private val provider = FakeAiProvider(name = "Gemini", tasks = setOf(AiTask.RECIPES))
    private val tags by lazy { OfflineTagRepository(f.db) }
    private val subject by lazy {
        AiRecipeIdeas(AiRouter(FakeSettingsRepository(Settings()), setOf(provider)), FakeCatalogRepository(), f.repository, tags)
    }

    private val snack = IdeaAsk(IdeaKind.SNACK, cuisine = "Mexican", maxMinutes = 30, portions = 2, mustUse = listOf("Salsa"))
    private val meal = IdeaAsk(IdeaKind.MEAL, cuisine = "Mexican", maxMinutes = 45, portions = 2, mustUse = emptyList())

    /** A dressing in the library, Mexican; [tomatoRub] is Garlic bread's comes-with seasoning. */
    private var limeDressing = 0L
    private var tomatoRub = 0L
    private var discardedSide = 0L
    private var mexican = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        val i = f.inventory
        // Salsa is due tomorrow: use soon. The chicken stew planned today, for the household's 4
        // portions, reserves 600 g of the 900 g chicken and 200 ml of the 300 ml salsa.
        f.batch(i.salsa, 300.0, useBy = f.today.plusDays(1))
        f.batch(i.chicken, 300.0, useBy = f.today.plusDays(10))
        f.level(i.oil, Level.LOW)
        f.meal(f.chickenStew, MealStatus.PLANNED, f.today)
        limeDressing = f.recipe("Lime dressing", RecipeType.DRESSING)
        f.lines(limeDressing, KitchenFixture.Line(i.oil, null), KitchenFixture.Line(i.soySauce, null))
        tomatoRub = f.recipe("Tomato seasoning", RecipeType.SPICE_RUB)
        f.lines(tomatoRub, KitchenFixture.Line(i.cannedTomatoes, 1.0))
        // Garlic bread is seasoned, and comes with the tomato seasoning.
        val bread = f.db.recipeDao().getById(f.garlicBread)!!
        f.db.recipeDao().update(bread.copy(seasoning = Seasoning.SEASONED, defaultSeasoningId = tomatoRub))
        discardedSide = f.recipe("Old slaw", RecipeType.SIDE)
        f.db.recipeDao().update(f.db.recipeDao().getById(discardedSide)!!.copy(libraryStatus = LibraryStatus.DISCARDED))
        mexican = tags.addCuisine("Mexican")
        tags.setRecipeCuisines(limeDressing, setOf(mexican))
        tags.setRecipeCuisines(f.garlicChicken, setOf(mexican))
        f.awaitState { state ->
            state.snapshot.batchesOf(i.oil).isNotEmpty() && state.simulation.reservations.isNotEmpty() &&
                state.snapshot.cuisinesOf(f.garlicChicken).isNotEmpty() &&
                state.snapshot.recipe(discardedSide)?.libraryStatus == LibraryStatus.DISCARDED &&
                state.snapshot.recipe(f.garlicBread)?.defaultSeasoningId == tomatoRub
        }
    }

    @After
    fun tearDown() = f.close()

    private fun draft(name: String, vararg lines: String, portions: Int? = null, why: String? = null) =
        AiRecipeDraft(name = name, description = "Nice.", type = RecipeType.SIDE, minutes = 25, portions = portions, ingredientLines = lines.toList(), steps = listOf("Cook."), why = why)

    private fun <T> AiResult<List<T>>.value(): List<T> = (this as AiResult.Success).value

    private val kitchen = listOf(
        InventoryLine("Salsa", 100.0, "ml", useSoon = true),
        InventoryLine("Chicken thigh", 300.0, "g"),
        InventoryLine("Garlic", 1.0, "bulb"),
        InventoryLine("Olive oil"),
        InventoryLine("Salt"),
    )

    // ---- Snacks and desserts ----

    @Test
    fun `a snack request carries the constraints, the unreserved stock use-soon first, and the snacks to stay different from`() = runTest(dispatcher) {
        f.recipe("Protein shake", RecipeType.SNACK)
        f.recipe("Brownies", RecipeType.DESSERT)
        f.awaitState { state -> state.snapshot.recipes.any { it.name == "Brownies" } }

        subject.suggest(snack)

        assertEquals(
            listOf(
                RecipeIdeasRequest(
                    kind = IdeaKind.SNACK,
                    cuisine = "Mexican",
                    maxMinutes = 30,
                    portions = 2,
                    mustUse = listOf("Salsa"),
                    inventory = kitchen,
                    // Snacks only: not the mains, sides, desserts or seasonings.
                    existing = listOf(ExistingRecipe("Protein shake", null)),
                ),
            ),
            provider.requests,
        )
    }

    @Test
    fun `an ingredient the plan has wholly reserved is left out`() = runTest(dispatcher) {
        f.meal(f.garlicChicken, MealStatus.PLANNED, f.today.plusDays(1))
        f.awaitState { it.simulation.availableNow(f.inventory.chicken).amount == 0.0 }

        subject.suggest(snack)

        val request = provider.requests.single() as RecipeIdeasRequest
        assertEquals(listOf("Salsa", "Garlic", "Olive oil", "Salt"), request.inventory.map { it.name })
    }

    @Test
    fun `bucket, line status and what's missing come from the Matcher, and ideas are sorted fewest missing first`() = runTest(dispatcher) {
        provider.recipes = AiResult.Success(
            listOf(
                draft("Shopping list", "1 tsp sumac", "1 lime", "2 tortillas", "1 avocado", why = "Worth a shop."),
                draft("Salsa chicken", "200 g chicken thigh", "1 bulb garlic", "300 ml salsa", "1 tsp sumac"),
                draft("Salt chicken", "200 g chicken thigh", "salt"),
            ),
        )

        val ideas = subject.suggest(snack).value()

        assertEquals(listOf("Salt chicken", "Salsa chicken", "Shopping list"), ideas.map { it.draft.name })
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
        assertEquals(4, ideas[2].missing.size)
        assertEquals("Worth a shop.", ideas[2].why)
    }

    @Test
    fun `ties keep AI's order`() = runTest(dispatcher) {
        provider.recipes = AiResult.Success(listOf(draft("B", "1 tsp sumac"), draft("A", "1 lime"), draft("C", "salt")))

        assertEquals(listOf("C", "B", "A"), subject.suggest(snack).value().map { it.draft.name })
    }

    @Test
    fun `ideas named like a saved recipe, an earlier idea or nothing are dropped, plurals included, at most 3 kept, typed as asked`() = runTest(dispatcher) {
        provider.recipes = AiResult.Success(
            listOf(
                draft("Garlic breads ", "1 bulb garlic"),
                draft(" ", "1 bulb garlic"),
                draft("Salt chicken", "200 g chicken thigh", portions = 4),
                draft("salt  chickens", "200 g chicken thigh"),
                draft("Two", "salt"),
                draft("Three", "salt"),
                draft("Four", "salt"),
            ),
        )

        val ideas = subject.suggest(snack).value()

        assertEquals(listOf("Salt chicken", "Two", "Three"), ideas.map { it.draft.name })
        assertEquals(listOf(RecipeType.SNACK), ideas.map { it.draft.type }.distinct())
        // AI's own portions when it gave them, else those asked.
        assertEquals(listOf(4, 2, 2), ideas.map { it.draft.portions })
    }

    @Test
    fun `a dessert is asked for as a dessert and typed as one`() = runTest(dispatcher) {
        provider.recipes = AiResult.Success(listOf(draft("Salsa sorbet", "300 ml salsa", portions = 1)))

        val idea = subject.suggest(snack.copy(kind = IdeaKind.DESSERT, cuisine = null)).value().single()

        assertEquals(IdeaKind.DESSERT, (provider.requests.single() as RecipeIdeasRequest).kind)
        assertEquals(RecipeType.DESSERT, idea.draft.type)
        assertEquals(Bucket.ALMOST, idea.bucket)
    }

    @Test
    fun `a failure or unavailability is passed on`() = runTest(dispatcher) {
        provider.recipes = AiResult.Failed(AiFailure.BadOutput)
        assertEquals(AiResult.Failed(AiFailure.BadOutput), subject.suggest(snack))
        provider.meals = AiResult.Failed(AiFailure.BadOutput)
        assertEquals(AiResult.Failed(AiFailure.BadOutput), subject.suggestMeals(meal))

        provider.availability.value = AiAvailability.NeedsConsent
        assertEquals(AiResult.Unavailable(AiAvailability.NeedsConsent), subject.suggest(snack))
        assertEquals(AiResult.Unavailable(AiAvailability.NeedsConsent), subject.suggestMeals(meal))
    }

    @Test
    fun `a meal is asked for with suggestMeals, snacks and desserts with suggest`() = runTest(dispatcher) {
        assertTrue(runCatching { subject.suggest(meal) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { subject.suggestMeals(snack) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(provider.requests.isEmpty())
    }

    // ---- Meals (#398) ----

    @Test
    fun `a meal request sends mains and sides to stay different from, library sides and seasonings by reference, and time to dinner`() = runTest(dispatcher) {
        subject.suggestMeals(meal.copy(sides = SidesWanted.TWO))

        val request = provider.requests.single() as RecipeIdeasRequest
        assertEquals(IdeaKind.MEAL, request.kind)
        assertEquals(SidesWanted.TWO, request.sides)
        assertEquals(45, request.maxMinutes)
        assertEquals(kitchen, request.inventory)
        // Mains and sides, not discarded ones, with their cuisine.
        assertEquals(
            listOf(
                ExistingRecipe("Big feast", null),
                ExistingRecipe("Chicken stew", null),
                ExistingRecipe("Garlic bread", null),
                ExistingRecipe("Garlic chicken", "Mexican"),
            ),
            request.existing,
        )
        // Library sides only, by reference, never by id.
        assertEquals(listOf(LibraryDish("S1", "Garlic bread", null, listOf("Garlic", "Salt"))), request.librarySides)
        // The picked cuisine's first, then by name.
        assertEquals(
            listOf(
                LibrarySeasoning("L1", "Lime dressing", "Mexican", listOf("Olive oil", "Soy sauce"), SeasoningKind.DRESSING),
                LibrarySeasoning("L2", "Cajun rub", null, listOf("Salt", "Olive oil"), SeasoningKind.RUB),
                LibrarySeasoning("L3", "Tomato seasoning", null, listOf("Canned tomatoes"), SeasoningKind.RUB),
            ),
            request.librarySeasonings,
        )
        // Noon now; dinner at 18:00.
        assertEquals(6 * 60, request.minutesToNextMeal)
    }

    @Test
    fun `after dinner time the next meal is now`() = runTest(dispatcher) {
        f.setSettings { it.copy(dinnerTime = java.time.LocalTime.of(11, 0)) }
        f.awaitState { it.snapshot.settings.dinnerTime == java.time.LocalTime.of(11, 0) }

        subject.suggestMeals(meal)

        assertEquals(0, (provider.requests.single() as RecipeIdeasRequest).minutesToNextMeal)
    }

    @Test
    fun `a meal idea has a new main, my side with its default seasoning, and a new side, and adds up what they're missing`() = runTest(dispatcher) {
        provider.meals = AiResult.Success(
            listOf(
                AiMealDraft(
                    main = draft("Salsa chicken", "200 g chicken thigh", "300 ml salsa"),
                    mainSeasoning = AiDishSeasoningDraft.New(SeasoningKind.MARINADE, draft("Garlic marinade", "1 bulb garlic", "salt")),
                    marinateHours = 2.0,
                    sides = listOf(
                        AiSideDraft.Existing("S1", "Crunchy."),
                        AiSideDraft.New(draft("Sumac salad", "1 tsp sumac"), AiDishSeasoningDraft.Library(SeasoningKind.DRESSING, "L1"), "Fresh."),
                    ),
                    why = "Cookable now.",
                ),
            ),
        )

        val idea = subject.suggestMeals(meal).value().single()

        assertEquals("Salsa chicken", idea.main.name)
        assertEquals(RecipeType.MAIN, idea.main.draft.type)
        assertEquals(2.0, idea.main.marinateHours)
        val marinade = idea.main.seasoning!!
        assertEquals(SeasoningKind.MARINADE, marinade.kind)
        val newMarinade = marinade.idea as SeasoningIdea.New
        assertEquals("Garlic marinade", newMarinade.name)
        assertEquals(RecipeType.MARINADE, newMarinade.draft.type)
        assertEquals(2, newMarinade.save.size)
        assertEquals(2.0, newMarinade.marinateHours)
        assertEquals(listOf("Salsa"), idea.main.missing)

        val yours = idea.sides[0] as MealSide.Yours
        assertEquals(f.garlicBread, yours.recipeId)
        assertEquals("Crunchy.", yours.reason)
        assertEquals(tomatoRub, yours.seasoningId)
        assertEquals(listOf("Canned tomatoes"), yours.missing)

        val side = idea.sides[1] as MealSide.New
        assertEquals(RecipeType.SIDE, side.dish.draft.type)
        assertEquals(SeasoningKind.DRESSING, side.dish.seasoning!!.kind)
        assertEquals(SeasoningIdea.FromLibrary(limeDressing, "Lime dressing", null), side.dish.seasoning.idea)
        assertNull(side.dish.marinateHours)
        // Its own sumac, and the dressing's soy sauce (no level set: out).
        assertEquals(listOf("sumac", "Soy sauce"), side.missing)

        assertEquals(listOf("Salsa", "Canned tomatoes", "sumac", "Soy sauce"), idea.missing)
        assertEquals(Bucket.NEEDS_SHOPPING, idea.bucket)
        assertEquals("Cookable now.", idea.why)
        assertFalse(idea.noSide)
    }

    @Test
    fun `an unknown, discarded or repeated side is dropped, and a meal left with none is main-only`() = runTest(dispatcher) {
        provider.meals = AiResult.Success(
            listOf(
                AiMealDraft(
                    main = draft("Salt chicken", "salt"),
                    sides = listOf(AiSideDraft.Existing("S9", null), AiSideDraft.Existing("Old slaw", null), AiSideDraft.Existing("Garlic chicken", null)),
                ),
                AiMealDraft(
                    main = draft("Pepper chicken", "salt"),
                    // By its exact name works too; once only.
                    sides = listOf(AiSideDraft.Existing("garlic bread", null), AiSideDraft.Existing("s1", null)),
                ),
            ),
        )

        val ideas = subject.suggestMeals(meal).value()

        assertTrue(ideas[0].noSide)
        assertEquals(listOf(f.garlicBread), ideas[1].sides.map { (it as MealSide.Yours).recipeId })
    }

    @Test
    fun `a main named like a saved recipe drops the meal, a side named like one drops the side, and sides beyond the count asked are cut`() = runTest(dispatcher) {
        provider.meals = AiResult.Success(
            listOf(
                AiMealDraft(main = draft("Garlic Chickens", "salt"), sides = listOf(AiSideDraft.Existing("S1", null))),
                AiMealDraft(
                    main = draft("Salt chicken", "salt"),
                    sides = listOf(
                        AiSideDraft.New(draft("garlic bread", "salt")),
                        AiSideDraft.New(draft("Salt chickens", "salt")),
                        AiSideDraft.New(draft("Rice", "salt")),
                        AiSideDraft.New(draft("Beans", "salt")),
                    ),
                ),
                AiMealDraft(main = draft("Rices", "salt"), sides = listOf(AiSideDraft.New(draft("Slaw", "salt")), AiSideDraft.New(draft("Corn", "salt")))),
            ),
        )

        val ideas = subject.suggestMeals(meal.copy(sides = SidesWanted.ONE)).value()

        // The third meal's main repeats the second meal's side.
        assertEquals(listOf("Salt chicken"), ideas.map { it.main.name })
        assertEquals(listOf("Rice"), ideas.single().sides.map { it.name })
    }

    @Test
    fun `a seasoning that doesn't fit its dish, isn't sent or has a line Sous can't link is dropped, the dish kept`() = runTest(dispatcher) {
        provider.meals = AiResult.Success(
            listOf(
                // A dressing on a main.
                AiMealDraft(main = draft("A chicken", "salt"), mainSeasoning = AiDishSeasoningDraft.Library(SeasoningKind.DRESSING, "L1")),
                // A reference that wasn't sent.
                AiMealDraft(main = draft("B chicken", "salt"), mainSeasoning = AiDishSeasoningDraft.Library(SeasoningKind.RUB, "L9")),
                // A reference to a dressing, as a rub.
                AiMealDraft(main = draft("C chicken", "salt"), mainSeasoning = AiDishSeasoningDraft.Library(SeasoningKind.RUB, "L1")),
            ),
        )
        assertEquals(listOf(null, null, null), subject.suggestMeals(meal).value().map { it.main.seasoning })

        provider.meals = AiResult.Success(
            listOf(
                AiMealDraft(main = draft("D chicken", "salt"), mainSeasoning = AiDishSeasoningDraft.New(SeasoningKind.RUB, draft("Sumac rub", "1 tsp sumac"))),
                // A saved rub's name.
                AiMealDraft(main = draft("E chicken", "salt"), mainSeasoning = AiDishSeasoningDraft.New(SeasoningKind.RUB, draft("Cajun rubs", "salt"))),
                // A marinade on a side: dropped. A seasoning on a main is its rub.
                AiMealDraft(
                    main = draft("F chicken", "salt"),
                    mainSeasoning = AiDishSeasoningDraft.Library(SeasoningKind.SEASONING, "L2"),
                    sides = listOf(AiSideDraft.New(draft("Slaw", "salt"), AiDishSeasoningDraft.New(SeasoningKind.MARINADE, draft("M", "salt")))),
                ),
            ),
        )
        val ideas = subject.suggestMeals(meal).value()
        assertEquals(listOf(null, null), ideas.take(2).map { it.main.seasoning })
        assertEquals(SeasoningKind.RUB, ideas[2].main.seasoning!!.kind)
        assertNull((ideas[2].sides.single() as MealSide.New).dish.seasoning)
    }

    @Test
    fun `marinate hours are kept only for a marinated main`() = runTest(dispatcher) {
        provider.meals = AiResult.Success(listOf(AiMealDraft(main = draft("Rubbed chicken", "salt"), mainSeasoning = AiDishSeasoningDraft.Library(SeasoningKind.RUB, "L2"), marinateHours = 3.0)))

        assertNull(subject.suggestMeals(meal).value().single().main.marinateHours)
    }

    @Test
    fun `meals are sorted by the whole meal's missing count, ties in AI's order, at most 3`() = runTest(dispatcher) {
        provider.meals = AiResult.Success(
            listOf(
                AiMealDraft(main = draft("Two missing", "1 tsp sumac", "1 lime")),
                // Garlic bread's tomato seasoning is missing.
                AiMealDraft(main = draft("One missing", "salt"), sides = listOf(AiSideDraft.Existing("S1", null))),
                AiMealDraft(main = draft("None missing", "salt")),
                AiMealDraft(main = draft("Also one", "1 lime")),
            ),
        )

        val ideas = subject.suggestMeals(meal).value()

        assertEquals(listOf("None missing", "One missing", "Also one"), ideas.map { it.main.name })
        assertEquals(listOf(0, 1, 1), ideas.map { it.missing.size })
    }

    // ---- Cuisine, repeats and times (#406) ----

    private fun cuisined(name: String, cuisine: String?, vararg lines: String) = draft(name, *lines).copy(cuisine = cuisine)

    @Test
    fun `with a cuisine picked, a snack or dessert AI says is of another is dropped, one with none kept`() = runTest(dispatcher) {
        provider.recipes = AiResult.Success(
            listOf(
                cuisined("Honey rice cake", "American", "salt"),
                cuisined("Churros", "mexican", "salt"),
                cuisined("Street corn", "Mexican street food", "salt"),
                cuisined("Plain toast", null, "salt"),
            ),
        )

        assertEquals(listOf("Churros", "Street corn", "Plain toast"), subject.suggest(snack).value().map { it.draft.name })
        // With Any cuisine nothing is dropped for it.
        assertEquals(3, subject.suggest(snack.copy(cuisine = null)).value().size)
        assertEquals("Honey rice cake", subject.suggest(snack.copy(cuisine = null)).value().first().draft.name)
    }

    @Test
    fun `with a cuisine picked, a meal whose main is of another is dropped, and so is a new side of another`() = runTest(dispatcher) {
        provider.meals = AiResult.Success(
            listOf(
                AiMealDraft(main = cuisined("Adobo chicken", "Filipino", "salt")),
                AiMealDraft(
                    main = cuisined("Salsa chicken", "Mexican", "salt"),
                    sides = listOf(
                        AiSideDraft.New(cuisined("Roast broccoli", "American", "salt")),
                        AiSideDraft.New(cuisined("Frijoles", "Mexican", "salt")),
                    ),
                ),
            ),
        )

        val idea = subject.suggestMeals(meal).value().single()

        assertEquals("Salsa chicken", idea.main.name)
        assertEquals(listOf("Frijoles"), idea.sides.map { it.name })
    }

    @Test
    fun `with a cuisine picked, only my sides of that cuisine or of none are sent`() = runTest(dispatcher) {
        val korean = tags.addCuisine("Korean")
        val kimchi = f.recipe("Kimchi", RecipeType.SIDE)
        val rice = f.recipe("Mexican rice", RecipeType.SIDE)
        tags.setRecipeCuisines(kimchi, setOf(korean))
        tags.setRecipeCuisines(rice, setOf(mexican))
        f.awaitState { state -> state.snapshot.cuisinesOf(kimchi).isNotEmpty() && state.snapshot.cuisinesOf(rice).isNotEmpty() }

        subject.suggestMeals(meal)
        subject.suggestMeals(meal.copy(cuisine = null))

        val (picked, any) = provider.requests.map { (it as RecipeIdeasRequest).librarySides.map(LibraryDish::name) }
        assertEquals(listOf("Mexican rice", "Garlic bread"), picked)
        assertEquals(listOf("Garlic bread", "Kimchi", "Mexican rice"), any)
    }

    @Test
    fun `a dish's lines that repeat its new seasoning's are dropped, the same ingredient in another amount kept`() = runTest(dispatcher) {
        provider.meals = AiResult.Success(
            listOf(
                AiMealDraft(
                    main = draft("Garlic pork", "200 g chicken thigh", "1 bulb garlic", " Salt", "2 tbsp soy sauce"),
                    mainSeasoning = AiDishSeasoningDraft.New(SeasoningKind.MARINADE, draft("Soy marinade", "1 bulb garlic", "salt", "1 tbsp soy sauce")),
                    marinateHours = 1.0,
                ),
            ),
        )

        val main = subject.suggestMeals(meal).value().single().main

        assertEquals(listOf("200 g chicken thigh", "2 tbsp soy sauce"), main.draft.ingredientLines)
        assertEquals(main.draft.ingredientLines, main.lines.map { it.text })
    }

    @Test
    fun `a dish's time is at least what its steps state`() = runTest(dispatcher) {
        val rice = draft("Soft rice", "salt").copy(
            minutes = null,
            prepMinutes = 5,
            cookMinutes = 10,
            steps = listOf("Cook the rice for 25 minutes until very soft.", "Meanwhile, toast the sesame for 5 minutes.", "Marinate for 2 hours."),
        )
        provider.recipes = AiResult.Success(listOf(rice))
        provider.meals = AiResult.Success(listOf(AiMealDraft(main = rice.copy(name = "Rice bowl"))))

        val idea = subject.suggest(snack.copy(cuisine = null)).value().single()
        val dish = subject.suggestMeals(meal).value().single().main

        assertEquals(5, idea.draft.prepMinutes)
        assertEquals(25, idea.draft.totalMinutes())
        assertEquals(25, dish.draft.totalMinutes())
    }

    @Test
    fun `a dish fits the cuisine picked when it names it as a word`() {
        assertTrue(AiRecipeIdeas.fitsCuisine("Korean", "Korean"))
        assertTrue(AiRecipeIdeas.fitsCuisine("korean street food", "Korean"))
        assertTrue(AiRecipeIdeas.fitsCuisine(null, "Korean"))
        assertTrue(AiRecipeIdeas.fitsCuisine(" ", "Korean"))
        assertTrue(AiRecipeIdeas.fitsCuisine("Japanese", null))
        assertFalse(AiRecipeIdeas.fitsCuisine("Japanese", "Korean"))
        assertFalse(AiRecipeIdeas.fitsCuisine("Fusion", "Korean"))
        assertFalse(AiRecipeIdeas.fitsCuisine("Indian", "Indo"))
        assertTrue(AiRecipeIdeas.fitsCuisine("Middle Eastern", "middle eastern"))
    }

    @Test
    fun `names match ignoring case, spacing and a plural ending`() {
        assertTrue(AiRecipeIdeas.sameName("Kimchi pancakes", " kimchi  pancake"))
        assertTrue(AiRecipeIdeas.sameName("Tomatoes", "tomato"))
        assertTrue(AiRecipeIdeas.sameName("Cheeses", "cheese"))
        assertFalse(AiRecipeIdeas.sameName("Kimchi pancake", "Kimchi stew"))
    }
}
