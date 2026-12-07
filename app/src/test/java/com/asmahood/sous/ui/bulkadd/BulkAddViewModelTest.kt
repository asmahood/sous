package com.asmahood.sous.ui.bulkadd

import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.inventory.AddItemsResult
import com.asmahood.sous.data.inventory.AddProblem
import com.asmahood.sous.data.inventory.AddQuantity
import com.asmahood.sous.data.inventory.InventoryAdd
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.ui.bulkadd.BulkAddFixtures.flour
import com.asmahood.sous.ui.bulkadd.BulkAddFixtures.garlic
import com.asmahood.sous.ui.bulkadd.BulkAddFixtures.lime
import com.asmahood.sous.ui.bulkadd.BulkAddFixtures.milk
import com.asmahood.sous.ui.bulkadd.BulkAddFixtures.pantry
import com.asmahood.sous.ui.bulkadd.BulkAddFixtures.produce
import com.asmahood.sous.ui.bulkadd.BulkAddFixtures.rice
import com.asmahood.sous.ui.bulkadd.BulkAddFixtures.salt
import com.asmahood.sous.ui.catalog.CategoryFilter
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.kitchen.FakeInventoryRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BulkAddViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val catalog = FakeCatalogRepository()
    private val inventory = FakeInventoryRepository()
    private val savedStateHandle = SavedStateHandle()

    @Before
    fun setUp() {
        catalog.catalog.value = BulkAddFixtures.catalog
        catalog.aliases.value = mapOf(garlic.id to listOf("garlic bulb"))
    }

    /** A view model whose ui state is collected for the rest of the test. */
    private fun TestScope.viewModel(handle: SavedStateHandle = savedStateHandle): BulkAddViewModel {
        val viewModel = BulkAddViewModel(handle, catalog, inventory)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
        return viewModel
    }

    private fun TestScope.messages(viewModel: BulkAddViewModel): List<BulkAddMessage> {
        val received = mutableListOf<BulkAddMessage>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.messages.toList(received) }
        return received
    }

    private val BulkAddViewModel.sections get() = (uiState.value.content as BulkAddContent.Browse).sections

    private fun BulkAddViewModel.row(id: Long): BulkAddRow = when (val content = uiState.value.content) {
        is BulkAddContent.Browse -> content.sections.flatMap { it.rows }
        is BulkAddContent.Results -> content.rows
    }.single { it.id == id }

    // ---- Browse and search ---------------------------------------------------------------------

    @Test
    fun `browses the catalog by category with nothing ticked`() = runTest {
        val vm = viewModel()

        val state = vm.uiState.value
        assertTrue(state.isLoaded)
        assertEquals(listOf(CategoryFilter(produce.id, produce.name), CategoryFilter(pantry.id, pantry.name)), state.categories)
        assertEquals(listOf("Produce", "Grains & Baking"), vm.sections.map { it.categoryName })
        assertEquals(listOf("Garlic", "Lime", "Milk"), vm.sections[0].rows.map { it.name })
        assertEquals(listOf("garlic bulb"), vm.row(garlic.id).aliases)
        assertTrue(vm.sections.flatMap { it.rows }.all { it.tick == null })
        assertEquals(0, state.tickedCount)
        assertFalse(state.canAdd)
    }

    @Test
    fun `a category filter shows only that category`() = runTest {
        val vm = viewModel()

        vm.onCategorySelected(pantry.id)
        assertEquals(listOf("Grains & Baking"), vm.sections.map { it.categoryName })

        vm.onCategorySelected(pantry.id)
        assertEquals(2, vm.sections.size)
    }

    @Test
    fun `search lists matches and keeps ticks`() = runTest {
        val vm = viewModel()
        vm.onToggle(salt.id)

        vm.onQueryChange("  sa ")

        val content = vm.uiState.value.content as BulkAddContent.Results
        assertEquals("sa", content.query)
        assertEquals(listOf("Salt"), content.rows.map { it.name })
        assertEquals(BulkAddTick.Full, content.rows.single().tick)

        vm.onToggle(rice.id)
        vm.onQueryChange("")
        assertEquals(BulkAddTick.Full, vm.row(salt.id).tick)
        assertEquals(2, vm.uiState.value.tickedCount)
    }

    // ---- Ticks and steppers --------------------------------------------------------------------

    @Test
    fun `a ticked level ingredient is Full`() = runTest {
        val vm = viewModel()

        vm.onToggle(flour.id)

        assertEquals(BulkAddTick.Full, vm.row(flour.id).tick)
        assertEquals(1, vm.uiState.value.tickedCount)
        assertEquals(1, vm.sections[1].tickedCount)
        assertEquals(0, vm.sections[0].tickedCount)
        assertTrue(vm.uiState.value.canAdd)
    }

    @Test
    fun `a ticked exact ingredient starts at one step of its base unit`() = runTest {
        val vm = viewModel()

        vm.onToggle(garlic.id)
        vm.onToggle(lime.id)
        vm.onToggle(milk.id)
        vm.onToggle(rice.id)

        assertEquals(BulkAddTick.Amount("1 bulb", canDecrease = false), vm.row(garlic.id).tick)
        assertEquals(BulkAddTick.Amount("1", canDecrease = false), vm.row(lime.id).tick)
        assertEquals(BulkAddTick.Amount("100 ml", canDecrease = false), vm.row(milk.id).tick)
        assertEquals(BulkAddTick.Amount("100 g", canDecrease = false), vm.row(rice.id).tick)
    }

    @Test
    fun `the stepper moves a step at a time and not below one step`() = runTest {
        val vm = viewModel()
        vm.onToggle(rice.id)
        vm.onToggle(garlic.id)

        repeat(3) { vm.onIncrease(rice.id) }
        vm.onIncrease(garlic.id)
        assertEquals(BulkAddTick.Amount("400 g", canDecrease = true), vm.row(rice.id).tick)
        assertEquals(BulkAddTick.Amount("2 bulb", canDecrease = true), vm.row(garlic.id).tick)

        repeat(5) { vm.onDecrease(rice.id) }
        assertEquals(BulkAddTick.Amount("100 g", canDecrease = false), vm.row(rice.id).tick)

        repeat(9) { vm.onIncrease(rice.id) }
        assertEquals(BulkAddTick.Amount("1 kg", canDecrease = true), vm.row(rice.id).tick)
    }

    @Test
    fun `the stepper ignores unticked ingredients`() = runTest {
        val vm = viewModel()

        vm.onIncrease(rice.id)

        assertNull(vm.row(rice.id).tick)
    }

    @Test
    fun `unticking forgets the amount`() = runTest {
        val vm = viewModel()
        vm.onToggle(rice.id)
        vm.onIncrease(rice.id)

        vm.onToggle(rice.id)
        assertNull(vm.row(rice.id).tick)
        assertEquals(0, vm.uiState.value.tickedCount)

        vm.onToggle(rice.id)
        assertEquals(BulkAddTick.Amount("100 g", canDecrease = false), vm.row(rice.id).tick)
    }

    @Test
    fun `ticks survive process death`() = runTest {
        val vm = viewModel()
        vm.onToggle(salt.id)
        vm.onToggle(rice.id)
        vm.onIncrease(rice.id)

        val restored = viewModel(SavedStateHandle(savedStateHandle.keys().associateWith { savedStateHandle.get<Any>(it) }))

        assertEquals(BulkAddTick.Full, restored.row(salt.id).tick)
        assertEquals(BulkAddTick.Amount("200 g", canDecrease = true), restored.row(rice.id).tick)
        assertEquals(2, restored.uiState.value.tickedCount)
    }

    @Test
    fun `a ticked ingredient that leaves the catalog no longer counts`() = runTest {
        val vm = viewModel()
        vm.onToggle(salt.id)
        vm.onToggle(rice.id)

        catalog.catalog.value = BulkAddFixtures.catalog.map { group -> group.copy(ingredients = group.ingredients - salt) }

        assertEquals(1, vm.uiState.value.tickedCount)
        assertEquals(listOf(rice.id), vm.picks().map { it.ingredientId })
    }

    // ---- Starter staples -----------------------------------------------------------------------

    @Test
    fun `starter staples ticks the staples in the catalog and skips missing ones`() = runTest {
        val vm = viewModel()
        val messages = messages(vm)

        vm.onStarterStaples()

        // Flour, rice and salt are staples; garlic and milk have seed keys that aren't.
        assertEquals(listOf(flour.id, salt.id, rice.id), vm.picks().map { it.ingredientId })
        assertEquals(BulkAddTick.Amount("100 g", canDecrease = false), vm.row(rice.id).tick)
        assertEquals(listOf<BulkAddMessage>(BulkAddMessage.StaplesTicked(3)), messages)
    }

    @Test
    fun `starter staples keeps existing ticks and amounts`() = runTest {
        val vm = viewModel()
        val messages = messages(vm)
        vm.onToggle(garlic.id)
        vm.onToggle(rice.id)
        vm.onIncrease(rice.id)

        vm.onStarterStaples()
        vm.onStarterStaples()

        assertEquals(4, vm.uiState.value.tickedCount)
        assertEquals(BulkAddTick.Amount("200 g", canDecrease = true), vm.row(rice.id).tick)
        assertEquals(listOf(BulkAddMessage.StaplesTicked(2), BulkAddMessage.StaplesTicked(0)), messages)
    }

    // ---- Picks and adding ----------------------------------------------------------------------

    @Test
    fun `picks are in catalog order with Full levels and base-unit amounts`() = runTest {
        val vm = viewModel()
        vm.onToggle(rice.id)
        vm.onToggle(salt.id)
        vm.onToggle(milk.id)
        vm.onToggle(lime.id)
        vm.onToggle(garlic.id)
        vm.onIncrease(garlic.id)

        assertEquals(
            listOf(
                BulkAddPick(garlic.id, AddQuantity.Exact(2.0, "bulb")),
                BulkAddPick(lime.id, AddQuantity.Exact(1.0, null)),
                BulkAddPick(milk.id, AddQuantity.Exact(100.0, "ml")),
                BulkAddPick(salt.id, AddQuantity.AtLevel(Level.FULL)),
                BulkAddPick(rice.id, AddQuantity.Exact(100.0, "g")),
            ),
            vm.picks(),
        )
    }

    @Test
    fun `add saves every pick at its usual location in one call`() = runTest {
        val vm = viewModel()
        vm.onToggle(milk.id)
        vm.onToggle(salt.id)

        vm.add()

        assertEquals(
            listOf(
                listOf(
                    InventoryAdd(milk.id, Location.FRIDGE, AddQuantity.Exact(100.0, "ml")),
                    InventoryAdd(salt.id, Location.PANTRY, AddQuantity.AtLevel(Level.FULL)),
                ),
            ),
            inventory.batches,
        )
        assertEquals(2, vm.uiState.value.savedCount)
        assertFalse(vm.uiState.value.canAdd)

        vm.add()
        assertEquals(1, inventory.batches.size)
    }

    @Test
    fun `add does nothing with nothing ticked`() = runTest {
        val vm = viewModel()

        vm.add()

        assertTrue(inventory.batches.isEmpty())
    }

    @Test
    fun `a problem names the ingredients and keeps the ticks`() = runTest {
        val vm = viewModel()
        val messages = messages(vm)
        vm.onToggle(garlic.id)
        vm.onToggle(milk.id)
        vm.onToggle(salt.id)
        inventory.onAddItems = {
            AddItemsResult.Invalid(mapOf(2 to AddProblem.NeedsUseBy(Location.PANTRY), 1 to AddProblem.NeedsUseBy(Location.FRIDGE)))
        }

        vm.add()

        assertEquals(listOf<BulkAddMessage>(BulkAddMessage.CantAdd(listOf("Milk", "Salt"))), messages)
        assertNull(vm.uiState.value.savedCount)
        assertFalse(vm.uiState.value.isSaving)
        assertEquals(3, vm.uiState.value.tickedCount)
        assertTrue(vm.uiState.value.canAdd)
    }

    @Test
    fun `a failed save says so and keeps the ticks`() = runTest {
        val vm = viewModel()
        val messages = messages(vm)
        vm.onToggle(salt.id)
        inventory.onAddItems = { throw SQLiteException("disk full") }

        vm.add()

        assertEquals(listOf<BulkAddMessage>(BulkAddMessage.SaveFailed), messages)
        assertNull(vm.uiState.value.savedCount)
        assertEquals(1, vm.uiState.value.tickedCount)
    }
}
