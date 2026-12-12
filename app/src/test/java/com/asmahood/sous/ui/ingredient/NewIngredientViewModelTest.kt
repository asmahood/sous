package com.asmahood.sous.ui.ingredient

import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.catalog.FakeNutritionRepository
import kotlin.time.Duration.Companion.milliseconds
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

// Robolectric for android.util.Log, which a failed nutrition link writes to.
@RunWith(SousTestRunner::class)
class NewIngredientViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeCatalogRepository()
    private val nutrition = FakeNutritionRepository()

    private val cheddar = FakeNutritionRepository.food(101, "Cheese, cheddar", servingGrams = 30.0)
    private val dragonFruit = FakeNutritionRepository.food(202, "Pitaya (dragon fruit), raw")

    private val produce = Category(
        id = 1,
        name = "Produce",
        sortOrder = 0,
        defaultTrackingMode = TrackingMode.EXACT,
        defaultBaseUnit = BaseUnit.EACH,
        defaultLocation = Location.FRIDGE,
        defaultFridgeDays = 5,
        defaultFreezerDays = 240,
    )
    private val spices = Category(
        id = 2,
        name = "Spices",
        sortOrder = 1,
        defaultTrackingMode = TrackingMode.LEVEL,
        defaultBaseUnit = BaseUnit.GRAM,
        defaultLocation = Location.PANTRY,
        defaultPantryDays = 1095,
    )
    private val greenOnion = Ingredient(
        id = 11,
        name = "Green onion",
        categoryId = produce.id,
        trackingMode = TrackingMode.EXACT,
        baseUnit = BaseUnit.EACH,
        usualLocation = Location.FRIDGE,
        shelfLifeSource = ShelfLifeSource.HEALTH_CANADA,
        seedKey = "green-onion",
    )

    @Before
    fun setUp() {
        repository.catalog.value = listOf(
            CategoryWithIngredients(produce, listOf(greenOnion)),
            CategoryWithIngredients(spices, emptyList()),
        )
        repository.aliases.value = mapOf(greenOnion.id to listOf("scallion"))
        nutrition.foods = listOf(cheddar, dragonFruit)
    }

    private fun viewModel(name: String? = null) = NewIngredientViewModel(
        SavedStateHandle(if (name == null) emptyMap() else mapOf(NewIngredientViewModel.NAME_ARG to name)),
        repository,
        nutrition,
    ).also { mainDispatcherRule.dispatcher.scheduler.runCurrent() }

    /** A form ready to save: a new each-unit produce ingredient. */
    private fun TestScope.readyToSave(): NewIngredientViewModel {
        val vm = viewModel("Dragon fruit")
        vm.onCategorySelected(produce.id)
        vm.onEachUnitNameChange("fruit")
        settle()
        return vm
    }

    /** Lets the debounced duplicate check run. */
    private fun TestScope.settle() = testScheduler.advanceTimeBy((NewIngredientViewModel.DUPLICATE_CHECK_DELAY_MILLIS + 1).milliseconds)

    @Test
    fun `the name comes pre-filled from the route and the form starts untouched`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("dragon fruit")

        assertEquals("dragon fruit", vm.uiState.form.name)
        assertNull(vm.uiState.form.categoryId)
        assertFalse(vm.uiState.isDirty)
        assertEquals(listOf("Produce", "Spices"), vm.uiState.categories.map { it.name })
    }

    @Test
    fun `saving needs a name and a category`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel()
        assertFalse(vm.uiState.canSave)

        vm.onNameChange("Sumac")
        assertFalse(vm.uiState.canSave)

        vm.onCategorySelected(spices.id)
        assertTrue(vm.uiState.canSave)
    }

    @Test
    fun `saving an each-unit ingredient needs the name of one unit`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("Dragon fruit")
        vm.onCategorySelected(produce.id)
        assertTrue(vm.uiState.form.eachUnitNameMissing)
        assertFalse(vm.uiState.canSave)

        vm.onEachUnitNameChange("   ")
        assertFalse(vm.uiState.canSave)

        vm.onEachUnitNameChange("fruit")
        assertFalse(vm.uiState.form.eachUnitNameMissing)
        assertTrue(vm.uiState.canSave)
    }

    @Test
    fun `save does nothing while one unit has no name`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("Dragon fruit")
        vm.onCategorySelected(produce.id)
        settle()

        vm.save()
        testScheduler.advanceUntilIdle()

        assertTrue(repository.added.isEmpty())
        assertNull(vm.uiState.result)
    }

    @Test
    fun `a unit other than each saves without a one-unit name`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("Dragon fruit")
        vm.onCategorySelected(produce.id)

        vm.onBaseUnitChange(BaseUnit.GRAM)

        assertFalse(vm.uiState.form.eachUnitNameMissing)
        assertTrue(vm.uiState.canSave)
    }

    @Test
    fun `picking a category fills tracking, unit and shelf lives from its defaults`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("Dragon fruit")

        vm.onCategorySelected(produce.id)

        val form = vm.uiState.form
        assertEquals(produce, vm.uiState.category)
        assertEquals(TrackingMode.EXACT, form.trackingMode)
        assertEquals(BaseUnit.EACH, form.baseUnit)
        assertNull(form.pantryDays)
        assertEquals(5, form.fridgeDays)
        assertEquals(240, form.freezerDays)
    }

    @Test
    fun `changing category replaces edits with the new category's defaults`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("Sumac")
        vm.onCategorySelected(produce.id)
        vm.onTrackingModeChange(TrackingMode.LEVEL)
        vm.onShelfLifeChange(Location.FRIDGE, 9)

        vm.onCategorySelected(spices.id)

        val form = vm.uiState.form
        assertEquals(TrackingMode.LEVEL, form.trackingMode)
        assertEquals(BaseUnit.GRAM, form.baseUnit)
        assertEquals(1095, form.pantryDays)
        assertNull(form.fridgeDays)
        assertNull(form.freezerDays)
    }

    @Test
    fun `the one-unit name survives a category change only if the unit stays each`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("Dragon fruit")
        vm.onCategorySelected(produce.id)
        vm.onEachUnitNameChange("fruit")

        vm.onCategorySelected(produce.id)
        assertEquals("fruit", vm.uiState.form.eachUnitName)

        vm.onCategorySelected(spices.id)
        assertEquals("", vm.uiState.form.eachUnitName)
    }

    @Test
    fun `shelf life can be set or cleared per location`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("Dragon fruit")
        vm.onCategorySelected(produce.id)

        vm.onShelfLifeChange(Location.PANTRY, 3)
        vm.onShelfLifeChange(Location.FREEZER, null)

        assertEquals(3, vm.uiState.form.pantryDays)
        assertEquals(5, vm.uiState.form.fridgeDays)
        assertNull(vm.uiState.form.freezerDays)
    }

    @Test
    fun `any edit makes the form dirty, and undoing it makes it clean again`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("Dragon fruit")

        vm.onNameChange("Dragon fruits")
        assertTrue(vm.uiState.isDirty)

        vm.onNameChange("Dragon fruit")
        assertFalse(vm.uiState.isDirty)

        vm.onCategorySelected(produce.id)
        assertTrue(vm.uiState.isDirty)
    }

    @Test
    fun `a name matching an existing ingredient warns and blocks saving`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("green onions")
        vm.onCategorySelected(produce.id)
        settle()

        assertEquals(greenOnion, vm.uiState.duplicate?.ingredient)
        assertNull(vm.uiState.duplicate?.matchedAlias)
        assertFalse(vm.uiState.canSave)
    }

    @Test
    fun `a name matching an alias warns with the alias`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel()
        vm.onNameChange("Scallions")
        settle()

        assertEquals(greenOnion, vm.uiState.duplicate?.ingredient)
        assertEquals("scallion", vm.uiState.duplicate?.matchedAlias)
    }

    @Test
    fun `the duplicate check waits for typing to pause`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel()
        vm.onNameChange("S")
        vm.onNameChange("Sc")
        vm.onNameChange("Scallion")
        settle()

        assertEquals(listOf("Scallion"), repository.duplicateChecks)
    }

    @Test
    fun `editing the name clears the warning until the new name is checked`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("Scallion")
        settle()
        assertEquals(greenOnion, vm.uiState.duplicate?.ingredient)

        vm.onNameChange("Scallion oil")
        assertNull(vm.uiState.duplicate)
        settle()
        assertNull(vm.uiState.duplicate)
    }

    @Test
    fun `use existing finishes with the duplicated ingredient`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("Scallion")
        settle()

        vm.useExisting()

        assertEquals(NewIngredientResult.UseExisting(greenOnion.id), vm.uiState.result)
    }

    @Test
    fun `save adds the ingredient as entered and finishes with its id`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel(" Dragon fruit ")
        vm.onCategorySelected(produce.id)
        vm.onEachUnitNameChange(" fruit ")
        vm.onShelfLifeChange(Location.FREEZER, null)
        settle()

        vm.save()
        testScheduler.advanceUntilIdle()

        val saved = repository.added.single()
        assertEquals("Dragon fruit", saved.name)
        assertEquals(produce.id, saved.categoryId)
        assertEquals(TrackingMode.EXACT, saved.trackingMode)
        assertEquals(BaseUnit.EACH, saved.baseUnit)
        assertEquals("fruit", saved.eachUnitName)
        assertEquals(Location.FRIDGE, saved.usualLocation)
        assertNull(saved.pantryDays)
        assertEquals(5, saved.fridgeDays)
        assertNull(saved.freezerDays)
        assertEquals(ShelfLifeSource.CUSTOM, saved.shelfLifeSource)
        assertEquals(NewIngredientResult.Saved(saved.id), vm.uiState.result)
    }

    @Test
    fun `the one-unit name is dropped when the unit isn't each`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("Dragon fruit")
        vm.onCategorySelected(produce.id)
        vm.onEachUnitNameChange("fruit")
        vm.onBaseUnitChange(BaseUnit.GRAM)

        vm.save()
        testScheduler.advanceUntilIdle()

        assertNull(repository.added.single().eachUnitName)
    }

    @Test
    fun `blanking the usual location's shelf life moves it to a location that has one`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("Dragon fruit")
        vm.onCategorySelected(produce.id)
        vm.onEachUnitNameChange("fruit")
        vm.onShelfLifeChange(Location.FRIDGE, null)

        vm.save()
        testScheduler.advanceUntilIdle()

        assertEquals(Location.FREEZER, repository.added.single().usualLocation)
    }

    @Test
    fun `a duplicate found on save shows the warning instead of finishing`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel()
        vm.onNameChange("Scallion")
        vm.onCategorySelected(produce.id)
        vm.onEachUnitNameChange("fruit")

        // Saved before the debounced check ran; the repository refuses it.
        vm.save()
        testScheduler.advanceUntilIdle()

        assertTrue(repository.added.isEmpty())
        assertNull(vm.uiState.result)
        assertEquals(greenOnion, vm.uiState.duplicate?.ingredient)
    }

    @Test
    fun `saving twice adds once`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("Dragon fruit")
        vm.onCategorySelected(produce.id)
        vm.onEachUnitNameChange("fruit")

        vm.save()
        vm.save()
        testScheduler.advanceUntilIdle()
        vm.save()
        testScheduler.advanceUntilIdle()

        assertEquals(1, repository.added.size)
    }

    @Test
    fun `a database error on save says so and keeps the form for another try`() = runTest(mainDispatcherRule.dispatcher) {
        val failures = mutableListOf<Unit>()
        val vm = viewModel("Dragon fruit")
        val collector = launch { vm.saveFailures.collect { failures += it } }
        vm.onCategorySelected(produce.id)
        vm.onEachUnitNameChange("fruit")
        val form = vm.uiState.form
        repository.addFailure = SQLiteException("disk I/O error")

        vm.save()
        testScheduler.advanceUntilIdle()

        assertEquals(1, failures.size)
        assertNull(vm.uiState.result)
        assertFalse(vm.uiState.isSaving)
        assertEquals(form, vm.uiState.form)
        assertTrue(vm.uiState.canSave)

        repository.addFailure = null
        vm.save()
        testScheduler.advanceUntilIdle()
        assertEquals(NewIngredientResult.Saved(repository.added.single().id), vm.uiState.result)
        collector.cancel()
    }

    // ---- Nutrition (#67 AC3) ------------------------------------------------------------------

    @Test
    fun `the form starts unlinked with the picker closed`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("Dragon fruit")

        assertNull(vm.uiState.form.cnfFood)
        assertNull(vm.uiState.picker)
    }

    @Test
    fun `the picker opens with an empty search and searches as the user types`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = readyToSave()

        vm.onNutritionClick()
        assertEquals(CnfPickerView(), vm.uiState.picker)

        vm.onCnfQueryChange("dragon")
        testScheduler.advanceUntilIdle()

        assertEquals("dragon", vm.uiState.picker?.query)
        assertEquals(listOf(dragonFruit), vm.uiState.picker?.results)
    }

    @Test
    fun `reopening the picker starts a new search`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = readyToSave()
        vm.onNutritionClick()
        vm.onCnfQueryChange("ched")
        testScheduler.advanceUntilIdle()
        vm.onPickerDismissed()
        assertNull(vm.uiState.picker)

        vm.onNutritionClick()
        testScheduler.advanceUntilIdle()

        assertEquals(CnfPickerView(), vm.uiState.picker)
    }

    @Test
    fun `picking a food closes the picker, sets the field and makes the form dirty`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("Dragon fruit")
        vm.onNutritionClick()

        vm.onCnfPicked(dragonFruit)

        assertNull(vm.uiState.picker)
        assertEquals(dragonFruit, vm.uiState.form.cnfFood)
        assertTrue(vm.uiState.isDirty)
    }

    @Test
    fun `leave unlinked clears the food and the form is clean again`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("Dragon fruit")
        vm.onCnfPicked(dragonFruit)

        vm.onNutritionClick()
        vm.onCnfPicked(null)

        assertNull(vm.uiState.picker)
        assertNull(vm.uiState.form.cnfFood)
        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `save links the new ingredient to the picked food`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = readyToSave()
        vm.onCnfPicked(dragonFruit)

        vm.save()
        testScheduler.advanceUntilIdle()

        val id = repository.added.single().id
        assertEquals(listOf(id to dragonFruit.foodCode), nutrition.linked)
        assertEquals(NewIngredientResult.Saved(id), vm.uiState.result)
    }

    @Test
    fun `save without a food links nothing`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = readyToSave()

        vm.save()
        testScheduler.advanceUntilIdle()

        assertTrue(nutrition.linked.isEmpty())
        assertEquals(NewIngredientResult.Saved(repository.added.single().id), vm.uiState.result)
    }

    @Test
    fun `save after leave unlinked links nothing`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = readyToSave()
        vm.onCnfPicked(cheddar)
        vm.onCnfPicked(null)

        vm.save()
        testScheduler.advanceUntilIdle()

        assertTrue(nutrition.linked.isEmpty())
    }

    @Test
    fun `a duplicate on save links nothing`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel()
        vm.onNameChange("Scallion")
        vm.onCategorySelected(produce.id)
        vm.onEachUnitNameChange("fruit")
        vm.onCnfPicked(dragonFruit)

        vm.save()
        testScheduler.advanceUntilIdle()

        assertTrue(nutrition.linked.isEmpty())
        assertNull(vm.uiState.result)
        assertEquals(dragonFruit, vm.uiState.form.cnfFood)
    }

    @Test
    fun `use existing links nothing`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel("Scallion")
        vm.onCnfPicked(dragonFruit)
        settle()

        vm.useExisting()
        testScheduler.advanceUntilIdle()

        assertTrue(nutrition.linked.isEmpty())
        assertEquals(NewIngredientResult.UseExisting(greenOnion.id), vm.uiState.result)
    }

    @Test
    fun `a link that finds no food still finishes with the saved ingredient`() = runTest(mainDispatcherRule.dispatcher) {
        nutrition.foods = emptyList()
        val vm = readyToSave()
        vm.onCnfPicked(dragonFruit)

        vm.save()
        testScheduler.advanceUntilIdle()

        assertEquals(1, nutrition.linked.size)
        assertTrue(nutrition.nutrition.value.isEmpty())
        assertEquals(NewIngredientResult.Saved(repository.added.single().id), vm.uiState.result)
    }

    @Test
    fun `a database error on link still finishes with the saved ingredient and says nothing failed`() = runTest(mainDispatcherRule.dispatcher) {
        val failures = mutableListOf<Unit>()
        val vm = readyToSave()
        val collector = launch { vm.saveFailures.collect { failures += it } }
        vm.onCnfPicked(dragonFruit)
        nutrition.failure = SQLiteException("disk I/O error")

        vm.save()
        testScheduler.advanceUntilIdle()

        assertTrue(failures.isEmpty())
        assertFalse(vm.uiState.isSaving)
        assertEquals(NewIngredientResult.Saved(repository.added.single().id), vm.uiState.result)
        collector.cancel()
    }
}
