package com.asmahood.sous.ui.bulkadd

import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.data.inventory.AddItemsResult
import com.asmahood.sous.data.inventory.AddOutcome
import com.asmahood.sous.data.inventory.AddProblem
import com.asmahood.sous.data.inventory.AddQuantity
import com.asmahood.sous.data.inventory.InventoryAdd
import com.asmahood.sous.data.setup.FakeSetupRepository
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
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
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.properties.ReadOnlyProperty
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class BulkAddViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val fakeCatalog = FakeCatalogRepository()
    private val fakeInventory = FakeInventoryRepository()
    private val fakeSetup = FakeSetupRepository()

    /** The fakes, as they are once the work queued so far has run, as it would on the main thread. */
    private val catalog get() = settle().let { fakeCatalog }
    private val inventory get() = settle().let { fakeInventory }
    private val setup get() = settle().let { fakeSetup }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    /**
     * For a local `val x by settled(…)`: reads [value] once the work queued so far has run. A view
     * model's actions read its own state, so each call and each read sees what the last one did.
     */
    private fun <T> settled(value: T) = ReadOnlyProperty<Any?, T> { _, _ -> value.also { settle() } }
    private val savedStateHandle = SavedStateHandle()
    private val today = LocalDate.of(2026, 12, 7)
    private val clock = Clock.fixed(today.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)

    @Before
    fun setUp() {
        fakeCatalog.catalog.value = BulkAddFixtures.catalog
        fakeCatalog.aliases.value = mapOf(garlic.id to listOf("garlic bulb"))
    }

    /** A view model whose ui state is collected for the rest of the test. */
    private fun TestScope.viewModel(handle: SavedStateHandle = savedStateHandle): BulkAddViewModel {
        val viewModel = BulkAddViewModel(handle, fakeCatalog, fakeInventory, fakeSetup, clock)
        backgroundScope.launch { viewModel.uiState.collect {} }
        backgroundScope.launch { viewModel.reviewState.collect {} }
        return viewModel
    }

    private fun TestScope.reviewMessages(viewModel: BulkAddViewModel): List<BulkAddReviewMessage> {
        val received = mutableListOf<BulkAddReviewMessage>()
        backgroundScope.launch { viewModel.reviewMessages.toList(received) }
        return received
    }

    private fun BulkAddViewModel.reviewRow(id: Long): BulkAddReviewRow = reviewState.value.rows.single { it.ingredientId == id }

    private fun TestScope.messages(viewModel: BulkAddViewModel): List<BulkAddMessage> {
        val received = mutableListOf<BulkAddMessage>()
        backgroundScope.launch { viewModel.messages.toList(received) }
        return received
    }

    private val BulkAddViewModel.sections get() = (uiState.value.content as BulkAddContent.Browse).sections

    private fun BulkAddViewModel.row(id: Long): BulkAddRow = when (val content = uiState.value.content) {
        is BulkAddContent.Browse -> content.sections.flatMap { it.rows }
        is BulkAddContent.Results -> content.rows
    }.single { it.id == id }

    // ---- Browse and search ---------------------------------------------------------------------

    @Test
    fun `browses the catalog by category with nothing ticked`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())

        val state = vm.uiState.value
        assertTrue(state.isLoaded)
        assertEquals(listOf(CategoryFilter(produce.id, produce.name), CategoryFilter(pantry.id, pantry.name)), state.categories)
        assertEquals(listOf("Produce", "Grains & Baking"), vm.sections.map { it.categoryName })
        assertEquals(listOf("Garlic", "Lime", "Milk"), vm.sections[0].rows.map { it.name })
        assertEquals(listOf("garlic bulb"), vm.row(garlic.id).aliases)
        assertTrue(vm.sections.flatMap { it.rows }.all { it.tick == null })
        assertEquals(0, state.tickedCount)
        assertFalse(state.canReview)
    }

    @Test
    fun `a category filter shows only that category`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())

        vm.onCategorySelected(pantry.id)
        assertEquals(listOf("Grains & Baking"), vm.sections.map { it.categoryName })

        vm.onCategorySelected(pantry.id)
        assertEquals(2, vm.sections.size)
    }

    @Test
    fun `search lists matches and keeps ticks`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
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
    fun `a ticked level ingredient is Full`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())

        vm.onToggle(flour.id)

        assertEquals(BulkAddTick.Full, vm.row(flour.id).tick)
        assertEquals(1, vm.uiState.value.tickedCount)
        assertEquals(1, vm.sections[1].tickedCount)
        assertEquals(0, vm.sections[0].tickedCount)
        assertTrue(vm.uiState.value.canReview)
    }

    @Test
    fun `a ticked exact ingredient starts at one step of its base unit`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())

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
    fun `the stepper moves a step at a time and not below one step`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(rice.id)
        vm.onToggle(garlic.id)

        repeat(3) { vm.onIncrease(rice.id) }
        vm.onIncrease(garlic.id)
        assertEquals(BulkAddTick.Amount("400 g", canDecrease = true), vm.row(rice.id).tick)
        assertEquals(BulkAddTick.Amount("2 bulbs", canDecrease = true), vm.row(garlic.id).tick)

        repeat(5) { vm.onDecrease(rice.id) }
        assertEquals(BulkAddTick.Amount("100 g", canDecrease = false), vm.row(rice.id).tick)

        repeat(9) { vm.onIncrease(rice.id) }
        assertEquals(BulkAddTick.Amount("1 kg", canDecrease = true), vm.row(rice.id).tick)
    }

    @Test
    fun `the stepper ignores unticked ingredients`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())

        vm.onIncrease(rice.id)

        assertNull(vm.row(rice.id).tick)
    }

    @Test
    fun `unticking forgets the amount`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(rice.id)
        vm.onIncrease(rice.id)

        vm.onToggle(rice.id)
        assertNull(vm.row(rice.id).tick)
        assertEquals(0, vm.uiState.value.tickedCount)

        vm.onToggle(rice.id)
        assertEquals(BulkAddTick.Amount("100 g", canDecrease = false), vm.row(rice.id).tick)
    }

    @Test
    fun `ticks survive process death`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(salt.id)
        vm.onToggle(rice.id)
        vm.onIncrease(rice.id)

        val restored by settled(viewModel(SavedStateHandle(savedStateHandle.keys().associateWith { savedStateHandle.get<Any>(it) })))

        assertEquals(BulkAddTick.Full, restored.row(salt.id).tick)
        assertEquals(BulkAddTick.Amount("200 g", canDecrease = true), restored.row(rice.id).tick)
        assertEquals(2, restored.uiState.value.tickedCount)
    }

    @Test
    fun `a ticked ingredient that leaves the catalog no longer counts`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(salt.id)
        vm.onToggle(rice.id)

        catalog.catalog.value = BulkAddFixtures.catalog.map { group -> group.copy(ingredients = group.ingredients - salt) }

        assertEquals(1, vm.uiState.value.tickedCount)
        assertEquals(listOf(rice.id), vm.picks().map { it.ingredientId })
    }

    // ---- Starter staples -----------------------------------------------------------------------

    @Test
    fun `starter staples ticks the staples in the catalog and skips missing ones`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        val messages by settled(messages(vm))

        vm.onStarterStaples()

        // Flour, rice and salt are staples; garlic and milk have seed keys that aren't.
        assertEquals(listOf(flour.id, salt.id, rice.id), vm.picks().map { it.ingredientId })
        assertEquals(BulkAddTick.Amount("100 g", canDecrease = false), vm.row(rice.id).tick)
        assertEquals(listOf<BulkAddMessage>(BulkAddMessage.StaplesTicked(3)), messages)
    }

    @Test
    fun `starter staples keeps existing ticks and amounts`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        val messages by settled(messages(vm))
        vm.onToggle(garlic.id)
        vm.onToggle(rice.id)
        vm.onIncrease(rice.id)

        vm.onStarterStaples()
        vm.onStarterStaples()

        assertEquals(4, vm.uiState.value.tickedCount)
        assertEquals(BulkAddTick.Amount("200 g", canDecrease = true), vm.row(rice.id).tick)
        assertEquals(listOf(BulkAddMessage.StaplesTicked(2), BulkAddMessage.StaplesTicked(0)), messages)
    }

    // ---- First launch -----------------------------------------------------------------------

    private fun firstLaunchHandle() = SavedStateHandle(mapOf(BulkAddViewModel.KEY_FIRST_LAUNCH to true))

    @Test
    fun `opened from first launch, the starter staples start ticked`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel(firstLaunchHandle()))

        assertEquals(listOf(flour.id, salt.id, rice.id), vm.picks().map { it.ingredientId })
    }

    @Test
    fun `opened from first launch, staples are ticked once the seeded catalog arrives`() = runTest(mainDispatcherRule.dispatcher) {
        catalog.catalog.value = emptyList()
        val vm by settled(viewModel(firstLaunchHandle()))
        assertEquals(0, vm.uiState.value.tickedCount)

        catalog.catalog.value = BulkAddFixtures.catalog

        assertEquals(listOf(flour.id, salt.id, rice.id), vm.picks().map { it.ingredientId })
    }

    @Test
    fun `unticked staples stay unticked after process death`() = runTest(mainDispatcherRule.dispatcher) {
        val handle = firstLaunchHandle()
        val vm by settled(viewModel(handle))
        vm.onToggle(salt.id)

        val restored by settled(viewModel(SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })))

        assertEquals(listOf(flour.id, rice.id), restored.picks().map { it.ingredientId })
    }

    @Test
    fun `opened from the kitchen, nothing starts ticked`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())

        assertEquals(0, vm.uiState.value.tickedCount)
    }

    @Test
    fun `saving a first-launch bulk add completes setup`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel(firstLaunchHandle()))

        vm.saveAll()

        assertEquals(3, vm.reviewState.value.savedCount)
        assertTrue(setup.completed)
    }

    @Test
    fun `saving from the kitchen leaves setup alone`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(salt.id)

        vm.saveAll()

        assertEquals(1, vm.reviewState.value.savedCount)
        assertFalse(setup.completed)
    }

    @Test
    fun `a first-launch save that fails doesn't complete setup`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel(firstLaunchHandle()))
        inventory.onAddItems = { AddItemsResult.Invalid(mapOf(0 to AddProblem.NeedsUseBy(Location.PANTRY))) }

        vm.saveAll()

        assertNull(vm.reviewState.value.savedCount)
        assertFalse(setup.completed)
    }

    // ---- Picks and adding ----------------------------------------------------------------------

    @Test
    fun `picks are in catalog order with Full levels and base-unit amounts`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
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

    // ---- Review --------------------------------------------------------------------------------

    @Test
    fun `review lists the ticks in catalog order at their usual locations with their browse amounts`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(salt.id)
        vm.onToggle(milk.id)
        vm.onToggle(garlic.id)
        vm.onIncrease(garlic.id)
        vm.onToggle(lime.id)

        val state = vm.reviewState.value
        assertTrue(state.isLoaded)
        assertEquals(listOf("Garlic", "Lime", "Milk", "Salt"), state.rows.map { it.name })
        assertEquals(
            BulkAddReviewRow(
                garlic.id,
                "Garlic",
                isExact = true,
                location = Location.PANTRY,
                amount = "2",
                unit = "bulb",
                units = listOf("bulb"),
                baseUnitName = "bulb",
                estimatedUseBy = today.plusDays(365),
            ),
            vm.reviewRow(garlic.id),
        )
        assertEquals(listOf<String?>(null), vm.reviewRow(lime.id).units)
        assertEquals(Location.FRIDGE, vm.reviewRow(milk.id).location)
        assertEquals("100", vm.reviewRow(milk.id).amount)
        assertEquals("ml", vm.reviewRow(milk.id).unit)
        assertTrue("l" in vm.reviewRow(milk.id).units)
        assertEquals(
            BulkAddReviewRow(salt.id, "Salt", isExact = false, location = Location.PANTRY, estimatedUseBy = today.plusDays(365)),
            vm.reviewRow(salt.id),
        )
        assertTrue(state.canSave)
    }

    @Test
    fun `review offers the ingredient's own units`() = runTest(mainDispatcherRule.dispatcher) {
        catalog.details.value = mapOf(
            rice.id to IngredientDetail(rice, pantry, emptyList(), listOf(IngredientUnit(ingredientId = rice.id, unit = "cup of rice", factor = 185.0))),
        )
        val vm by settled(viewModel())
        vm.onToggle(rice.id)

        val units = vm.reviewRow(rice.id).units
        assertEquals("g", units.first())
        assertTrue("kg" in units)
        assertTrue("cup of rice" in units)
    }

    @Test
    fun `only one row's editor shows at a time`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(salt.id)
        vm.onToggle(rice.id)

        vm.onExpand(salt.id)
        assertTrue(vm.reviewRow(salt.id).expanded)
        vm.onExpand(rice.id)
        assertFalse(vm.reviewRow(salt.id).expanded)
        assertTrue(vm.reviewRow(rice.id).expanded)
        vm.onExpand(rice.id)
        assertFalse(vm.reviewRow(rice.id).expanded)
    }

    @Test
    fun `a location the ingredient isn't usually kept at needs a use-by date`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(rice.id)

        vm.onLocationChange(rice.id, Location.FREEZER)
        assertTrue(vm.reviewRow(rice.id).needsUseBy)
        assertEquals(ReviewProblem.NEEDS_USE_BY, vm.reviewRow(rice.id).problem)
        assertFalse(vm.reviewState.value.canSave)

        vm.onUseByChange(rice.id, today.plusDays(30))
        assertNull(vm.reviewRow(rice.id).problem)
        assertTrue(vm.reviewState.value.canSave)

        vm.saveAll()
        assertEquals(
            listOf(listOf(InventoryAdd(rice.id, Location.FREEZER, AddQuantity.Exact(100.0, "g"), useBy = today.plusDays(30)))),
            inventory.batches,
        )
    }

    @Test
    fun `a use-by picked over the estimate is saved, and Reset goes back to the estimate`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(rice.id)
        assertEquals(today.plusDays(365), vm.reviewRow(rice.id).estimatedUseBy)

        vm.onUseByChange(rice.id, today.plusDays(30))
        assertEquals(today.plusDays(30), vm.reviewRow(rice.id).toAdd().useBy)

        vm.onResetUseBy(rice.id)
        assertNull(vm.reviewRow(rice.id).useBy)
        vm.onUseByChange(rice.id, today.plusDays(40))
        vm.saveAll()
        assertEquals(
            listOf(listOf(InventoryAdd(rice.id, Location.PANTRY, AddQuantity.Exact(100.0, "g"), useBy = today.plusDays(40)))),
            inventory.batches,
        )
    }

    @Test
    fun `moving back to a usual location forgets the use-by date`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(rice.id)
        vm.onLocationChange(rice.id, Location.FREEZER)
        vm.onUseByChange(rice.id, today.plusDays(30))

        vm.onLocationChange(rice.id, Location.FRIDGE)

        val row = vm.reviewRow(rice.id)
        assertFalse(row.needsUseBy)
        assertNull(row.useBy)
        assertEquals(InventoryAdd(rice.id, Location.FRIDGE, AddQuantity.Exact(100.0, "g")), row.toAdd())
    }

    @Test
    fun `an edited amount and unit are saved and shown in browse until the stepper replaces them`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(rice.id)

        vm.onAmountChange(rice.id, "1,5x")
        vm.onUnitChange(rice.id, "kg")
        assertEquals("1,5", vm.reviewRow(rice.id).amount)
        assertEquals(BulkAddTick.Amount("1.5 kg", canDecrease = false), vm.row(rice.id).tick)
        assertEquals(AddQuantity.Exact(1.5, "kg"), vm.reviewRow(rice.id).toAdd().quantity)

        vm.onIncrease(rice.id)
        assertEquals(BulkAddTick.Amount("200 g", canDecrease = true), vm.row(rice.id).tick)
        assertEquals("200", vm.reviewRow(rice.id).amount)
        assertEquals("g", vm.reviewRow(rice.id).unit)
    }

    @Test
    fun `an amount that isn't a positive number stops Save all`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(rice.id)

        vm.onAmountChange(rice.id, "")

        assertEquals(ReviewProblem.AMOUNT, vm.reviewRow(rice.id).problem)
        assertFalse(vm.reviewState.value.canSave)
        vm.saveAll()
        assertTrue(inventory.batches.isEmpty())

        vm.onAmountChange(rice.id, "0")
        assertEquals(ReviewProblem.AMOUNT, vm.reviewRow(rice.id).problem)
    }

    @Test
    fun `a level can be changed`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(salt.id)

        vm.onLevelChange(salt.id, Level.LOW)

        assertEquals(Level.LOW, vm.reviewRow(salt.id).level)
        assertEquals(AddQuantity.AtLevel(Level.LOW), vm.reviewRow(salt.id).toAdd().quantity)
    }

    @Test
    fun `remove unticks the item, and unticking forgets its edits`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(salt.id)
        vm.onToggle(rice.id)
        vm.onLevelChange(salt.id, Level.LOW)
        vm.onLocationChange(rice.id, Location.FRIDGE)

        vm.onRemove(salt.id)
        assertEquals(listOf(rice.id), vm.reviewState.value.rows.map { it.ingredientId })
        assertNull(vm.row(salt.id).tick)
        assertEquals(1, vm.uiState.value.tickedCount)

        vm.onToggle(rice.id)
        vm.onToggle(rice.id)
        vm.onToggle(salt.id)
        assertEquals(Location.PANTRY, vm.reviewRow(rice.id).location)
        assertEquals(Level.FULL, vm.reviewRow(salt.id).level)
    }

    @Test
    fun `removing every item leaves nothing to save`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(salt.id)

        vm.onRemove(salt.id)

        assertTrue(vm.reviewState.value.rows.isEmpty())
        assertFalse(vm.reviewState.value.canSave)
    }

    @Test
    fun `review edits survive process death`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(rice.id)
        vm.onToggle(salt.id)
        vm.onAmountChange(rice.id, "2")
        vm.onUnitChange(rice.id, "kg")
        vm.onLocationChange(rice.id, Location.FREEZER)
        vm.onUseByChange(rice.id, today.plusDays(60))
        vm.onLevelChange(salt.id, Level.OUT)

        val restored by settled(viewModel(SavedStateHandle(savedStateHandle.keys().associateWith { savedStateHandle.get<Any>(it) })))

        assertEquals(vm.reviewState.value.rows, restored.reviewState.value.rows)
        assertEquals(today.plusDays(60), restored.reviewRow(rice.id).useBy)
    }

    // ---- Save all ------------------------------------------------------------------------------

    @Test
    fun `save all adds every row in one call`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(salt.id)
        vm.onToggle(milk.id)
        vm.onLevelChange(salt.id, Level.LOW)

        vm.saveAll()

        assertEquals(
            listOf(
                listOf(
                    InventoryAdd(milk.id, Location.FRIDGE, AddQuantity.Exact(100.0, "ml")),
                    InventoryAdd(salt.id, Location.PANTRY, AddQuantity.AtLevel(Level.LOW)),
                ),
            ),
            inventory.batches,
        )
        assertEquals(2, vm.reviewState.value.savedCount)
        assertFalse(vm.reviewState.value.canSave)

        vm.saveAll()
        assertEquals(1, inventory.batches.size)
    }

    @Test
    fun `save all does nothing with nothing ticked`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())

        vm.saveAll()

        assertTrue(inventory.batches.isEmpty())
    }

    @Test
    fun `a use-by the save asks for lands on its row`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(milk.id)
        vm.onToggle(salt.id)
        inventory.onAddItems = { AddItemsResult.Invalid(mapOf(1 to AddProblem.NeedsUseBy(Location.PANTRY))) }

        vm.saveAll()

        val row = vm.reviewRow(salt.id)
        assertTrue(row.needsUseBy)
        assertEquals(ReviewProblem.NEEDS_USE_BY, row.problem)
        assertTrue(row.expanded)
        assertNull(vm.reviewRow(milk.id).problem)
        assertFalse(vm.reviewState.value.isSaving)
        assertNull(vm.reviewState.value.savedCount)

        vm.onUseByChange(salt.id, today.plusDays(10))
        inventory.onAddItems = { AddItemsResult.Added(it.indices.map { i -> AddOutcome.NewBatch(i.toLong()) }, FakeInventoryRepository.ACTION_ID) }
        vm.saveAll()
        assertEquals(today.plusDays(10), inventory.batches.last()[1].useBy)
        assertEquals(2, vm.reviewState.value.savedCount)
    }

    @Test
    fun `a unit the save can't convert offers the ingredient's units now`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        vm.onToggle(rice.id)
        vm.onUnitChange(rice.id, "cup")
        catalog.details.value = mapOf(rice.id to IngredientDetail(rice, pantry, emptyList(), emptyList()))
        inventory.onAddItems = { AddItemsResult.Invalid(mapOf(0 to AddProblem.NeedsConversion("cup", rice.baseUnit))) }

        vm.saveAll()

        val row = vm.reviewRow(rice.id)
        assertEquals(ReviewProblem.CONVERSION, row.problem)
        assertEquals("g", row.unit)
        assertEquals("cup", row.unconvertibleUnit)
        assertTrue(row.expanded)

        vm.onUnitChange(rice.id, "kg")
        assertNull(vm.reviewRow(rice.id).problem)
    }

    @Test
    fun `an ingredient gone from the catalog is taken off the review`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        val messages by settled(reviewMessages(vm))
        vm.onToggle(rice.id)
        vm.onToggle(salt.id)
        inventory.onAddItems = { AddItemsResult.Invalid(mapOf(0 to AddProblem.IngredientNotFound)) }

        vm.saveAll()

        assertEquals(listOf(rice.id), vm.reviewState.value.rows.map { it.ingredientId })
        assertEquals(listOf<BulkAddReviewMessage>(BulkAddReviewMessage.IngredientGone("Salt")), messages)
        assertTrue(vm.reviewState.value.canSave)
    }

    @Test
    fun `a failed save says so and keeps everything`() = runTest(mainDispatcherRule.dispatcher) {
        val vm by settled(viewModel())
        val messages by settled(reviewMessages(vm))
        vm.onToggle(salt.id)
        vm.onLevelChange(salt.id, Level.LOW)
        inventory.onAddItems = { throw SQLiteException("disk full") }

        vm.saveAll()

        assertEquals(listOf<BulkAddReviewMessage>(BulkAddReviewMessage.SaveFailed), messages)
        assertNull(vm.reviewState.value.savedCount)
        assertEquals(Level.LOW, vm.reviewRow(salt.id).level)
        assertTrue(vm.reviewState.value.canSave)
    }
}
