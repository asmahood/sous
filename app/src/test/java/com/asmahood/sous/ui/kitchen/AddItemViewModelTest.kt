package com.asmahood.sous.ui.kitchen

import android.database.sqlite.SQLiteException
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.data.inventory.AddItemResult
import com.asmahood.sous.data.inventory.AddProblem
import com.asmahood.sous.data.inventory.AddQuantity
import com.asmahood.sous.data.inventory.InventoryAdd
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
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
class AddItemViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val catalog = FakeCatalogRepository()
    private val inventory = FakeInventoryRepository()
    private val today = LocalDate.of(2026, 12, 7)
    private val clock = Clock.fixed(today.atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC)

    private fun viewModel() = AddItemViewModel(catalog, inventory, clock).also { settle() }

    /** Runs the ViewModel work queued so far: a search, a pick or a save. */
    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    @Before
    fun setUp() {
        catalog.catalog.value = listOf(
            CategoryWithIngredients(meat, listOf(chicken)),
            CategoryWithIngredients(pantry, listOf(rice, salsa, salt)),
            CategoryWithIngredients(produce, listOf(garlic)),
        )
        catalog.aliases.value = mapOf(garlic.id to listOf("garlic clove"))
        catalog.details.value = listOf(
            IngredientDetail(chicken, meat, emptyList(), emptyList()),
            IngredientDetail(rice, pantry, emptyList(), listOf(IngredientUnit(1, rice.id, "cup", 190.0))),
            IngredientDetail(salsa, pantry, emptyList(), emptyList()),
            IngredientDetail(salt, pantry, emptyList(), emptyList()),
            IngredientDetail(garlic, produce, emptyList(), listOf(IngredientUnit(2, garlic.id, "clove", 0.1))),
        ).associateBy { it.ingredient.id }
    }

    private fun picked(ingredient: Ingredient) = viewModel().apply { onPick(ingredient.id) }.also { settle() }

    // ---- Search and pick -----------------------------------------------------------------------

    @Test
    fun `opens on an empty search`() = runTest(mainDispatcherRule.dispatcher) {
        val state = viewModel().uiState

        assertTrue(state.searching)
        assertNull(state.picked)
        assertEquals(emptyList<IngredientPickerRow>(), state.results)
        assertFalse(state.canSave)
        assertFalse(state.isDirty)
    }

    @Test
    fun `search shows matches with their category and aliases`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel()

        vm.onQueryChange("gar")
        settle()

        assertEquals("gar", vm.uiState.query)
        assertEquals(
            listOf(IngredientPickerRow(garlic.id, "Garlic", aliases = listOf("garlic clove"), detail = "Produce")),
            vm.uiState.results,
        )
        vm.onQueryChange("  ")
        settle()
        assertEquals(emptyList<IngredientPickerRow>(), vm.uiState.results)
    }

    @Test
    fun `picking an exact ingredient starts at its usual location and base unit`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(chicken)

        val state = vm.uiState
        assertFalse(state.searching)
        assertEquals(chicken, state.picked?.ingredient)
        assertEquals("Meat", state.picked?.categoryName)
        assertEquals(Location.FRIDGE, state.location)
        assertEquals("g", state.unit)
        assertEquals("", state.amount)
        assertFalse(state.needsUseBy)
        assertFalse(state.canSave)
        assertTrue(state.isDirty)
    }

    @Test
    fun `the usual location follows the ingredient`() = runTest(mainDispatcherRule.dispatcher) {
        assertEquals(Location.PANTRY, picked(rice).uiState.location)
        assertEquals(Location.FRIDGE, picked(chicken).uiState.location)
    }

    @Test
    fun `a level ingredient starts at Full and can save straight away`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(salt)

        assertEquals(Level.FULL, vm.uiState.level)
        assertTrue(vm.uiState.canSave)
    }

    @Test
    fun `an always-on-hand ingredient can't be added`() = runTest(mainDispatcherRule.dispatcher) {
        val water = salt.copy(trackingMode = TrackingMode.ALWAYS_ON_HAND)
        catalog.details.value = catalog.details.value + (salt.id to IngredientDetail(water, pantry, emptyList(), emptyList()))

        val vm = picked(water)

        assertTrue(vm.uiState.picked!!.alwaysOnHand)
        assertFalse(vm.uiState.canSave)
        vm.save()
        settle()
        assertFalse(vm.uiState.saved)
    }

    @Test
    fun `units are those that convert, base unit first, with the ingredient's own`() = runTest(mainDispatcherRule.dispatcher) {
        // Rice's cup is a volume, so the other volumes convert through it.
        assertEquals(
            listOf("g", "mg", "kg", "oz", "lb", "ml", "l", "tsp", "tbsp", "cup"),
            picked(rice).uiState.picked?.units,
        )
        assertEquals(listOf("bulb", "clove"), picked(garlic).uiState.picked?.units)
    }

    @Test
    fun `New ingredient's result is picked`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel()
        vm.onQueryChange("garl")
        settle()

        vm.onNewIngredient(garlic.id)
        settle()

        assertEquals(garlic, vm.uiState.picked?.ingredient)
        assertFalse(vm.uiState.searching)
    }

    @Test
    fun `picking an ingredient that no longer exists says so and stays on the search`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel()

        vm.onPick(999)
        settle()

        assertTrue(vm.uiState.searching)
        assertNull(vm.uiState.picked)
        assertEquals(AddItemMessage.INGREDIENT_GONE, vm.messages.first())
    }

    @Test
    fun `Change goes back to the search and back again keeps the form`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(chicken)
        vm.onAmountChange("500")

        vm.onChangeIngredient()
        assertTrue(vm.uiState.searching)
        assertFalse(vm.uiState.canSave)

        vm.onCancelSearch()
        assertFalse(vm.uiState.searching)
        assertEquals("500", vm.uiState.amount)
    }

    @Test
    fun `picking another ingredient resets the form to its defaults`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(salsa)
        vm.onAlreadyOpenedChange(true)
        vm.onLevelChange(Level.LOW)

        vm.onChangeIngredient()
        vm.onPick(rice.id)
        settle()

        val state = vm.uiState
        assertEquals(rice, state.picked?.ingredient)
        assertEquals(Location.PANTRY, state.location)
        assertFalse(state.alreadyOpened)
        assertEquals(Level.FULL, state.level)
        assertFalse(state.locationChosen)
    }

    // ---- Amount ---------------------------------------------------------------------------------

    @Test
    fun `the amount must be a positive number`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(chicken)

        listOf("", "0", ".", "0,0", "1.2.3").forEach {
            vm.onAmountChange(it)
            assertFalse(it, vm.uiState.canSave)
        }
        listOf("1", "1.5", "1,5", ".5").forEach {
            vm.onAmountChange(it)
            assertTrue(it, vm.uiState.canSave)
        }
        vm.onAmountChange("-2 kg")
        assertEquals("2", vm.uiState.amount)
    }

    @Test
    fun `saving an exact item sends the amount in the chosen unit`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(chicken)
        vm.onAmountChange("1,5")
        vm.onUnitChange("kg")

        vm.save()
        settle()

        assertEquals(
            listOf(InventoryAdd(chicken.id, Location.FRIDGE, AddQuantity.Exact(1.5, "kg"))),
            inventory.adds,
        )
        assertTrue(vm.uiState.saved)
        assertFalse(vm.uiState.canSave)
        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `saving a level item sends the level`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(salt)
        vm.onLevelChange(Level.LOW)

        vm.save()
        settle()

        assertEquals(listOf(InventoryAdd(salt.id, Location.PANTRY, AddQuantity.AtLevel(Level.LOW))), inventory.adds)
    }

    @Test
    fun `an each ingredient sends its each unit`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(garlic)
        vm.onAmountChange("2")

        vm.save()
        settle()

        assertEquals(AddQuantity.Exact(2.0, "bulb"), inventory.adds.single().quantity)
    }

    // ---- Already opened ------------------------------------------------------------------------

    @Test
    fun `Already opened is offered only when opening matters`() = runTest(mainDispatcherRule.dispatcher) {
        assertTrue(picked(salsa).uiState.picked!!.canOpen)
        assertFalse(picked(chicken).uiState.picked!!.canOpen)
        // Salt has an opened shelf life but never expires.
        assertFalse(picked(salt).uiState.picked!!.canOpen)
    }

    @Test
    fun `ticking Already opened moves to the opened location, and unticking moves back`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(salsa)
        assertEquals(Location.PANTRY, vm.uiState.location)

        vm.onAlreadyOpenedChange(true)
        assertEquals(Location.FRIDGE, vm.uiState.location)

        vm.onAlreadyOpenedChange(false)
        assertEquals(Location.PANTRY, vm.uiState.location)
    }

    @Test
    fun `a location the user chose stays when Already opened is ticked`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(salsa)
        vm.onLocationChange(Location.FREEZER)

        vm.onAlreadyOpenedChange(true)

        assertEquals(Location.FREEZER, vm.uiState.location)
    }

    @Test
    fun `an opened add is sent as opened at the location shown`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(salsa)
        vm.onAlreadyOpenedChange(true)

        vm.save()
        settle()

        assertEquals(
            listOf(InventoryAdd(salsa.id, Location.FRIDGE, AddQuantity.AtLevel(Level.FULL), alreadyOpened = true)),
            inventory.adds,
        )
    }

    // ---- Use-by --------------------------------------------------------------------------------

    @Test
    fun `a location the ingredient isn't kept at needs a use-by before saving`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(chicken)
        vm.onAmountChange("500")

        vm.onLocationChange(Location.PANTRY)
        assertTrue(vm.uiState.needsUseBy)
        assertFalse(vm.uiState.canSave)

        val date = today.plusDays(3)
        vm.onUseByChange(date)
        assertTrue(vm.uiState.canSave)
        vm.save()
        settle()

        assertEquals(
            InventoryAdd(chicken.id, Location.PANTRY, AddQuantity.Exact(500.0, "g"), useBy = date),
            inventory.adds.single(),
        )
    }

    @Test
    fun `changing the location clears the use-by and the need for one`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(chicken)
        vm.onLocationChange(Location.PANTRY)
        vm.onUseByChange(today.plusDays(3))

        vm.onLocationChange(Location.FREEZER)

        assertFalse(vm.uiState.needsUseBy)
        assertNull(vm.uiState.useBy)
    }

    @Test
    fun `an opened item takes its after-opening use-by wherever it is`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(salsa)
        vm.onLocationChange(Location.FREEZER)
        assertTrue(vm.uiState.needsUseBy)

        vm.onAlreadyOpenedChange(true)

        assertFalse(vm.uiState.needsUseBy)
        assertTrue(vm.uiState.canSave)
    }

    @Test
    fun `the use-by starts at the estimate where the ingredient is kept`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(chicken)

        assertEquals(today.plusDays(2), vm.uiState.estimatedUseBy)
        assertEquals(today.plusDays(2), vm.uiState.shownUseBy)
        assertNull(vm.uiState.useBy)
        assertFalse(vm.uiState.needsUseBy)
        assertFalse(vm.uiState.neverExpires)

        vm.onLocationChange(Location.FREEZER)
        assertEquals(today.plusDays(90), vm.uiState.shownUseBy)
    }

    @Test
    fun `an already-opened add shows the after-opening estimate, capped by the unopened one`() =
        runTest(mainDispatcherRule.dispatcher) {
            val vm = picked(salsa)
            vm.onAlreadyOpenedChange(true)

            assertEquals(today.plusDays(14), vm.uiState.estimatedUseBy)

            catalog.details.value += (salsa.id to IngredientDetail(salsa.copy(pantryDays = 3, fridgeDays = 3), pantry, emptyList(), emptyList()))
            val capped = picked(salsa).apply { onAlreadyOpenedChange(true) }
            assertEquals(today.plusDays(3), capped.uiState.estimatedUseBy)
        }

    @Test
    fun `a never-expiring ingredient has no estimate but can be given a date`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(salt)

        assertTrue(vm.uiState.neverExpires)
        assertNull(vm.uiState.shownUseBy)
        assertTrue(vm.uiState.canSave)

        vm.onUseByChange(today.plusDays(30))
        vm.save()
        settle()

        assertEquals(today.plusDays(30), inventory.adds.single().useBy)
    }

    @Test
    fun `a date picked over the estimate is sent as the user's use-by`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(chicken)
        vm.onAmountChange("500")

        vm.onUseByChange(today.plusDays(1))
        assertEquals(today.plusDays(1), vm.uiState.shownUseBy)
        vm.save()
        settle()

        assertEquals(
            InventoryAdd(chicken.id, Location.FRIDGE, AddQuantity.Exact(500.0, "g"), useBy = today.plusDays(1)),
            inventory.adds.single(),
        )
    }

    @Test
    fun `Reset goes back to the estimate and sends no use-by`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(chicken)
        vm.onAmountChange("500")
        vm.onUseByChange(today.plusDays(1))

        vm.onResetUseBy()
        assertNull(vm.uiState.useBy)
        assertEquals(today.plusDays(2), vm.uiState.shownUseBy)
        vm.save()
        settle()

        assertNull(inventory.adds.single().useBy)
    }

    @Test
    fun `ticking Already opened keeps a picked date when the location stays`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(salsa)
        vm.onLocationChange(Location.FRIDGE)
        vm.onUseByChange(today.plusDays(5))

        vm.onAlreadyOpenedChange(true)

        assertEquals(today.plusDays(5), vm.uiState.useBy)
    }

    @Test
    fun `NeedsUseBy from the save asks for a use-by`() = runTest(mainDispatcherRule.dispatcher) {
        inventory.onAdd = { AddItemResult.Invalid(AddProblem.NeedsUseBy(it.location)) }
        val vm = picked(chicken)
        vm.onAmountChange("1")

        vm.save()
        settle()

        assertTrue(vm.uiState.needsUseBy)
        assertFalse(vm.uiState.saved)
        assertFalse(vm.uiState.isSaving)
        assertFalse(vm.uiState.canSave)
    }

    // ---- Other problems ------------------------------------------------------------------------

    @Test
    fun `NeedsConversion offers the units the ingredient has now and resets to the base unit`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(rice)
        vm.onAmountChange("2")
        vm.onUnitChange("cup")
        // The cup unit was removed after the screen loaded.
        catalog.details.value += rice.id to IngredientDetail(rice, pantry, emptyList(), emptyList())
        inventory.onAdd = { AddItemResult.Invalid(AddProblem.NeedsConversion("cup", BaseUnit.GRAM)) }

        vm.save()
        settle()

        val state = vm.uiState
        assertTrue(state.conversionFailed)
        assertEquals("cup", state.unconvertibleUnit)
        assertEquals("g", state.unit)
        assertEquals(listOf("g", "mg", "kg", "oz", "lb"), state.picked?.units)
        assertEquals("2", state.amount)

        vm.onUnitChange("kg")
        assertFalse(vm.uiState.conversionFailed)
    }

    @Test
    fun `IngredientNotFound from the save goes back to the search`() = runTest(mainDispatcherRule.dispatcher) {
        inventory.onAdd = { AddItemResult.Invalid(AddProblem.IngredientNotFound) }
        val vm = picked(salt)

        vm.save()
        settle()

        assertTrue(vm.uiState.searching)
        assertNull(vm.uiState.picked)
        assertEquals(AddItemMessage.INGREDIENT_GONE, vm.messages.first())
    }

    @Test
    fun `a database failure keeps the form and says so`() = runTest(mainDispatcherRule.dispatcher) {
        inventory.onAdd = { throw SQLiteException("disk full") }
        val vm = picked(salt)

        vm.save()
        settle()

        assertFalse(vm.uiState.saved)
        assertFalse(vm.uiState.isSaving)
        assertTrue(vm.uiState.canSave)
        assertEquals(AddItemMessage.SAVE_FAILED, vm.messages.first())
    }

    @Test
    fun `save does nothing until the form can save`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = picked(chicken)

        vm.save()
        settle()

        assertTrue(inventory.adds.isEmpty())
    }

    private companion object {
        fun category(id: Long, name: String) = Category(
            id = id,
            name = name,
            sortOrder = id.toInt(),
            defaultTrackingMode = TrackingMode.EXACT,
            defaultBaseUnit = BaseUnit.GRAM,
            defaultLocation = Location.PANTRY,
        )

        val meat = category(1, "Meat")
        val pantry = category(2, "Pantry staples")
        val produce = category(3, "Produce")

        val chicken = Ingredient(
            id = 1,
            name = "Chicken thighs",
            categoryId = meat.id,
            trackingMode = TrackingMode.EXACT,
            baseUnit = BaseUnit.GRAM,
            usualLocation = Location.FRIDGE,
            fridgeDays = 2,
            freezerDays = 90,
            shelfLifeSource = ShelfLifeSource.CUSTOM,
        )
        val rice = Ingredient(
            id = 2,
            name = "Rice",
            categoryId = pantry.id,
            trackingMode = TrackingMode.EXACT,
            baseUnit = BaseUnit.GRAM,
            usualLocation = Location.PANTRY,
            pantryDays = 730,
            shelfLifeSource = ShelfLifeSource.CUSTOM,
        )
        val salsa = Ingredient(
            id = 3,
            name = "Salsa",
            categoryId = pantry.id,
            trackingMode = TrackingMode.LEVEL,
            baseUnit = BaseUnit.MILLILITRE,
            usualLocation = Location.PANTRY,
            pantryDays = 365,
            openedDays = 14,
            openedLocation = Location.FRIDGE,
            shelfLifeSource = ShelfLifeSource.CUSTOM,
        )
        val salt = Ingredient(
            id = 4,
            name = "Salt",
            categoryId = pantry.id,
            trackingMode = TrackingMode.LEVEL,
            baseUnit = BaseUnit.GRAM,
            usualLocation = Location.PANTRY,
            openedDays = 1000,
            neverExpires = true,
            shelfLifeSource = ShelfLifeSource.CUSTOM,
        )
        val garlic = Ingredient(
            id = 5,
            name = "Garlic",
            categoryId = produce.id,
            trackingMode = TrackingMode.EXACT,
            baseUnit = BaseUnit.EACH,
            eachUnitName = "bulb",
            usualLocation = Location.PANTRY,
            pantryDays = 90,
            shelfLifeSource = ShelfLifeSource.CUSTOM,
        )
    }
}
