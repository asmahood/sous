package com.asmahood.sous.ui.today

import app.cash.turbine.test
import com.asmahood.sous.engine.score.ScoredRecipe
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.recipes.NutritionFilter
import com.asmahood.sous.ui.recipes.GroceryAddMessage
import com.asmahood.sous.engine.snapshot.RecipeLine
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.engine.scaling.ScaledLine
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.LineMatch
import com.asmahood.sous.data.grocery.GroceryNeed
import com.asmahood.sous.data.grocery.FakeGroceryAdds
import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.inventory.UseSoonCount
import com.asmahood.sous.data.inventory.UseSoonItem
import com.asmahood.sous.data.inventory.UseSoonList
import com.asmahood.sous.data.inventory.UseSoonQuantity
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.kitchen.MutableClock
import com.asmahood.sous.ui.plan.FakePlanRepository
import java.time.ZoneOffset
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.data.note.FakeCookNoteRepository
import com.asmahood.sous.data.rating.RateResult
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.match.TonightCaveat
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.data.inventory.CategoryRef
import com.asmahood.sous.data.inventory.InventoryBatch
import com.asmahood.sous.data.inventory.InventoryEntry
import com.asmahood.sous.data.inventory.Stock
import com.asmahood.sous.data.inventory.AdjustResult
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.ui.components.UndoableAction
import com.asmahood.sous.ui.kitchen.AdjustAction
import com.asmahood.sous.ui.kitchen.AdjustDone
import com.asmahood.sous.ui.kitchen.FakeInventoryRepository
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import com.asmahood.sous.ui.kitchen.UndoProblem
import com.asmahood.sous.ui.kitchen.UseByDisplay
import com.asmahood.sous.ui.usesoon.UseSoonSummary
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class TodayViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeKitchenStateRepository()
    private val saved = SavedStateHandle()
    private val today = LocalDate.of(2026, 12, 8)
    private val days = MutableStateFlow(today)
    private val fakeInventory = FakeInventoryRepository()
    private val settings = FakeSettingsRepository()
    private val fakeRatings = FakeRatingRepository()
    private val fakePlan = FakePlanRepository()
    private val fakeRollover = FakeDayRollover()
    private val fakeGroceryAdds = FakeGroceryAdds()
    private val fakeNotes = FakeCookNoteRepository()

    /** The fakes, once the work queued so far has run: what they recorded after the last call. */
    private val savedStateHandle get() = settle().let { saved }
    private val inventory get() = settle().let { fakeInventory }
    private val ratings get() = settle().let { fakeRatings }
    private val plan get() = settle().let { fakePlan }
    private val rollover get() = settle().let { fakeRollover }
    private val groceryAdds get() = settle().let { fakeGroceryAdds }
    private val notes get() = settle().let { fakeNotes }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    // After dinner time, so the Tonight card has no switch to wait for (its own tests cover that).
    private val clock = MutableClock(today.atTime(20, 0).toInstant(ZoneOffset.UTC))
    private val subject by lazy { TodayViewModel(repository, saved, fakeInventory, DayTicker { days }, settings, fakeRatings, mainDispatcherRule.dispatcher, fakePlan, clock, fakeRollover, fakeGroceryAdds, fakeNotes) }

    /**
     * The ViewModel, once the work queued so far has run (its own start-up included, the first
     * time). Its actions read its own state, so each call and each read sees what the last one
     * did, as it would on the main thread.
     */
    private val viewModel get() = subject.also { settle() }

    /**
     * Runs [block] with the state flows subscribed. Unless [cardsLoaded] is false, the rating, Use
     * soon and Leftovers cards have loaded empty first (the list waits for them); tests can emit more.
     */
    private fun runWithState(cardsLoaded: Boolean = true, block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        if (cardsLoaded) {
            emitUseSoon(emptyList())
            emitInventory()
            fakeRatings.unratedMeals.emit(emptyList())
        }
        val collectors = listOf(
            launch { subject.uiState.collect {} },
            launch { subject.useSoon.collect {} },
            launch { subject.leftovers.collect {} },
            launch { subject.rating.collect {} },
        )
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collectors.forEach { it.cancel() }
        }
    }

    private val loaded get() = viewModel.uiState.value as TodayUiState.Loaded

    private fun TodayUiState.Loaded.section(bucket: Bucket) = sections.single { it.bucket == bucket }

    private fun TodayUiState.Loaded.names(bucket: Bucket) = section(bucket).cards.map { it.name }

    private val chicken = recipe(1, "Garlic chicken", RecipeType.MAIN)
    private val salmon = recipe(2, "Salmon", RecipeType.MAIN)
    private val rice = recipe(3, "Rice", RecipeType.SIDE)
    private val beans = recipe(4, "Baked beans", RecipeType.SIDE)
    private val rub = recipe(5, "Smoky rub", RecipeType.SPICE_RUB)

    @Test
    fun `loading until the kitchen state is computed`() = runWithState {
        assertEquals(TodayUiState.Loading, viewModel.uiState.value)
    }

    @Test
    fun `the list waits for the cards above it, so they all arrive together`() = runWithState(cardsLoaded = false) {
        repository.state.value = kitchenState(listOf(suggestion(chicken)))
        assertEquals(TodayUiState.Loading, viewModel.uiState.value)

        emitUseSoon(listOf(due(1, "Chicken", today)))
        assertEquals(TodayUiState.Loading, viewModel.uiState.value)

        emitInventory(leftover(2, "Chili", 3.0, today.plusDays(1)))
        assertEquals(TodayUiState.Loading, viewModel.uiState.value)

        ratings.unratedMeals.emit(listOf(unratedMeal(7, rateableDish(70, "Chili"))))

        assertEquals(listOf("Garlic chicken"), loaded.names(Bucket.READY))
        assertEquals(1, viewModel.useSoon.value?.count?.useSoon)
        assertEquals(listOf("Chili"), viewModel.leftovers.value.map { it.name })
        assertEquals(7L, viewModel.rating.value?.mealId)
    }

    @Test
    fun `the list loads before anything subscribes, so Today's first frame can show it`() = runTest(mainDispatcherRule.dispatcher) {
        repository.state.value = kitchenState(listOf(suggestion(chicken)))
        emitUseSoon(emptyList())
        emitInventory()
        ratings.unratedMeals.emit(listOf(unratedMeal(7, rateableDish(70, "Chili"))))

        assertEquals(listOf("Garlic chicken"), loaded.names(Bucket.READY))
        assertEquals(7L, viewModel.rating.value?.mealId)
    }

    @Test
    fun `no recipes also waits for the cards`() = runWithState(cardsLoaded = false) {
        repository.state.value = kitchenState(emptyList())
        emitInventory()
        ratings.unratedMeals.emit(emptyList())
        assertEquals(TodayUiState.Loading, viewModel.uiState.value)

        emitUseSoon(emptyList())

        assertEquals(TodayUiState.NoRecipes, viewModel.uiState.value)
    }

    @Test
    fun `no mains or sides is no recipes, even with a rub`() = runWithState {
        repository.state.value = kitchenState(emptyList(), others = listOf(rub))

        assertEquals(TodayUiState.NoRecipes, viewModel.uiState.value)
    }

    @Test
    fun `mains by default`() = runWithState {
        repository.state.value = kitchenState(listOf(suggestion(chicken), suggestion(rice), suggestion(salmon)))

        assertEquals(RecipeTypeFilter.MAINS, loaded.filter)
        assertEquals(listOf("Garlic chicken", "Salmon"), loaded.names(Bucket.READY))
    }

    @Test
    fun `sides and all switch what's shown`() = runWithState {
        repository.state.value = kitchenState(listOf(suggestion(chicken), suggestion(rice), suggestion(salmon)))

        viewModel.onFilter(RecipeTypeFilter.SIDES)
        assertEquals(listOf("Rice"), loaded.names(Bucket.READY))

        viewModel.onFilter(RecipeTypeFilter.ALL)
        assertEquals(listOf("Garlic chicken", "Rice", "Salmon"), loaded.names(Bucket.READY))
    }

    @Test
    fun `the switch survives a new view model`() {
        TodayViewModel(repository, savedStateHandle, inventory, DayTicker { days }, settings, ratings, mainDispatcherRule.dispatcher, plan, clock, rollover, groceryAdds, notes).onFilter(RecipeTypeFilter.SIDES)

        assertEquals(RecipeTypeFilter.SIDES, savedStateHandle.get<RecipeTypeFilter>(TodayViewModel.KEY_FILTER))
        repository.state.value = kitchenState(listOf(suggestion(chicken), suggestion(rice)))
        runWithState { assertEquals(listOf("Rice"), loaded.names(Bucket.READY)) }
    }

    @Test
    fun `suggestions split into the three buckets in ranked order`() = runWithState {
        repository.state.value = kitchenState(
            listOf(
                suggestion(salmon, Bucket.READY),
                suggestion(chicken, Bucket.READY),
                suggestion(recipe(6, "Chili"), Bucket.ALMOST),
                suggestion(recipe(7, "Stew"), Bucket.NEEDS_SHOPPING),
            ),
        )

        assertEquals(listOf(Bucket.READY, Bucket.ALMOST, Bucket.NEEDS_SHOPPING), loaded.sections.map { it.bucket })
        assertEquals(listOf("Salmon", "Garlic chicken"), loaded.names(Bucket.READY))
        assertEquals(listOf("Chili"), loaded.names(Bucket.ALMOST))
        assertEquals(listOf("Stew"), loaded.names(Bucket.NEEDS_SHOPPING))
    }

    @Test
    fun `an empty bucket is still a section, with no cards`() = runWithState {
        repository.state.value = kitchenState(listOf(suggestion(chicken, Bucket.READY)))

        val almost = loaded.section(Bucket.ALMOST)
        assertTrue(almost.cards.isEmpty())
        assertEquals(0, almost.total)
        assertFalse(almost.canExpand)
    }

    private fun almostMains(count: Int) = (1..count).map { suggestion(recipe(100L + it, "Main $it"), Bucket.ALMOST) }

    @Test
    fun `a section shows the top three, with the total`() = runWithState {
        repository.state.value = kitchenState(almostMains(5))

        val almost = loaded.section(Bucket.ALMOST)
        assertEquals(listOf("Main 1", "Main 2", "Main 3"), almost.cards.map { it.name })
        assertEquals(5, almost.total)
        assertTrue(almost.canExpand)
        assertFalse(almost.expanded)
    }

    @Test
    fun `exactly three can't expand`() = runWithState {
        repository.state.value = kitchenState(almostMains(3))

        assertFalse(loaded.section(Bucket.ALMOST).canExpand)
    }

    @Test
    fun `show all expands one section and toggling again collapses it`() = runWithState {
        repository.state.value = kitchenState(almostMains(5))

        viewModel.onToggleExpanded(Bucket.ALMOST)
        assertEquals(5, loaded.section(Bucket.ALMOST).cards.size)
        assertTrue(loaded.section(Bucket.ALMOST).expanded)
        assertFalse(loaded.section(Bucket.READY).expanded)

        viewModel.onToggleExpanded(Bucket.ALMOST)
        assertEquals(3, loaded.section(Bucket.ALMOST).cards.size)
    }

    @Test
    fun `changing the switch collapses expanded sections`() = runWithState {
        repository.state.value = kitchenState(almostMains(5))
        viewModel.onToggleExpanded(Bucket.ALMOST)

        viewModel.onFilter(RecipeTypeFilter.ALL)

        assertFalse(loaded.section(Bucket.ALMOST).expanded)
        assertEquals(3, loaded.section(Bucket.ALMOST).cards.size)
    }

    /** [suggestions], with chicken thigh making [chicken] High in iron and protein, ⚠ sodium. */
    private fun withChickenNutrition(suggestions: List<ScoredRecipe>): KitchenState {
        val thigh = ingredient(50, "Chicken thigh")
        val base = kitchenState(suggestions)
        return base.copy(
            snapshot = base.snapshot.copy(
                ingredients = listOf(thigh),
                recipeIngredients = listOf(RecipeIngredient(1, chicken.id, 1, "thigh", thigh.id, amount = 500.0, unit = "g")),
                ingredientNutrition = listOf(
                    IngredientNutrition(thigh.id, proteinG = 25.0, ironMg = 1.2, sodiumMg = 300.0, source = NutritionSource.SEED),
                ),
            ),
        )
    }

    @Test
    fun `no nutrition filter by default`() = runWithState {
        repository.state.value = kitchenState(listOf(suggestion(chicken)))

        assertEquals(NutritionFilter(), loaded.nutrition)
    }

    @Test
    fun `the nutrition filter narrows the suggestions`() = runWithState {
        repository.state.value = withChickenNutrition(listOf(suggestion(chicken), suggestion(salmon)))

        viewModel.onNutritionFilter(NutritionFilter(highIn = setOf(NutritionBadge.HIGH_PROTEIN)))
        assertEquals(NutritionFilter(highIn = setOf(NutritionBadge.HIGH_PROTEIN)), loaded.nutrition)
        assertEquals(listOf("Garlic chicken"), loaded.names(Bucket.READY))

        // An exclude leaves out the cautioned chicken but keeps salmon, which has no data.
        viewModel.onNutritionFilter(NutritionFilter(exclude = setOf(NutritionBadge.CAUTION_SODIUM)))
        assertEquals(listOf("Salmon"), loaded.names(Bucket.READY))

        viewModel.onNutritionFilter(NutritionFilter())
        assertEquals(listOf("Garlic chicken", "Salmon"), loaded.names(Bucket.READY))
    }

    @Test
    fun `the nutrition filter says when it hides every suggestion`() = runWithState {
        repository.state.value = kitchenState(listOf(suggestion(chicken)))

        viewModel.onNutritionFilter(NutritionFilter(highIn = setOf(NutritionBadge.HIGH_FIBRE)))

        assertTrue(loaded.hiddenByNutrition)
    }

    @Test
    fun `changing the nutrition filter collapses expanded sections`() = runWithState {
        repository.state.value = kitchenState(almostMains(5))
        viewModel.onToggleExpanded(Bucket.ALMOST)

        viewModel.onNutritionFilter(NutritionFilter(exclude = setOf(NutritionBadge.CAUTION_SUGARS)))

        assertFalse(loaded.section(Bucket.ALMOST).expanded)
        assertEquals(3, loaded.section(Bucket.ALMOST).cards.size)
    }

    @Test
    fun `setting the same nutrition filter again keeps sections expanded`() = runWithState {
        repository.state.value = kitchenState(almostMains(5))
        viewModel.onToggleExpanded(Bucket.ALMOST)

        viewModel.onNutritionFilter(NutritionFilter())

        assertTrue(loaded.section(Bucket.ALMOST).expanded)
    }

    @Test
    fun `the nutrition filter survives a new view model`() {
        val filter = NutritionFilter(highIn = setOf(NutritionBadge.HIGH_PROTEIN), exclude = setOf(NutritionBadge.CAUTION_SUGARS))
        TodayViewModel(repository, savedStateHandle, inventory, DayTicker { days }, settings, ratings, mainDispatcherRule.dispatcher, plan, clock, rollover, groceryAdds, notes)
            .onNutritionFilter(filter)

        repository.state.value = withChickenNutrition(listOf(suggestion(chicken), suggestion(salmon)))
        runWithState {
            assertEquals(filter, loaded.nutrition)
            assertEquals(listOf("Garlic chicken"), loaded.names(Bucket.READY))
        }
    }

    @Test
    fun `cards carry total time, photo and what's missing`() = runWithState {
        val lemon = ingredient(10, "lemon")
        val parsley = ingredient(11, "parsley")
        repository.state.value = kitchenState(
            listOf(
                suggestion(recipe(1, "Prep and cook", prepMinutes = 15, cookMinutes = 30, photoPath = "/p.jpg")),
                suggestion(recipe(2, "Cook only", cookMinutes = 20)),
                suggestion(recipe(3, "No times")),
                suggestion(recipe(4, "Risotto"), Bucket.ALMOST, missing = listOf(lemon, parsley)),
            ),
        )

        val ready = loaded.section(Bucket.READY).cards
        assertEquals(listOf(45, 20, null), ready.map { it.totalMinutes })
        assertEquals("/p.jpg", ready[0].photoPath)
        assertNull(ready[1].photoPath)
        val risotto = loaded.section(Bucket.ALMOST).cards.single()
        assertEquals(4L, risotto.recipeId)
        assertEquals(listOf("lemon", "parsley"), risotto.missing)
    }

    @Test
    fun `tonight caveats become card caveats`() = runWithState {
        repository.state.value = kitchenState(
            listOf(
                suggestion(
                    chicken,
                    caveats = listOf(
                        TonightCaveat.Thaw(listOf(ingredient(1, "chicken thighs"), ingredient(2, "peas"))),
                        TonightCaveat.MarinadeWontFit(marinateMinHours = 4.0, hoursUntilDinner = 2.5),
                    ),
                ),
            ),
        )

        assertEquals(
            listOf(CardCaveat.Thaw(listOf("chicken thighs", "peas")), CardCaveat.Marinade(4.0, 2.5)),
            loaded.section(Bucket.READY).cards.single().caveats,
        )
    }

    @Test
    fun `a frozen made-ahead batch is named after the thaw caveat's ingredients`() = runWithState {
        val rub = InventoryItem(
            id = 9, kind = InventoryKind.PREPARED, recipeId = 20, name = "Cajun rub",
            location = Location.FREEZER, level = Level.FULL, useBy = null, addedAt = Instant.EPOCH,
        )
        repository.state.value = kitchenState(
            listOf(suggestion(chicken, caveats = listOf(TonightCaveat.Thaw(listOf(ingredient(1, "chicken thighs")), madeAhead = rub)))),
        )

        assertEquals(listOf(CardCaveat.Thaw(listOf("chicken thighs", "Cajun rub"))), loaded.section(Bucket.READY).cards.single().caveats)
    }

    @Test
    fun `portions come from the kitchen state and follow its changes`() = runWithState {
        repository.state.value = kitchenState(listOf(suggestion(chicken)), portions = 4)
        assertEquals(4, loaded.portions)

        repository.state.value = kitchenState(listOf(suggestion(chicken)), portions = 6)
        assertEquals(6, loaded.portions)
    }

    // Use soon card

    private fun due(id: Long, name: String, useBy: LocalDate) = UseSoonItem(
        itemId = id,
        kind = InventoryKind.INGREDIENT,
        ingredientId = id,
        mealId = null,
        name = name,
        location = Location.FRIDGE,
        quantity = UseSoonQuantity.Amount(100.0, BaseUnit.GRAM, null),
        useBy = useBy,
        useByUserSet = false,
        openedAt = null,
    )

    private suspend fun emitUseSoon(useSoon: List<UseSoonItem>, past: List<UseSoonItem> = emptyList(), on: LocalDate = today) =
        inventory.useSoon(on).emit(UseSoonList(useSoon, past))

    @Test
    fun `no use soon card until the list loads`() = runWithState(cardsLoaded = false) {
        assertNull(viewModel.useSoon.value)
    }

    @Test
    fun `no use soon card when nothing needs using soon`() = runWithState {
        emitUseSoon(emptyList())

        assertNull(viewModel.useSoon.value)
    }

    @Test
    fun `the card counts both sections and names past use-by first`() = runWithState {
        emitUseSoon(
            useSoon = listOf(due(1, "Chicken", today), due(2, "Chili", today.plusDays(1))),
            past = listOf(due(3, "Spinach", today.minusDays(2))),
        )

        assertEquals(
            UseSoonSummary(UseSoonCount(useSoon = 2, pastUseBy = 1), listOf("Spinach", "Chicken", "Chili"), more = 0),
            viewModel.useSoon.value,
        )
    }

    @Test
    fun `the card names the first three distinct items and counts the rest`() = runWithState {
        emitUseSoon(
            useSoon = listOf(
                due(1, "Milk", today),
                due(2, "Milk", today),
                due(3, "Cream", today.plusDays(1)),
                due(4, "Peas", today.plusDays(1)),
                due(5, "Yogurt", today.plusDays(2)),
                due(6, "Ham", today.plusDays(2)),
            ),
        )

        val summary = viewModel.useSoon.value!!
        assertEquals(6, summary.count.useSoon)
        assertEquals(listOf("Milk", "Cream", "Peas"), summary.names)
        assertEquals(2, summary.more)
    }

    @Test
    fun `a new day asks for that day's list`() = runWithState {
        emitUseSoon(listOf(due(1, "Chicken", today)))
        val tomorrow = today.plusDays(1)
        emitUseSoon(emptyList(), past = listOf(due(1, "Chicken", today)), on = tomorrow)

        days.value = tomorrow

        assertEquals(listOf(today, tomorrow), inventory.useSoonDays)
        assertEquals(UseSoonCount(useSoon = 0, pastUseBy = 1), viewModel.useSoon.value?.count)
    }

    // Leftovers card

    private val now = Instant.parse("2026-12-08T12:00:00Z")

    private fun leftover(id: Long, name: String, portions: Double, useBy: LocalDate?) = InventoryEntry.Leftover(
        itemId = id,
        mealId = null,
        name = name,
        location = Location.FRIDGE,
        portions = portions,
        useBy = useBy,
        useByUserSet = false,
        addedAt = now,
        openedAt = null,
    )

    private fun milk(useBy: LocalDate) = InventoryEntry.Ingredient(
        ingredientId = 9,
        name = "Milk",
        category = CategoryRef(1, "Dairy", 1),
        location = Location.FRIDGE,
        baseUnit = BaseUnit.MILLILITRE,
        eachUnitName = null,
        stock = Stock.Amount(1000.0),
        batches = listOf(InventoryBatch(90, 1000.0, null, useBy, false, now, null, null)),
    )

    private suspend fun emitInventory(vararg entries: InventoryEntry) = inventory.inventory(null).emit(entries.toList())

    private fun display(useBy: LocalDate, on: LocalDate = today, window: Int = 2) =
        UseByDisplay(UseByStatus.of(useBy, on, window), UseByLabel.of(useBy, on)!!)

    @Test
    fun `no leftovers card until the inventory loads, or when there are none`() = runWithState(cardsLoaded = false) {
        assertEquals(emptyList<LeftoverLine>(), viewModel.leftovers.value)

        emitInventory(milk(today))

        assertEquals(emptyList<LeftoverLine>(), viewModel.leftovers.value)
        assertEquals(listOf<Location?>(null), inventory.requested)
    }

    @Test
    fun `leftovers list with portions and use-by, earliest first, then no use-by, then by name`() = runWithState {
        val tomorrow = today.plusDays(1)
        emitInventory(
            leftover(1, "Stock", 1.0, null),
            milk(today),
            leftover(2, "Soup", 1.5, today.plusDays(5)),
            leftover(3, "chili", 3.0, tomorrow),
            leftover(4, "Bolognese", 2.0, tomorrow),
            leftover(5, "Lasagne", 2.0, today.minusDays(1)),
        )

        assertEquals(
            listOf(
                LeftoverLine(5, "Lasagne", "2", display(today.minusDays(1)), portionsLeft = 2.0),
                LeftoverLine(4, "Bolognese", "2", display(tomorrow), portionsLeft = 2.0),
                LeftoverLine(3, "chili", "3", display(tomorrow), portionsLeft = 3.0),
                LeftoverLine(2, "Soup", "1½", display(today.plusDays(5)), portionsLeft = 1.5),
                LeftoverLine(1, "Stock", "1", null),
            ),
            viewModel.leftovers.value,
        )
        assertEquals(UseByLabel.Kind.TOMORROW, viewModel.leftovers.value[1].useBy?.label?.kind)
        assertEquals(UseByStatus.USE_SOON, viewModel.leftovers.value[1].useBy?.status)
        assertEquals(UseByStatus.EXPIRED, viewModel.leftovers.value[0].useBy?.status)
        assertEquals(UseByStatus.FINE, viewModel.leftovers.value[3].useBy?.status)
    }

    @Test
    fun `the use-soon window colours the use-by`() = runWithState {
        emitInventory(leftover(1, "Soup", 2.0, today.plusDays(5)))
        assertEquals(UseByStatus.FINE, viewModel.leftovers.value.single().useBy?.status)

        settings.setUseSoonWindowDays(5)

        assertEquals(UseByStatus.USE_SOON, viewModel.leftovers.value.single().useBy?.status)
    }

    @Test
    fun `leftovers follow the inventory and the day`() = runWithState {
        val tomorrow = today.plusDays(1)
        emitInventory(leftover(1, "Chili", 3.0, tomorrow))
        assertEquals(UseByLabel.Kind.TOMORROW, viewModel.leftovers.value.single().useBy?.label?.kind)

        days.value = tomorrow

        assertEquals(display(tomorrow, on = tomorrow), viewModel.leftovers.value.single().useBy)
        assertEquals(UseByLabel.Kind.TODAY, viewModel.leftovers.value.single().useBy?.label?.kind)

        emitInventory()

        assertEquals(emptyList<LeftoverLine>(), viewModel.leftovers.value)
    }

    // Eat a portion from the Leftovers card (#43 AC2)

    @Test
    fun `eat eats one portion and hands the change to the screen to offer for undo`() = runWithState {
        emitInventory(leftover(1, "Chili", 3.0, today.plusDays(1)))

        viewModel.onEat(1)

        assertEquals(listOf<FakeInventoryRepository.Adjust>(FakeInventoryRepository.Adjust.EatPortions(1, 1.0)), inventory.adjusts)
        assertEquals(TodayMessage.Ate(AdjustDone(AdjustAction.Ate("1", 1.0), "Chili", false, FakeInventoryRepository.ACTION_ID)), viewModel.messages.first())
        assertFalse(viewModel.busy)
    }

    @Test
    fun `eating the last portion is offered for undo, which undoes it`() = runWithState {
        emitInventory(leftover(1, "Chili", 1.0, today.plusDays(1)))
        inventory.onAdjust = { AdjustResult.Updated(it.itemId, removed = true, lowOnStock = false, actionId = "eat-1") }

        viewModel.onEat(1)
        val ate = viewModel.messages.first() as TodayMessage.Ate
        viewModel.onUndoable(UndoableAction("Ate 1 portion of chili", ate.done.actionId))
        viewModel.onUndo("eat-1")

        assertEquals(listOf("eat-1"), inventory.undos)
        assertNull(viewModel.undoAction)
    }

    @Test
    fun `eat with only half a portion left eats the half`() = runWithState {
        emitInventory(leftover(1, "Chili", 0.5, today.plusDays(1)))

        viewModel.onEat(1)

        assertEquals(listOf<FakeInventoryRepository.Adjust>(FakeInventoryRepository.Adjust.EatPortions(1, 0.5)), inventory.adjusts)
        assertEquals(TodayMessage.Ate(AdjustDone(AdjustAction.Ate("½", 0.5), "Chili", false, FakeInventoryRepository.ACTION_ID)), viewModel.messages.first())
    }

    @Test
    fun `eat ignores an item that isn't a listed leftover`() = runWithState {
        emitInventory(milk(today))

        viewModel.onEat(1)

        assertTrue(inventory.adjusts.isEmpty())
    }

    @Test
    fun `eating a leftover that's gone says so`() = runWithState {
        emitInventory(leftover(1, "Chili", 3.0, today.plusDays(1)))
        inventory.onAdjust = { AdjustResult.ItemNotFound }

        viewModel.onEat(1)

        assertEquals(TodayMessage.ItemGone, viewModel.messages.first())
    }

    @Test
    fun `a failed eat says so and allows another try`() = runWithState {
        emitInventory(leftover(1, "Chili", 3.0, today.plusDays(1)))
        inventory.onAdjust = { throw SQLiteException("disk full") }

        viewModel.onEat(1)

        assertEquals(TodayMessage.SaveFailed, viewModel.messages.first())
        assertFalse(viewModel.busy)
    }

    // Undo of a change returned from the item screen

    private val usedAll = UndoableAction("Used all chili", "action-1")

    @Test
    fun `a returned change is offered for undo and saved`() = runWithState {
        assertNull(viewModel.undoAction)

        viewModel.onUndoable(usedAll)

        assertEquals(usedAll, viewModel.undoAction)
        assertEquals(usedAll, TodayViewModel(repository, savedStateHandle, inventory, DayTicker { days }, settings, ratings, mainDispatcherRule.dispatcher, plan, clock, rollover, groceryAdds, notes).undoAction)
    }

    @Test
    fun `undo undoes the change and stops offering it`() = runWithState {
        viewModel.onUndoable(usedAll)

        viewModel.onUndo("action-1")

        assertEquals(listOf("action-1"), inventory.undos)
        assertNull(viewModel.undoAction)
        assertNull(savedStateHandle.get<String>(TodayViewModel.KEY_UNDO_ACTION_ID))
    }

    @Test
    fun `an undo that can't be done says why`() = runWithState {
        inventory.onUndo = { UndoResult.Superseded }
        viewModel.onUndoable(usedAll)

        viewModel.onUndo("action-1")

        assertEquals(TodayMessage.UndoFailed(UndoProblem.SUPERSEDED), viewModel.messages.first())
    }

    @Test
    fun `a dismissed undo is no longer offered`() = runWithState {
        viewModel.onUndoable(usedAll)

        viewModel.onUndoDismissed()

        assertNull(viewModel.undoAction)
        assertNull(TodayViewModel(repository, savedStateHandle, inventory, DayTicker { days }, settings, ratings, mainDispatcherRule.dispatcher, plan, clock, rollover, groceryAdds, notes).undoAction)
    }

    // The rating card (#44 AC1, AC3, AC4)

    private val chili = unratedMeal(7, rateableDish(70, "Chili"))
    private val roast = unratedMeal(
        8,
        rateableDish(80, "Roast chicken"),
        rateableDish(81, "Cajun rub", DishRole.SEASONING),
        rateableDish(82, "Roast potatoes", DishRole.SIDE),
        rateableDish(83, "Green beans", DishRole.SIDE),
    )

    @Test
    fun `no rating card until it loads, or when no meal waits for a rating`() = runWithState(cardsLoaded = false) {
        assertNull(viewModel.rating.value)

        ratings.unratedMeals.emit(emptyList())

        assertNull(viewModel.rating.value)
    }

    @Test
    fun `the card is the newest unrated meal only, and the next one follows when it goes`() = runWithState {
        ratings.unratedMeals.emit(listOf(roast, chili))
        assertEquals(8L, viewModel.rating.value?.mealId)

        ratings.unratedMeals.emit(listOf(chili))
        assertEquals(RatingCard(7, "Chili", RatingDish(70, "Chili"), emptyList(), noteRecipeId = 70), viewModel.rating.value)

        ratings.unratedMeals.emit(emptyList())
        assertNull(viewModel.rating.value)
    }

    @Test
    fun `the subject names the rub, which is rated as the pairing, and the sides wait to be expanded`() = runWithState {
        ratings.unratedMeals.emit(listOf(roast))

        assertEquals(
            RatingCard(
                mealId = 8,
                subject = "Roast chicken + Cajun rub",
                main = RatingDish(80, "Roast chicken"),
                sides = listOf(RatingDish(82, "Roast potatoes"), RatingDish(83, "Green beans")),
                pairing = RatingDish(81, "Roast chicken + Cajun rub"),
                noteRecipeId = 80,
            ),
            viewModel.rating.value,
        )
    }

    @Test
    fun `a meal of sides only is asked about its first side`() = runWithState {
        ratings.unratedMeals.emit(listOf(unratedMeal(9, rateableDish(90, "Rice", DishRole.SIDE), rateableDish(91, "Slaw", DishRole.SIDE))))

        assertEquals(RatingCard(9, "Rice", RatingDish(90, "Rice"), listOf(RatingDish(91, "Slaw")), noteRecipeId = 90), viewModel.rating.value)
    }

    @Test
    fun `the card's note goes nowhere once the main's recipe is deleted`() = runWithState {
        ratings.unratedMeals.emit(listOf(unratedMeal(7, rateableDish(70, "Chili").copy(recipeId = null))))

        assertNull(viewModel.rating.value?.noteRecipeId)
    }

    @Test
    fun `Add a note adds it to the recipe, linked to the meal, and says so`() = runWithState {
        ratings.unratedMeals.emit(listOf(chili))

        viewModel.onAddRatingNote(7, 70, "Chili", "Less cumin")

        assertEquals(TodayMessage.NoteAdded("Chili"), viewModel.messages.first())
        assertEquals(listOf(FakeCookNoteRepository.Added(70, "Less cumin", 7)), notes.added)
        // The card stays for its rating.
        assertEquals(7L, viewModel.rating.value?.mealId)
        assertTrue(ratings.rated.isEmpty())
    }

    @Test
    fun `a note that can't be saved says so`() = runWithState {
        notes.failing = true

        viewModel.onAddRatingNote(7, 70, "Chili", "Less cumin")

        assertEquals(TodayMessage.NoteFailed, viewModel.messages.first())
    }

    @Test
    fun `rate saves the given ratings`() = runWithState {
        ratings.unratedMeals.emit(listOf(roast))

        viewModel.onRate(8, mapOf(80L to Rating.UP, 83L to Rating.DOWN))

        assertEquals(listOf(8L to mapOf<Long, Rating?>(80L to Rating.UP, 83L to Rating.DOWN)), ratings.rated)
        assertFalse(viewModel.ratingBusy)
    }

    @Test
    fun `rating nothing saves nothing`() = runWithState {
        viewModel.onRate(8, emptyMap())

        assertTrue(ratings.rated.isEmpty())
    }

    @Test
    fun `dismiss closes the card and says it can be rated later`() = runWithState {
        viewModel.onDismissRating(7)

        assertEquals(listOf(7L), ratings.dismissed)
        assertEquals(TodayMessage.RatingDismissed, viewModel.messages.first())
    }

    @Test
    fun `a meal that's gone just leaves the card, with no message`() = runWithState {
        ratings.onSave = { RateResult.MealNotFound }

        viewModel.onDismissRating(7)
        viewModel.onRate(7, mapOf(70L to Rating.MEH))

        assertEquals(listOf(7L), ratings.dismissed)
        assertEquals(listOf(7L to mapOf<Long, Rating?>(70L to Rating.MEH)), ratings.rated)
        testScheduler.runCurrent()
        viewModel.messages.test { expectNoEvents() }
    }

    @Test
    fun `a failed rating says so and allows another try`() = runWithState {
        ratings.onSave = { throw SQLiteException("disk full") }

        viewModel.onRate(7, mapOf(70L to Rating.UP))

        assertEquals(TodayMessage.SaveFailed, viewModel.messages.first())
        assertFalse(viewModel.ratingBusy)
    }

    @Test
    fun `a second tap while saving is ignored`() = runWithState {
        val gate = CompletableDeferred<RateResult>()
        ratings.onSave = { gate.await() }

        viewModel.onRate(7, mapOf(70L to Rating.UP))
        assertTrue(viewModel.ratingBusy)
        viewModel.onRate(7, mapOf(70L to Rating.DOWN))
        viewModel.onDismissRating(7)
        gate.complete(RateResult.Saved)

        assertEquals(listOf(7L to mapOf<Long, Rating?>(70L to Rating.UP)), ratings.rated)
        assertTrue(ratings.dismissed.isEmpty())
        assertFalse(viewModel.ratingBusy)
    }

    // ---- Add missing to list (#33) -----------------------------------------------------------------

    /** Chili, Almost: 800 g of kidney beans missing at the 4 portions suggestions are matched at. */
    private fun almostChili(): ScoredRecipe {
        val beans = ingredient(20, "Kidney beans")
        val line = RecipeLine(
            RecipeIngredient(recipeId = 6, position = 0, originalText = "400 g kidney beans", ingredientId = 20, amount = 400.0, unit = "g"),
            beans,
            LineAmount.Base(400.0, BaseUnit.GRAM),
        )
        val needed = LineAmount.Base(800.0, BaseUnit.GRAM)
        val scaled = ScaledLine(line, 800.0, "g", "800 g", approximate = false, base = needed, exactBase = needed)
        val base = suggestion(recipe(6, "Chili"), Bucket.ALMOST, missing = listOf(beans))
        return base.copy(match = base.match.copy(lines = listOf(LineMatch(scaled, LineStatus.Missing, false, false, emptyList()))))
    }

    @Test
    fun `an Almost card's Add missing to list puts what it needs on the list, offered for undo`() = runWithState {
        repository.state.value = kitchenState(listOf(almostChili()))

        viewModel.onAddMissingToList(6)

        assertEquals(
            listOf(FakeGroceryAdds.RecipeAdd(6, "Chili", listOf(GroceryNeed(20, 800.0, "g")))),
            groceryAdds.recipeAdds,
        )
        val offer = viewModel.groceryAdd.offer!!
        assertEquals(GroceryAddMessage.Missing("Chili", 1), offer.message)

        viewModel.groceryAdd.onUndo(offer.id)

        assertEquals(listOf(offer.add), groceryAdds.undone)
        assertNull(viewModel.groceryAdd.offer)
    }

    @Test
    fun `Add missing to list for a recipe no longer suggested does nothing`() = runWithState {
        repository.state.value = kitchenState(listOf(almostChili()))

        viewModel.onAddMissingToList(99)

        assertTrue(groceryAdds.recipeAdds.isEmpty())
        assertNull(viewModel.groceryAdd.offer)
    }

    @Test
    fun `a failed Add missing to list says so`() = runWithState {
        repository.state.value = kitchenState(listOf(almostChili()))
        groceryAdds.failing = true

        viewModel.onAddMissingToList(6)

        assertEquals(TodayMessage.GroceryFailed, viewModel.messages.first())
        assertNull(viewModel.groceryAdd.offer)
    }
}
