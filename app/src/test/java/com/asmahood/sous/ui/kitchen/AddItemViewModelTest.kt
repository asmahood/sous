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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
@OptIn(ExperimentalCoroutinesApi::class)
class AddItemViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val catalog = FakeCatalogRepository()
    private val inventory = FakeInventoryRepository()
    private val today = LocalDate.of(2026, 12, 7)
    private val clock = Clock.fixed(today.atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC)

    private fun viewModel() = AddItemViewModel(catalog, inventory, clock)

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

    private fun picked(ingredient: Ingredient) = viewModel().apply { onPick(ingredient.id) }

    // ---- Search and pick -----------------------------------------------------------------------

    @Test
    fun `opens on an empty search`() {
        val state = viewModel().uiState

        assertTrue(state.searching)
        assertNull(state.picked)
        assertEquals(emptyList<IngredientPickerRow>(), state.results)
        assertFalse(state.canSave)
        assertFalse(state.isDirty)
    }

    @Test
    fun `search shows matches with their category and aliases`() {
        val vm = viewModel()

        vm.onQueryChange("gar")

        assertEquals("gar", vm.uiState.query)
        assertEquals(
            listOf(IngredientPickerRow(garlic.id, "Garlic", aliases = listOf("garlic clove"), detail = "Produce")),
            vm.uiState.results,
        )
        vm.onQueryChange("  ")
        assertEquals(emptyList<IngredientPickerRow>(), vm.uiState.results)
    }

    @Test
    fun `picking an exact ingredient starts at its usual location and base unit`() {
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
    fun `the usual location follows the ingredient`() {
        assertEquals(Location.PANTRY, picked(rice).uiState.location)
        assertEquals(Location.FRIDGE, picked(chicken).uiState.location)
    }

    @Test
    fun `a level ingredient starts at Full and can save straight away`() {
        val vm = picked(salt)

        assertEquals(Level.FULL, vm.uiState.level)
        assertTrue(vm.uiState.canSave)
    }

    @Test
    fun `units are those that convert, base unit first, with the ingredient's own`() {
        // Rice's cup is a volume, so the other volumes convert through it.
        assertEquals(
            listOf("g", "mg", "kg", "oz", "lb", "ml", "l", "tsp", "tbsp", "cup"),
            picked(rice).uiState.picked?.units,
        )
        assertEquals(listOf("bulb", "clove"), picked(garlic).uiState.picked?.units)
    }

    @Test
    fun `New ingredient's result is picked`() {
        val vm = viewModel()
        vm.onQueryChange("garl")

        vm.onNewIngredient(garlic.id)

        assertEquals(garlic, vm.uiState.picked?.ingredient)
        assertFalse(vm.uiState.searching)
    }

    @Test
    fun `picking an ingredient that no longer exists says so and stays on the search`() = runTest {
        val vm = viewModel()

        vm.onPick(999)

        assertTrue(vm.uiState.searching)
        assertNull(vm.uiState.picked)
        assertEquals(AddItemMessage.INGREDIENT_GONE, vm.messages.first())
    }

    @Test
    fun `Change goes back to the search and back again keeps the form`() {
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
    fun `picking another ingredient resets the form to its defaults`() {
        val vm = picked(salsa)
        vm.onAlreadyOpenedChange(true)
        vm.onLevelChange(Level.LOW)

        vm.onChangeIngredient()
        vm.onPick(rice.id)

        val state = vm.uiState
        assertEquals(rice, state.picked?.ingredient)
        assertEquals(Location.PANTRY, state.location)
        assertFalse(state.alreadyOpened)
        assertEquals(Level.FULL, state.level)
        assertFalse(state.locationChosen)
    }

    // ---- Amount ---------------------------------------------------------------------------------

    @Test
    fun `the amount must be a positive number`() {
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
    fun `saving an exact item sends the amount in the chosen unit`() {
        val vm = picked(chicken)
        vm.onAmountChange("1,5")
        vm.onUnitChange("kg")

        vm.save()

        assertEquals(
            listOf(InventoryAdd(chicken.id, Location.FRIDGE, AddQuantity.Exact(1.5, "kg"))),
            inventory.adds,
        )
        assertTrue(vm.uiState.saved)
        assertFalse(vm.uiState.canSave)
        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `saving a level item sends the level`() {
        val vm = picked(salt)
        vm.onLevelChange(Level.LOW)

        vm.save()

        assertEquals(listOf(InventoryAdd(salt.id, Location.PANTRY, AddQuantity.AtLevel(Level.LOW))), inventory.adds)
    }

    @Test
    fun `an each ingredient sends its each unit`() {
        val vm = picked(garlic)
        vm.onAmountChange("2")

        vm.save()

        assertEquals(AddQuantity.Exact(2.0, "bulb"), inventory.adds.single().quantity)
    }

    // ---- Already opened ------------------------------------------------------------------------

    @Test
    fun `Already opened is offered only when opening matters`() {
        assertTrue(picked(salsa).uiState.picked!!.canOpen)
        assertFalse(picked(chicken).uiState.picked!!.canOpen)
        // Salt has an opened shelf life but never expires.
        assertFalse(picked(salt).uiState.picked!!.canOpen)
    }

    @Test
    fun `ticking Already opened moves to the opened location, and unticking moves back`() {
        val vm = picked(salsa)
        assertEquals(Location.PANTRY, vm.uiState.location)

        vm.onAlreadyOpenedChange(true)
        assertEquals(Location.FRIDGE, vm.uiState.location)

        vm.onAlreadyOpenedChange(false)
        assertEquals(Location.PANTRY, vm.uiState.location)
    }

    @Test
    fun `a location the user chose stays when Already opened is ticked`() {
        val vm = picked(salsa)
        vm.onLocationChange(Location.FREEZER)

        vm.onAlreadyOpenedChange(true)

        assertEquals(Location.FREEZER, vm.uiState.location)
    }

    @Test
    fun `an opened add is sent as opened at the location shown`() {
        val vm = picked(salsa)
        vm.onAlreadyOpenedChange(true)

        vm.save()

        assertEquals(
            listOf(InventoryAdd(salsa.id, Location.FRIDGE, AddQuantity.AtLevel(Level.FULL), alreadyOpened = true)),
            inventory.adds,
        )
    }

    // ---- Use-by --------------------------------------------------------------------------------

    @Test
    fun `a location the ingredient isn't kept at needs a use-by before saving`() {
        val vm = picked(chicken)
        vm.onAmountChange("500")

        vm.onLocationChange(Location.PANTRY)
        assertTrue(vm.uiState.needsUseBy)
        assertFalse(vm.uiState.canSave)

        val date = today.plusDays(3)
        vm.onUseByChange(date)
        assertTrue(vm.uiState.canSave)
        vm.save()

        assertEquals(
            InventoryAdd(chicken.id, Location.PANTRY, AddQuantity.Exact(500.0, "g"), useBy = date),
            inventory.adds.single(),
        )
    }

    @Test
    fun `changing the location clears the use-by and the need for one`() {
        val vm = picked(chicken)
        vm.onLocationChange(Location.PANTRY)
        vm.onUseByChange(today.plusDays(3))

        vm.onLocationChange(Location.FREEZER)

        assertFalse(vm.uiState.needsUseBy)
        assertNull(vm.uiState.useBy)
    }

    @Test
    fun `an opened item takes its after-opening use-by wherever it is`() {
        val vm = picked(salsa)
        vm.onLocationChange(Location.FREEZER)
        assertTrue(vm.uiState.needsUseBy)

        vm.onAlreadyOpenedChange(true)

        assertFalse(vm.uiState.needsUseBy)
        assertTrue(vm.uiState.canSave)
    }

    @Test
    fun `NeedsUseBy from the save asks for a use-by`() {
        inventory.onAdd = { AddItemResult.Invalid(AddProblem.NeedsUseBy(it.location)) }
        val vm = picked(chicken)
        vm.onAmountChange("1")

        vm.save()

        assertTrue(vm.uiState.needsUseBy)
        assertFalse(vm.uiState.saved)
        assertFalse(vm.uiState.isSaving)
        assertFalse(vm.uiState.canSave)
    }

    // ---- Other problems ------------------------------------------------------------------------

    @Test
    fun `NeedsConversion offers the units the ingredient has now and resets to the base unit`() {
        val vm = picked(rice)
        vm.onAmountChange("2")
        vm.onUnitChange("cup")
        // The cup unit was removed after the screen loaded.
        catalog.details.value += rice.id to IngredientDetail(rice, pantry, emptyList(), emptyList())
        inventory.onAdd = { AddItemResult.Invalid(AddProblem.NeedsConversion("cup", BaseUnit.GRAM)) }

        vm.save()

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
    fun `IngredientNotFound from the save goes back to the search`() = runTest {
        inventory.onAdd = { AddItemResult.Invalid(AddProblem.IngredientNotFound) }
        val vm = picked(salt)

        vm.save()

        assertTrue(vm.uiState.searching)
        assertNull(vm.uiState.picked)
        assertEquals(AddItemMessage.INGREDIENT_GONE, vm.messages.first())
    }

    @Test
    fun `a database failure keeps the form and says so`() = runTest {
        inventory.onAdd = { throw SQLiteException("disk full") }
        val vm = picked(salt)

        vm.save()

        assertFalse(vm.uiState.saved)
        assertFalse(vm.uiState.isSaving)
        assertTrue(vm.uiState.canSave)
        assertEquals(AddItemMessage.SAVE_FAILED, vm.messages.first())
    }

    @Test
    fun `save does nothing until the form can save`() {
        val vm = picked(chicken)

        vm.save()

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
