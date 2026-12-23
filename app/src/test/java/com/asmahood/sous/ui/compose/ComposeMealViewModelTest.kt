package com.asmahood.sous.ui.compose

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeCuisine
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.navigation.ComposeMeal
import com.asmahood.sous.ui.plan.FakePlanRepository
import com.asmahood.sous.ui.plan.PlanFixture
import com.asmahood.sous.ui.plan.TODAY
import com.asmahood.sous.ui.plan.ref
import com.asmahood.sous.ui.tags.FakeTagRepository
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import com.asmahood.sous.ui.today.ingredient
import com.asmahood.sous.ui.today.recipe
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousTestRunner::class)
class ComposeMealViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    private val kitchen = FakeKitchenStateRepository()
    private val tags = FakeTagRepository()
    private val fakePlan = FakePlanRepository()
    private val fixture = PlanFixture()

    /** Tonight's dinner: 2 portions eaten here (PLAN_SETTINGS). */
    private val tonight = ref(0, DINNER)
    private var route = ComposeMeal(tonight)

    /** 17:00 today, in UTC; when to eat is worked out from it (#394). */
    private val clock = Clock.fixed(TODAY.atTime(17, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC)
    private val subject by lazy { ComposeMealViewModel(route, kitchen, tags, fakePlan, mainDispatcherRule.dispatcher, clock) }

    /** The ViewModel once the work queued so far has run. */
    private val viewModel get() = settle().let { subject }
    private val ready get() = viewModel.uiState.value as ComposeMealUiState.Ready

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    // ---- The kitchen ----

    private val pasta = ingredient(1, "Pasta")
    private val tomato = ingredient(2, "Tomato")
    private val cheese = ingredient(3, "Cheese")
    private val onion = ingredient(4, "Onion")
    private val beef = ingredient(5, "Beef")
    private val tortilla = ingredient(6, "Tortilla")
    private val bread = ingredient(7, "Bread")
    private val rice = ingredient(8, "Rice")
    private val beans = ingredient(9, "Beans")
    private val polenta = ingredient(10, "Polenta")
    private val paprika = ingredient(11, "Paprika")
    private val basil = ingredient(12, "Basil")
    private val chicken = ingredient(13, "Chicken thigh")

    private val italian = Cuisine(10, "Italian")
    private val mexican = Cuisine(11, "Mexican")

    private val recipes: List<Recipe> = listOf(
        recipe(100, "Spaghetti"),
        recipe(101, "Lasagne"),
        recipe(102, "Tacos"),
        // Comes with the Paprika rub, so that is its default (#387).
        recipe(103, "Grilled chicken").copy(seasoning = Seasoning.RUBBED, defaultSeasoningId = 300),
        recipe(200, "Garlic bread", RecipeType.SIDE),
        recipe(201, "Plain rice", RecipeType.SIDE),
        recipe(202, "Refried beans", RecipeType.SIDE),
        recipe(203, "Polenta", RecipeType.SIDE),
        recipe(300, "Paprika rub", RecipeType.SPICE_RUB),
        recipe(301, "Herb rub", RecipeType.SPICE_RUB),
    )

    private var nextLine = 1L

    /** [grams] of [ingredientId] for the recipe's 2 servings. */
    private fun line(recipeId: Long, ingredientId: Long, grams: Double) =
        RecipeIngredient(nextLine, recipeId, nextLine.toInt(), "line $nextLine", ingredientId, amount = grams, unit = "g").also { nextLine++ }

    private val lines = listOf(
        // Spaghetti: 4 lines of 100 g a portion; 400 g of each in stock covers 4 portions.
        line(100, pasta.id, 200.0), line(100, tomato.id, 200.0), line(100, cheese.id, 200.0), line(100, onion.id, 200.0),
        // Lasagne: Spaghetti's pasta and beef, which isn't in stock.
        line(101, pasta.id, 200.0), line(101, beef.id, 300.0),
        line(102, tortilla.id, 200.0),
        line(103, chicken.id, 300.0),
        line(200, bread.id, 100.0),
        line(201, rice.id, 150.0),
        line(202, beans.id, 150.0),
        line(203, polenta.id, 150.0),
        line(300, paprika.id, 10.0),
        line(301, basil.id, 10.0),
    )

    private val cuisines = listOf(
        RecipeCuisine(100, italian.id),
        RecipeCuisine(101, italian.id),
        RecipeCuisine(102, mexican.id),
        RecipeCuisine(200, italian.id),
        RecipeCuisine(202, mexican.id),
        RecipeCuisine(203, italian.id),
    )

    private fun stock(ingredientId: Long, grams: Double) = InventoryItem(
        id = ingredientId,
        kind = InventoryKind.INGREDIENT,
        ingredientId = ingredientId,
        location = Location.FRIDGE,
        amount = grams,
        useBy = TODAY.plusDays(10),
        addedAt = TODAY.atStartOfDay().toInstant(ZoneOffset.UTC),
    )

    private val inventory = listOf(
        stock(pasta.id, 400.0), stock(tomato.id, 400.0), stock(cheese.id, 400.0), stock(onion.id, 400.0),
        stock(bread.id, 400.0), stock(rice.id, 400.0), stock(beans.id, 400.0),
        stock(paprika.id, 100.0), stock(chicken.id, 1000.0),
    )

    /** The kitchen with [inventory], simulated for real so stock counts as available. */
    private fun state(
        inventory: List<InventoryItem> = this.inventory,
        recipes: List<Recipe> = this.recipes,
        lines: List<RecipeIngredient> = this.lines,
    ): KitchenState = fixture.kitchen(
        recipes = recipes,
        ingredients = listOf(pasta, tomato, cheese, onion, beef, tortilla, bread, rice, beans, polenta, paprika, basil, chicken),
        inventory = inventory,
        recipeIngredients = lines,
        recipeCuisines = cuisines,
    ).let { it.copy(simulation = PlanSimulator.simulate(it.snapshot)) }

    private fun runWithState(
        route: ComposeMeal = ComposeMeal(tonight),
        state: KitchenState = state(),
        block: suspend TestScope.() -> Unit,
    ) = runTest(mainDispatcherRule.dispatcher) {
        this@ComposeMealViewModelTest.route = route
        kitchen.state.value = state
        tags.cuisines.emit(listOf(italian, mexican))
        val collector = launch { subject.uiState.collect {} }
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collector.cancel()
        }
    }

    // ---- Loading and the slot ----

    @Test
    fun `loading until the kitchen state is computed`() = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        try {
            testScheduler.runCurrent()
            assertEquals(ComposeMealUiState.Loading, viewModel.uiState.value)
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `the route's slot is the meal's`() = runWithState(ComposeMeal(ref(2, LUNCH))) {
        assertEquals(ref(2, LUNCH), ready.slot)
        assertEquals(1, ready.portions)
    }

    @Test
    fun `without a slot it's today's lunch before the cutoff`() = runWithState(ComposeMeal()) {
        // PlanFixture's now is 09:00; dinner at 18:00 makes lunch until 15:00.
        assertEquals(ref(0, LUNCH), ready.slot)
    }

    @Test
    fun `without a slot it's today's dinner after the cutoff`() {
        val late = state().let { it.copy(snapshot = it.snapshot.copy(now = TODAY.atTime(16, 0).toInstant(ZoneOffset.UTC))) }
        runWithState(ComposeMeal(), late) {
            assertEquals(ref(0, DINNER), ready.slot)
        }
    }

    @Test
    fun `a slot that has passed falls back to today`() = runWithState(ComposeMeal(ref(-1, DINNER))) {
        assertEquals(TODAY, ready.slot.date)
    }

    // ---- From a cuisine (AC1, AC2) ----

    @Test
    fun `from a cuisine, its mains are listed best first`() = runWithState(ComposeMeal(tonight, cuisineId = italian.id)) {
        assertEquals(listOf(italian.id), ready.cuisines.filter { it.selected }.map { it.id })
        assertEquals(listOf("Spaghetti", "Lasagne"), ready.mains.map { it.name })
        assertEquals(listOf(Bucket.READY, Bucket.ALMOST), ready.mains.map { it.bucket })
        assertNull(ready.main)
        assertNull(ready.combined)
    }

    @Test
    fun `without a cuisine every main is listed`() = runWithState {
        assertEquals(setOf(100L, 101L, 102L, 103L), ready.mains.map { it.id }.toSet())
    }

    @Test
    fun `the main query filters the mains`() = runWithState {
        viewModel.onMainQueryChange("  TAC ")
        assertEquals(listOf("Tacos"), ready.mains.map { it.name })
    }

    @Test
    fun `from a cuisine, sides of other cuisines are left out and untagged ones go with anything`() =
        runWithState(ComposeMeal(tonight, cuisineId = italian.id)) {
            viewModel.onPickMain(100)

            assertEquals("Spaghetti", ready.main?.name)
            assertTrue(ready.mains.isEmpty())
            val sides = ready.suggestedSides.associateBy { it.name }
            assertEquals(setOf("Garlic bread", "Plain rice", "Polenta"), sides.keys)
            assertTrue(sides.getValue("Garlic bread").sharesCuisine)
            assertFalse(sides.getValue("Plain rice").sharesCuisine)
        }

    @Test
    fun `changing the cuisine keeps the main, flags it and re-filters the sides`() =
        runWithState(ComposeMeal(tonight, cuisineId = italian.id)) {
            viewModel.onPickMain(100)
            viewModel.onToggleSide(200)
            assertFalse(ready.mainOffCuisine)

            viewModel.onPickCuisine(mexican.id)

            assertEquals("Spaghetti", ready.main?.name)
            assertTrue(ready.mainOffCuisine)
            assertEquals(listOf("Garlic bread"), ready.chosenSides.map { it.name })
            assertEquals(setOf("Plain rice", "Refried beans"), ready.suggestedSides.map { it.name }.toSet())
        }

    // ---- From a main (AC1, AC3) ----

    @Test
    fun `from a main, it's picked and its sides follow its cuisine`() {
        fakePlan.defaultPortions = { type, id -> if (type == DINNER && id == 100L) 4 else null }
        runWithState(ComposeMeal(tonight, mainId = 100)) {
            assertEquals("Spaghetti", ready.main?.name)
            assertNull(ready.cuisineId)
            assertFalse(ready.mainOffCuisine)
            assertEquals(4, ready.portions)
            assertEquals(setOf("Garlic bread", "Plain rice", "Polenta"), ready.suggestedSides.map { it.name }.toSet())
        }
    }

    @Test
    fun `a suggested meal starts with its sides and portions (#399)`() {
        fakePlan.defaultPortions = { _, _ -> 4 }
        runWithState(ComposeMeal(mainId = 100, cookNow = true, sideIds = listOf(203, 200, 203), portions = 3).copy(date = tonight.date.toString(), mealType = tonight.mealType.name)) {
            assertEquals("Spaghetti", ready.main?.name)
            assertEquals(listOf("Polenta", "Garlic bread"), ready.chosenSides.map { it.name })
            assertEquals(listOf(203L, 200L), ready.composed?.sideIds)
            // The meal's portions, not the main's default.
            assertEquals(3, ready.portions)
            assertTrue(ready.cookNow)
        }
    }

    @Test
    fun `clearing the main goes back to the mains`() = runWithState(ComposeMeal(tonight, mainId = 100)) {
        viewModel.onToggleSide(200)
        viewModel.onClearMain()

        assertNull(ready.main)
        assertTrue(ready.chosenSides.isEmpty())
        assertTrue(ready.mains.isNotEmpty())
        assertNull(ready.composed)
    }

    // ---- Sides ----

    @Test
    fun `toggling sides adds them in order and takes them off`() = runWithState(ComposeMeal(tonight, mainId = 100)) {
        viewModel.onToggleSide(203)
        viewModel.onToggleSide(200)
        assertEquals(listOf("Polenta", "Garlic bread"), ready.chosenSides.map { it.name })
        assertEquals(listOf("Plain rice"), ready.suggestedSides.map { it.name })
        assertEquals(listOf(203L, 200L), ready.composed?.sideIds)

        viewModel.onToggleSide(203)
        assertEquals(listOf("Garlic bread"), ready.chosenSides.map { it.name })
        assertEquals(listOf(200L), ready.composed?.sideIds)
    }

    @Test
    fun `a side that's short changes the combined bucket`() = runWithState(ComposeMeal(tonight, mainId = 100)) {
        viewModel.onToggleSide(200)
        assertEquals(CombinedBucketUi(Bucket.READY, emptyList()), ready.combined)

        viewModel.onToggleSide(203)

        assertEquals(CombinedBucketUi(Bucket.ALMOST, listOf("Polenta")), ready.combined)
        assertEquals(Bucket.ALMOST, ready.chosenSides.single { it.id == 203L }.bucket)
    }

    @Test
    fun `picking another main starts the sides again`() = runWithState(ComposeMeal(tonight, mainId = 100)) {
        viewModel.onToggleSide(200)
        viewModel.onPickMain(101)

        assertEquals("Lasagne", ready.main?.name)
        assertTrue(ready.chosenSides.isEmpty())
    }

    // ---- Rub or marinade (AC4) ----

    @Test
    fun `a main that isn't rubbed or marinated asks for no seasoning`() = runWithState(ComposeMeal(tonight, mainId = 100)) {
        assertNull(ready.seasoning)
        viewModel.onOpenSeasoningPicker(100)
        assertNull(ready.seasoningPicker)
        assertNull(ready.composed?.seasoningId)
    }

    @Test
    fun `a rubbed main pre-selects the default rub`() = runWithState(ComposeMeal(tonight, mainId = 103)) {
        assertEquals(SeasoningUi(Seasoning.RUBBED, 300, "Paprika rub", 103), ready.seasoning)
        assertEquals(300L, ready.composed?.seasoningId)
    }

    @Test
    fun `the picker offers the rubs and choosing one closes it`() = runWithState(ComposeMeal(tonight, mainId = 103)) {
        viewModel.onOpenSeasoningPicker(103)
        val picker = ready.seasoningPicker
        assertNotNull(picker)
        picker!!
        assertEquals(listOf("Paprika rub", "Herb rub"), picker.options.map { it.name })
        assertEquals(300L, picker.selected)

        viewModel.onChooseSeasoning(301)

        assertNull(ready.seasoningPicker)
        assertEquals(SeasoningUi(Seasoning.RUBBED, 301, "Herb rub", 103), ready.seasoning)
        assertEquals(CombinedBucketUi(Bucket.ALMOST, listOf("Basil")), ready.combined)
    }

    @Test
    fun `none this time leaves the rub out`() = runWithState(ComposeMeal(tonight, mainId = 103)) {
        viewModel.onOpenSeasoningPicker(103)
        viewModel.onChooseSeasoning(null)

        assertEquals(SeasoningUi(Seasoning.RUBBED, null, null, 103, noneChosen = true), ready.seasoning)
        assertNull(ready.composed?.seasoningId)
    }

    // ---- A side's seasoning, glaze or dressing (#364) ----

    /** Polenta glazed, coming with Honey glaze (paprika, in stock); Maple glaze (basil, not). */
    private val glazed = state(
        recipes = recipes.map { if (it.id == 203L) it.copy(seasoning = Seasoning.GLAZED, defaultSeasoningId = 400) else it } +
            listOf(recipe(400, "Honey glaze", RecipeType.GLAZE), recipe(401, "Maple glaze", RecipeType.GLAZE)),
        lines = lines + listOf(line(400, paprika.id, 10.0), line(401, basil.id, 10.0)),
    )

    @Test
    fun `a glazed side gets the default glaze, and its own picker changes it`() = runWithState(ComposeMeal(tonight, mainId = 100), glazed) {
        viewModel.onToggleSide(203)

        assertEquals(mapOf(203L to SeasoningUi(Seasoning.GLAZED, 400, "Honey glaze", 203)), ready.sideSeasonings)
        assertEquals(mapOf(203L to 400L), ready.composed?.sideSeasoningIds)
        assertNull(ready.seasoning)

        viewModel.onOpenSeasoningPicker(203)
        val picker = ready.seasoningPicker!!
        assertEquals(Seasoning.GLAZED, picker.kind)
        assertEquals(Protein.VEGETABLES, picker.protein)
        assertEquals(listOf(400L, 401L), picker.options.map { it.recipeId })

        viewModel.onChooseSeasoning(401)

        assertNull(ready.seasoningPicker)
        assertEquals(SeasoningUi(Seasoning.GLAZED, 401, "Maple glaze", 203), ready.sideSeasonings[203])
        assertEquals(mapOf(203L to 401L), ready.composed?.sideSeasoningIds)
        assertTrue("Basil" in ready.combined!!.missing)
    }

    @Test
    fun `None this time leaves a side's glaze out, and taking the side off drops it`() = runWithState(ComposeMeal(tonight, mainId = 100), glazed) {
        viewModel.onToggleSide(203)
        viewModel.onOpenSeasoningPicker(203)
        viewModel.onChooseSeasoning(null)

        assertEquals(SeasoningUi(Seasoning.GLAZED, null, null, 203, noneChosen = true), ready.sideSeasonings[203])
        assertEquals(emptyMap<Long, Long>(), ready.composed?.sideSeasoningIds)

        viewModel.onToggleSide(203)
        assertTrue(ready.sideSeasonings.isEmpty())
        // Back on, it starts from the default again.
        viewModel.onToggleSide(203)
        assertEquals(400L, ready.sideSeasonings[203]?.selectedId)
    }

    // ---- Portions and the combined bucket (AC5) ----

    @Test
    fun `the bucket follows the portions`() = runWithState(ComposeMeal(tonight, mainId = 100)) {
        assertEquals(2, ready.portions)
        assertEquals(Bucket.READY, ready.combined?.bucket)

        viewModel.onPortionsChange(6)

        assertEquals(6, ready.portions)
        assertEquals(6, ready.composed?.portions)
        assertEquals(CombinedBucketUi(Bucket.NEEDS_SHOPPING, listOf("Cheese", "Onion", "Pasta", "Tomato")), ready.combined)
    }

    @Test
    fun `portions set by hand stick when the main changes`() {
        fakePlan.defaultPortions = { _, _ -> 4 }
        runWithState(ComposeMeal(tonight, mainId = 100)) {
            assertEquals(4, ready.portions)
            viewModel.onPortionsChange(3)
            viewModel.onPickMain(101)
            assertEquals(3, ready.portions)
        }
    }

    @Test
    fun `portions stay within bounds`() = runWithState(ComposeMeal(tonight, mainId = 100)) {
        viewModel.onPortionsChange(0)
        assertEquals(1, ready.portions)
        viewModel.onPortionsChange(500)
        assertEquals(ComposeMealViewModel.MAX_PORTIONS, ready.portions)
    }

    @Test
    fun `a kitchen change recomputes the combined bucket`() = runWithState(ComposeMeal(tonight, mainId = 100)) {
        assertEquals(Bucket.READY, ready.combined?.bucket)

        kitchen.state.value = state(inventory = inventory.filterNot { it.ingredientId == tomato.id })

        assertEquals(CombinedBucketUi(Bucket.ALMOST, listOf("Tomato")), ready.combined)
    }

    // ---- Cook now and Eat at (#394) ----

    private val fivePm: Instant = TODAY.atTime(17, 0).toInstant(ZoneOffset.UTC)

    @Test
    fun `cook now comes from the route`() {
        runWithState(ComposeMeal(cookNow = true)) { assertTrue(ready.cookNow) }
    }

    @Test
    fun `the usual compose isn't cooking now`() = runWithState { assertFalse(ready.cookNow) }

    @Test
    fun `eat at shows once a side is picked, Now by default`() = runWithState(ComposeMeal(cookNow = true, mainId = 100)) {
        assertFalse(ready.eatAtShown)
        assertNull(viewModel.eatAtInstant())

        viewModel.onToggleSide(200)

        assertTrue(ready.eatAtShown)
        assertEquals(EatAt.Now, ready.eatAt)
        assertEquals(fivePm, viewModel.eatAtInstant())
    }

    @Test
    fun `in 1 hour is an hour from when cooking starts`() = runWithState(ComposeMeal(cookNow = true, mainId = 100)) {
        viewModel.onToggleSide(200)
        assertTrue(viewModel.onEatAtChange(EatAt.InAnHour))

        assertEquals(EatAt.InAnHour, ready.eatAt)
        assertEquals(fivePm.plusSeconds(3600), viewModel.eatAtInstant())
    }

    @Test
    fun `a time later today is eaten at today`() = runWithState(ComposeMeal(cookNow = true, mainId = 100)) {
        viewModel.onToggleSide(200)
        assertTrue(viewModel.onEatAtChange(EatAt.At(LocalTime.of(19, 30))))

        assertEquals(EatAt.At(LocalTime.of(19, 30)), ready.eatAt)
        assertEquals(TODAY.atTime(19, 30).toInstant(ZoneOffset.UTC), viewModel.eatAtInstant())
    }

    @Test
    fun `a time that isn't later today is refused`() = runWithState(ComposeMeal(cookNow = true, mainId = 100)) {
        viewModel.onToggleSide(200)
        viewModel.onEatAtChange(EatAt.InAnHour)

        assertFalse(viewModel.onEatAtChange(EatAt.At(LocalTime.of(17, 0))))
        assertFalse(viewModel.onEatAtChange(EatAt.At(LocalTime.of(9, 0))))

        assertEquals(EatAt.InAnHour, ready.eatAt)
    }

    @Test
    fun `taking the last side off drops the eat time`() = runWithState(ComposeMeal(cookNow = true, mainId = 100)) {
        viewModel.onToggleSide(200)
        viewModel.onEatAtChange(EatAt.InAnHour)
        viewModel.onToggleSide(200)

        assertFalse(ready.eatAtShown)
        assertNull(viewModel.eatAtInstant())
    }

    @Test
    fun `the cook now sheet opens and closes, only with a side`() = runWithState(ComposeMeal(tonight, mainId = 100)) {
        viewModel.onOpenEatAtSheet()
        assertFalse(ready.eatAtSheetOpen)

        viewModel.onToggleSide(200)
        assertTrue(ready.eatAtSheetOpen)

        viewModel.onDismissEatAtSheet()
        assertFalse(ready.eatAtSheetOpen)
    }
}
