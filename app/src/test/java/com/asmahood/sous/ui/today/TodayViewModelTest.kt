package com.asmahood.sous.ui.today

import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.inventory.UseSoonCount
import com.asmahood.sous.data.inventory.UseSoonItem
import com.asmahood.sous.data.inventory.UseSoonList
import com.asmahood.sous.data.inventory.UseSoonQuantity
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.match.TonightCaveat
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.ui.kitchen.FakeInventoryRepository
import com.asmahood.sous.ui.usesoon.UseSoonSummary
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TodayViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeKitchenStateRepository()
    private val savedStateHandle = SavedStateHandle()
    private val today = LocalDate.of(2026, 12, 8)
    private val days = MutableStateFlow(today)
    private val inventory = FakeInventoryRepository()
    private val viewModel by lazy { TodayViewModel(repository, savedStateHandle, inventory, DayTicker { days }) }

    /** Runs [block] with the state flow subscribed. */
    private fun runWithState(block: suspend CoroutineScope.() -> Unit) = runTest {
        val collector = launch(mainDispatcherRule.dispatcher) { viewModel.uiState.collect {} }
        val useSoonCollector = launch(mainDispatcherRule.dispatcher) { viewModel.useSoon.collect {} }
        block()
        collector.cancel()
        useSoonCollector.cancel()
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
    fun `the switch survives a new view model`() = runTest {
        TodayViewModel(repository, savedStateHandle, inventory, DayTicker { days }).onFilter(RecipeTypeFilter.SIDES)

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
    fun `no use soon card until the list loads`() = runWithState {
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
}
