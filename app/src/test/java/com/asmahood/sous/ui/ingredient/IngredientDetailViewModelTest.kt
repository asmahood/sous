package com.asmahood.sous.ui.ingredient

import android.database.sqlite.SQLiteConstraintException
import androidx.lifecycle.SavedStateHandle
import android.database.sqlite.SQLiteException
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.data.catalog.DeleteIngredientResult
import com.asmahood.sous.data.catalog.DuplicateIngredient
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.data.catalog.IngredientUsage
import com.asmahood.sous.data.catalog.RecipeRef
import com.asmahood.sous.data.catalog.ResetIngredientResult
import com.asmahood.sous.data.catalog.StockCount
import com.asmahood.sous.data.catalog.UnitEdit
import com.asmahood.sous.data.substitution.DeleteSubstitutionResult
import com.asmahood.sous.data.substitution.IngredientSubstitution
import com.asmahood.sous.data.substitution.IngredientSubstitutions
import com.asmahood.sous.data.substitution.NamedAmount
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientAlias
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.SubstitutionSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.catalog.FakeNutritionRepository
import com.asmahood.sous.ui.catalog.SourceBadge
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import java.time.Instant
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Robolectric for SavedStateHandle.toRoute and SQLiteConstraintException.
@RunWith(SousTestRunner::class)
class IngredientDetailViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val fakeRepository = FakeCatalogRepository()
    private val fakeSubstitutions = FakeSubstitutionRepository()
    private lateinit var subject: IngredientDetailViewModel
    private val received = mutableListOf<DetailEvent>()

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val viewModel get() = settle().let { subject }

    /** The fakes, likewise: what they recorded, and their data set, after the work queued so far. */
    private val repository get() = settle().let { fakeRepository }
    private val substitutions get() = settle().let { fakeSubstitutions }

    /** The events so far, once the work queued so far has run. */
    private val events: List<DetailEvent> get() = settle().let { received }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private val produce = category(1, "Produce", 0)
    private val meat = category(2, "Meat & Poultry", 1)

    private val thigh = Ingredient(
        id = 5,
        name = "Chicken thigh",
        categoryId = meat.id,
        trackingMode = TrackingMode.EXACT,
        baseUnit = BaseUnit.GRAM,
        usualLocation = Location.FRIDGE,
        fridgeDays = 2,
        freezerDays = 180,
        shelfLifeSource = ShelfLifeSource.HEALTH_CANADA,
        protein = Protein.CHICKEN,
        seedKey = "chicken-thigh",
    )
    private val thighDetail = IngredientDetail(
        ingredient = thigh,
        category = meat,
        aliases = listOf(
            IngredientAlias(1, thigh.id, "boneless thigh", isSeeded = true),
            IngredientAlias(2, thigh.id, "thigh fillet", isSeeded = false),
        ),
        units = listOf(
            IngredientUnit(1, thigh.id, "package", 900.0, isSeeded = false),
            IngredientUnit(2, thigh.id, "thigh", 150.0, isSeeded = true),
        ),
    )

    private val chiliCrisp = Ingredient(
        id = 9,
        name = "Chili crisp",
        categoryId = produce.id,
        trackingMode = TrackingMode.LEVEL,
        baseUnit = BaseUnit.MILLILITRE,
        usualLocation = Location.PANTRY,
        pantryDays = 90,
        shelfLifeSource = ShelfLifeSource.SOUS_ESTIMATE,
    )
    private val chiliDetail = IngredientDetail(
        ingredient = chiliCrisp,
        category = produce,
        aliases = listOf(IngredientAlias(3, chiliCrisp.id, "chilli crisp", isSeeded = false)),
        units = emptyList(),
    )

    private val fridgeBatch = batch(100, Location.FRIDGE, amount = 450.0)
    private val freezerBatch = batch(101, Location.FREEZER, amount = 900.0)

    init {
        repository.catalog.value = listOf(
            CategoryWithIngredients(produce, listOf(chiliCrisp)),
            CategoryWithIngredients(meat, listOf(thigh)),
        )
        repository.details.value = mapOf(thigh.id to thighDetail, chiliCrisp.id to chiliDetail)
    }

    private fun open(id: Long) {
        subject = IngredientDetailViewModel(
            SavedStateHandle(mapOf("ingredientId" to id)),
            fakeRepository,
            fakeSubstitutions,
            FakeNutritionRepository(),
            FakeSettingsRepository(),
        )
    }

    /** Opens ingredient [id] and runs [block] with the state and events collected. */
    private fun test(id: Long = thigh.id, block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        open(id)
        val collectors = listOf(
            launch { subject.uiState.collect {} },
            launch { subject.events.collect { received += it } },
        )
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collectors.forEach { it.cancel() }
        }
    }

    private val state get() = viewModel.uiState.value as IngredientDetailUiState.Loaded
    private val form get() = state.form

    // ---- Loading ------------------------------------------------------------------------

    @Test
    fun `loads the ingredient into the form`() = test {
        assertEquals("Chicken thigh", state.name)
        assertEquals(meat.id, form.categoryId)
        assertEquals(Protein.CHICKEN, form.protein)
        assertEquals(Location.FRIDGE, form.usualLocation)
        assertEquals(TrackingMode.EXACT, form.trackingMode)
        assertEquals(listOf(null, 2, 180), Location.entries.map { form.shelfLifeDays(it) })
        assertEquals(listOf("Produce", "Meat & Poultry"), state.categories.map { it.name })
        assertEquals(SourceBadge.HEALTH_CANADA, state.shelfLifeBadge)
        assertFalse(state.isDirty)
        assertFalse(state.canSave)
    }

    @Test
    fun `the screen stays loading and ignores a tracking switch until stock is known`() {
        repository.stock.value = null
        test {
            assertEquals(IngredientDetailUiState.Loading, viewModel.uiState.value)
            viewModel.onTrackingModeChange(TrackingMode.LEVEL)

            repository.stock.value = mapOf(thigh.id to listOf(fridgeBatch))
            assertEquals(TrackingMode.EXACT, form.trackingMode)
            assertNull(state.dialog)
        }
    }

    @Test
    fun `an id with no ingredient is not found`() = test(id = 404) {
        assertEquals(IngredientDetailUiState.NotFound, viewModel.uiState.value)
    }

    @Test
    fun `on a seeded ingredient, aliases and units not from the seed are learned`() = test {
        assertEquals(
            listOf(AliasChip("boneless thigh", learned = false), AliasChip("thigh fillet", learned = true)),
            form.aliases,
        )
        assertEquals(
            listOf(UnitRow("package", 900.0, learned = true), UnitRow("thigh", 150.0, learned = false)),
            form.units,
        )
    }

    @Test
    fun `on a custom ingredient nothing is marked learned`() = test(id = chiliCrisp.id) {
        assertEquals(listOf(AliasChip("chilli crisp", learned = false)), form.aliases)
    }

    @Test
    fun `the Edited badge and Reset show only for an edited seeded ingredient`() {
        test {
            assertFalse(state.isEdited)
            assertFalse(state.canReset)
        }
        repository.details.value += thigh.id to thighDetail.copy(ingredient = thigh.copy(userModified = true))
        test {
            assertTrue(state.isEdited)
            assertTrue(state.canReset)
        }
        test(id = chiliCrisp.id) {
            assertFalse(state.isEdited)
            assertFalse(state.canReset)
        }
    }

    @Test
    fun `later changes to the stored ingredient don't overwrite edits`() = test {
        viewModel.onUsualLocationChange(Location.FREEZER)
        repository.details.value = mapOf(thigh.id to thighDetail.copy(ingredient = thigh.copy(name = "Thigh", userModified = true)))

        assertEquals(Location.FREEZER, form.usualLocation)
        assertEquals("Thigh", state.name)
        assertTrue(state.isEdited)
    }

    // ---- Editing ------------------------------------------------------------------------

    @Test
    fun `an edit makes the form dirty and undoing it makes it clean again`() = test {
        viewModel.onCategoryChange(produce.id)
        assertTrue(state.isDirty)
        assertTrue(state.canSave)

        viewModel.onCategoryChange(meat.id)
        assertFalse(state.isDirty)
        assertFalse(state.canSave)
    }

    @Test
    fun `editing a shelf life shows the Custom badge`() = test {
        viewModel.onShelfLifeChange(Location.PANTRY, 3)
        assertEquals(SourceBadge.CUSTOM, state.shelfLifeBadge)

        viewModel.onShelfLifeChange(Location.PANTRY, null)
        assertEquals(SourceBadge.HEALTH_CANADA, state.shelfLifeBadge)
    }

    @Test
    fun `keep stocked needs a minimum above zero`() = test {
        viewModel.onKeepStockedChange(true)
        assertTrue(form.keepStockedMinInvalid)
        assertFalse(state.canSave)

        viewModel.onKeepStockedMinChange("0")
        assertFalse(state.canSave)

        viewModel.onKeepStockedMinChange("2,5")
        assertTrue(state.canSave)
    }

    @Test
    fun `a minimum typed differently but equal is not a change`() {
        repository.details.value = mapOf(thigh.id to thighDetail.copy(ingredient = thigh.copy(keepStockedMin = 500.0)))
        test {
            assertEquals("500", form.keepStockedMinText)
            viewModel.onKeepStockedMinChange("500.0")
            assertFalse(state.isDirty)
        }
    }

    @Test
    fun `a minimum with more decimals loads unrounded and is saved back unchanged`() {
        repository.details.value = mapOf(thigh.id to thighDetail.copy(ingredient = thigh.copy(keepStockedMin = 0.125)))
        test {
            assertEquals("0.125", form.keepStockedMinText)
            viewModel.onCategoryChange(produce.id)
            viewModel.onSave()

            assertEquals(0.125, repository.updates.single().ingredient.keepStockedMin)
        }
    }

    @Test
    fun `removing and re-adding an alias or unit is not a change`() = test {
        viewModel.onRemoveAlias("boneless thigh")
        viewModel.onAddAlias("boneless thigh")
        viewModel.onRemoveUnit("thigh")
        viewModel.onAddUnit("thigh", 150.0)

        assertFalse(state.isDirty)
        assertFalse(state.canSave)
    }

    @Test
    fun `adding the same alias twice adds it once`() = test {
        viewModel.onAddAlias("thigh meat")
        viewModel.onAddAlias("Thigh meat")

        assertEquals(1, form.aliases.count { it.alias == "thigh meat" })
    }

    @Test
    fun `units can be added and removed, but not twice under another spelling`() = test {
        viewModel.onAddUnit("Thighs", 140.0)
        assertEquals(2, form.units.size)

        viewModel.onAddUnit("Cup", 0.0)
        assertEquals(2, form.units.size)

        viewModel.onAddUnit(" Cup ", 140.0)
        assertEquals(UnitRow("cup", 140.0, learned = true), form.units.last())

        viewModel.onRemoveUnit("package")
        assertEquals(listOf("thigh", "cup"), form.units.map { it.unit })
    }

    @Test
    fun `adding an alias normalises it`() = test {
        viewModel.onAddAliasClick()
        viewModel.onAddAlias("  Thigh   Meat ")

        assertEquals(AliasChip("thigh meat", learned = true), form.aliases.last())
        assertNull(state.dialog)
    }

    @Test
    fun `an alias another ingredient has is refused with its name`() = test {
        val greenOnion = thigh.copy(id = 11, name = "Green onion", seedKey = "green-onion")
        repository.duplicates["scallion"] = DuplicateIngredient(greenOnion, "scallion", matchedAlias = "scallion")
        viewModel.onAddAliasClick()
        viewModel.onAddAlias("Scallion")

        assertEquals(DetailDialog.AddAlias(takenBy = "Green onion"), state.dialog)
        assertEquals(2, form.aliases.size)
    }

    @Test
    fun `an alias that matches this ingredient itself is added`() = test {
        repository.duplicates["chicken thighs"] = DuplicateIngredient(thigh, "chicken thighs", matchedAlias = null)
        viewModel.onAddAlias("chicken thighs")

        assertEquals("chicken thighs", form.aliases.last().alias)
    }

    // ---- Tracking switch ----------------------------------------------------------------

    @Test
    fun `switching tracking without stock needs no counts and turns keep stocked off`() = test {
        viewModel.onKeepStockedChange(true)
        viewModel.onKeepStockedMinChange("6")
        viewModel.onTrackingModeChange(TrackingMode.LEVEL)

        assertNull(state.dialog)
        assertEquals(TrackingMode.LEVEL, form.trackingMode)
        assertFalse(form.keepStocked)
    }

    @Test
    fun `switching tracking while in stock asks for each batch's count`() {
        repository.stock.value = mapOf(thigh.id to listOf(fridgeBatch, freezerBatch))
        test {
            viewModel.onTrackingModeChange(TrackingMode.LEVEL)

            val prompt = state.dialog as DetailDialog.StockPrompt
            assertEquals(TrackingMode.LEVEL, prompt.target)
            assertEquals(listOf(100L, 101L), prompt.batches.map { it.id })
            assertEquals(450.0, prompt.batches[0].amount)
            assertEquals(TrackingMode.EXACT, form.trackingMode)

            val counts = mapOf(100L to StockCount.AtLevel(Level.LOW), 101L to StockCount.AtLevel(Level.FULL))
            viewModel.onStockConfirmed(counts)
            assertNull(state.dialog)
            assertEquals(TrackingMode.LEVEL, form.trackingMode)

            viewModel.onSave()
            assertEquals(counts, repository.updates.single().stock)
        }
    }

    @Test
    fun `cancelling the stock prompt keeps the tracking mode`() {
        repository.stock.value = mapOf(thigh.id to listOf(fridgeBatch))
        test {
            viewModel.onTrackingModeChange(TrackingMode.LEVEL)
            viewModel.onDialogDismissed()

            assertNull(state.dialog)
            assertEquals(TrackingMode.EXACT, form.trackingMode)
            assertFalse(state.isDirty)
        }
    }

    @Test
    fun `switching back to the saved mode drops the counts and restores keep stocked`() {
        repository.details.value = mapOf(thigh.id to thighDetail.copy(ingredient = thigh.copy(keepStockedMin = 500.0)))
        repository.stock.value = mapOf(thigh.id to listOf(fridgeBatch))
        test {
            viewModel.onTrackingModeChange(TrackingMode.LEVEL)
            viewModel.onStockConfirmed(mapOf(100L to StockCount.AtLevel(Level.LOW)))
            viewModel.onTrackingModeChange(TrackingMode.EXACT)

            assertNull(state.dialog)
            assertEquals(emptyMap<Long, StockCount>(), form.stock)
            assertTrue(form.keepStocked)
            assertFalse(state.isDirty)
        }
    }

    @Test
    fun `a batch added after the switch is asked for again on save`() {
        repository.stock.value = mapOf(thigh.id to listOf(fridgeBatch))
        test {
            viewModel.onTrackingModeChange(TrackingMode.LEVEL)
            viewModel.onStockConfirmed(mapOf(100L to StockCount.AtLevel(Level.LOW)))
            repository.stock.value = mapOf(thigh.id to listOf(fridgeBatch, freezerBatch))

            viewModel.onSave()

            assertTrue(repository.updates.isEmpty())
            assertEquals(listOf(100L, 101L), (state.dialog as DetailDialog.StockPrompt).batches.map { it.id })
        }
    }

    // ---- Always on hand -----------------------------------------------------------------

    @Test
    fun `turning always on hand on in stock needs no counts and turns keep stocked off`() {
        repository.details.value = mapOf(thigh.id to thighDetail.copy(ingredient = thigh.copy(keepStockedMin = 500.0)))
        repository.stock.value = mapOf(thigh.id to listOf(fridgeBatch, freezerBatch))
        test {
            viewModel.onAlwaysOnHandChange(true)

            assertNull(state.dialog)
            assertEquals(TrackingMode.ALWAYS_ON_HAND, form.trackingMode)
            assertFalse(form.keepStocked)

            viewModel.onSave()
            val update = repository.updates.single()
            assertEquals(TrackingMode.ALWAYS_ON_HAND, update.ingredient.trackingMode)
            assertNull(update.ingredient.keepStockedMin)
            assertEquals(emptyMap<Long, StockCount>(), update.stock)
        }
    }

    @Test
    fun `turning always on hand off before saving goes back to the saved mode`() = test {
        viewModel.onAlwaysOnHandChange(true)
        viewModel.onAlwaysOnHandChange(false)

        assertEquals(TrackingMode.EXACT, form.trackingMode)
        assertFalse(state.isDirty)
    }

    @Test
    fun `turning a saved always-on-hand ingredient off keeps its amount batches as they are`() {
        val water = thigh.copy(trackingMode = TrackingMode.ALWAYS_ON_HAND, keepStockedMin = null)
        repository.details.value = mapOf(thigh.id to thighDetail.copy(ingredient = water))
        repository.stock.value = mapOf(thigh.id to listOf(fridgeBatch))
        test {
            viewModel.onAlwaysOnHandChange(false)

            assertNull(state.dialog)
            assertEquals(TrackingMode.EXACT, form.trackingMode)
            viewModel.onSave()
            assertEquals(TrackingMode.EXACT, repository.updates.single().ingredient.trackingMode)
        }
    }

    @Test
    fun `turning a saved always-on-hand ingredient off with only level batches goes back to Level`() {
        val water = thigh.copy(trackingMode = TrackingMode.ALWAYS_ON_HAND, keepStockedMin = null)
        repository.details.value = mapOf(thigh.id to thighDetail.copy(ingredient = water))
        repository.stock.value = mapOf(thigh.id to listOf(fridgeBatch.copy(amount = null, level = Level.LOW)))
        test {
            viewModel.onAlwaysOnHandChange(false)

            assertNull(state.dialog)
            assertEquals(TrackingMode.LEVEL, form.trackingMode)
        }
    }

    @Test
    fun `turning always on hand off to a mode a batch doesn't fit asks for that batch only`() {
        val water = thigh.copy(trackingMode = TrackingMode.ALWAYS_ON_HAND, keepStockedMin = null)
        val levelBatch = freezerBatch.copy(amount = null, level = Level.FULL)
        repository.details.value = mapOf(thigh.id to thighDetail.copy(ingredient = water))
        repository.stock.value = mapOf(thigh.id to listOf(fridgeBatch, levelBatch))
        test {
            viewModel.onAlwaysOnHandChange(false)

            val prompt = state.dialog as DetailDialog.StockPrompt
            assertEquals(TrackingMode.EXACT, prompt.target)
            assertEquals(listOf(101L), prompt.batches.map { it.id })
        }
    }

    // ---- Base unit ----------------------------------------------------------------------

    private val thighWithMin = thighDetail.copy(ingredient = thigh.copy(keepStockedMin = 500.0))

    private val egg = Ingredient(
        id = 12,
        name = "Egg",
        categoryId = produce.id,
        trackingMode = TrackingMode.EXACT,
        baseUnit = BaseUnit.EACH,
        eachUnitName = "egg",
        usualLocation = Location.FRIDGE,
        fridgeDays = 35,
        shelfLifeSource = ShelfLifeSource.FOODKEEPER,
        seedKey = "egg",
    )
    private val eggDetail = IngredientDetail(
        ingredient = egg,
        category = produce,
        aliases = emptyList(),
        units = listOf(IngredientUnit(4, egg.id, "dozen", 12.0, isSeeded = true)),
    )

    @Test
    fun `a new base unit without stock drops units and the minimum, and saves the units restated`() {
        repository.details.value = mapOf(thigh.id to thighWithMin)
        test {
            viewModel.onBaseUnitChange(BaseUnit.MILLILITRE)

            assertNull(state.dialog)
            assertEquals(BaseUnit.MILLILITRE, state.baseUnit)
            assertEquals(emptyList<UnitRow>(), form.units)
            assertTrue(form.keepStocked)
            assertEquals("", form.keepStockedMinText)
            assertEquals(SavedUnit(BaseUnit.GRAM, null), state.unitsClearedFrom)
            assertTrue(state.isDirty)
            assertFalse(state.canSave)

            viewModel.onKeepStockedMinChange("250")
            viewModel.onAddUnit("cup", 240.0)
            viewModel.onSave()

            val update = repository.updates.single()
            assertEquals(thigh.copy(baseUnit = BaseUnit.MILLILITRE, keepStockedMin = 250.0), update.ingredient)
            assertEquals(listOf(UnitEdit("cup", 240.0)), update.units)
            assertEquals(emptyMap<Long, StockCount>(), update.stock)
        }
    }

    @Test
    fun `an exact ingredient in stock asks for amounts in the new unit before changing it`() {
        repository.stock.value = mapOf(thigh.id to listOf(fridgeBatch, freezerBatch))
        test {
            viewModel.onBaseUnitChange(BaseUnit.EACH)

            val prompt = state.dialog as DetailDialog.StockPrompt
            assertEquals(TrackingMode.EXACT, prompt.target)
            assertEquals(BaseUnit.EACH, prompt.baseUnit)
            assertNull(prompt.eachUnitName)
            assertEquals(BaseUnit.GRAM, prompt.currentBaseUnit)
            assertEquals(listOf(450.0, 900.0), prompt.batches.map { it.amount })
            assertEquals(BaseUnit.GRAM, form.baseUnit)

            val counts = mapOf(100L to StockCount.Amount(3.0), 101L to StockCount.Amount(6.0))
            viewModel.onStockConfirmed(counts)
            assertNull(state.dialog)
            assertEquals(BaseUnit.EACH, form.baseUnit)
            // Each needs its unit named before it can be saved.
            assertTrue(form.eachUnitNameMissing)
            assertFalse(state.canSave)

            viewModel.onEachUnitNameChange("  thigh ")
            assertTrue(state.canSave)
            viewModel.onSave()

            val update = repository.updates.single()
            assertEquals(thigh.copy(baseUnit = BaseUnit.EACH, eachUnitName = "thigh"), update.ingredient)
            assertEquals(emptyList<UnitEdit>(), update.units)
            assertEquals(counts, update.stock)
        }
    }

    @Test
    fun `cancelling the stock prompt keeps the old unit, units and minimum`() {
        repository.details.value = mapOf(thigh.id to thighWithMin)
        repository.stock.value = mapOf(thigh.id to listOf(fridgeBatch))
        test {
            viewModel.onBaseUnitChange(BaseUnit.MILLILITRE)
            viewModel.onDialogDismissed()

            assertNull(state.dialog)
            assertEquals(BaseUnit.GRAM, form.baseUnit)
            assertEquals(2, form.units.size)
            assertEquals("500", form.keepStockedMinText)
            assertFalse(state.isDirty)
        }
    }

    @Test
    fun `switching back to the saved unit restores units, minimum and unit name`() {
        repository.details.value = mapOf(egg.id to eggDetail.copy(ingredient = egg.copy(keepStockedMin = 6.0)))
        test(id = egg.id) {
            viewModel.onBaseUnitChange(BaseUnit.GRAM)
            assertEquals(SavedUnit(BaseUnit.EACH, "egg"), state.unitsClearedFrom)

            viewModel.onBaseUnitChange(BaseUnit.EACH)

            assertEquals("egg", form.eachUnitName)
            assertEquals(listOf("dozen"), form.units.map { it.unit })
            assertEquals("6", form.keepStockedMinText)
            assertNull(state.unitsClearedFrom)
            assertFalse(state.isDirty)
        }
    }

    @Test
    fun `keep stocked comes back when a unit change is the last step back to the saved state`() {
        repository.details.value = mapOf(thigh.id to thighWithMin)
        test {
            viewModel.onTrackingModeChange(TrackingMode.LEVEL)
            viewModel.onBaseUnitChange(BaseUnit.MILLILITRE)
            viewModel.onTrackingModeChange(TrackingMode.EXACT)
            assertFalse(form.keepStocked)

            viewModel.onBaseUnitChange(BaseUnit.GRAM)

            assertTrue(form.keepStocked)
            assertEquals("500", form.keepStockedMinText)
            assertFalse(state.isDirty)
        }
    }

    @Test
    fun `renaming the each unit alone needs no counts or units`() {
        repository.details.value = mapOf(egg.id to eggDetail)
        repository.stock.value = mapOf(egg.id to listOf(fridgeBatch))
        test(id = egg.id) {
            viewModel.onEachUnitNameChange("")
            assertFalse(state.canSave)

            viewModel.onEachUnitNameChange("large egg")
            viewModel.onSave()

            assertNull(state.dialog)
            val update = repository.updates.single()
            assertEquals(egg.copy(eachUnitName = "large egg"), update.ingredient)
            assertNull(update.units)
            assertEquals(emptyMap<Long, StockCount>(), update.stock)
        }
    }

    @Test
    fun `a level ingredient in stock changes unit without asking`() {
        repository.stock.value = mapOf(chiliCrisp.id to listOf(fridgeBatch))
        test(id = chiliCrisp.id) {
            viewModel.onBaseUnitChange(BaseUnit.GRAM)

            assertNull(state.dialog)
            assertNull(state.unitsClearedFrom)
            viewModel.onSave()

            val update = repository.updates.single()
            assertEquals(chiliCrisp.copy(baseUnit = BaseUnit.GRAM), update.ingredient)
            assertEquals(emptyList<UnitEdit>(), update.units)
            assertEquals(emptyMap<Long, StockCount>(), update.stock)
        }
    }

    @Test
    fun `after a unit change, going back to exact asks for amounts in the new unit`() {
        repository.stock.value = mapOf(thigh.id to listOf(fridgeBatch))
        test {
            viewModel.onBaseUnitChange(BaseUnit.MILLILITRE)
            viewModel.onStockConfirmed(mapOf(100L to StockCount.Amount(400.0)))
            viewModel.onTrackingModeChange(TrackingMode.LEVEL)
            viewModel.onStockConfirmed(mapOf(100L to StockCount.AtLevel(Level.LOW)))

            viewModel.onTrackingModeChange(TrackingMode.EXACT)

            val prompt = state.dialog as DetailDialog.StockPrompt
            assertEquals(TrackingMode.EXACT, prompt.target)
            assertEquals(BaseUnit.MILLILITRE, prompt.baseUnit)
            assertEquals(TrackingMode.LEVEL, form.trackingMode)
        }
    }

    @Test
    fun `levels already given still hold when the unit changes`() {
        repository.stock.value = mapOf(thigh.id to listOf(fridgeBatch))
        test {
            val levels = mapOf(100L to StockCount.AtLevel(Level.FULL))
            viewModel.onTrackingModeChange(TrackingMode.LEVEL)
            viewModel.onStockConfirmed(levels)

            viewModel.onBaseUnitChange(BaseUnit.MILLILITRE)

            assertNull(state.dialog)
            assertEquals(levels, form.stock)
        }
    }

    @Test
    fun `a batch added after the unit change is asked for again on save`() {
        repository.stock.value = mapOf(thigh.id to listOf(fridgeBatch))
        test {
            viewModel.onBaseUnitChange(BaseUnit.MILLILITRE)
            viewModel.onStockConfirmed(mapOf(100L to StockCount.Amount(400.0)))
            repository.stock.value = mapOf(thigh.id to listOf(fridgeBatch, freezerBatch))

            viewModel.onSave()

            assertTrue(repository.updates.isEmpty())
            val prompt = state.dialog as DetailDialog.StockPrompt
            assertEquals(BaseUnit.MILLILITRE, prompt.baseUnit)
            assertEquals(listOf(100L, 101L), prompt.batches.map { it.id })
        }
    }

    // ---- Saving -------------------------------------------------------------------------

    @Test
    fun `save sends the edited ingredient and leaves`() = test {
        viewModel.onCategoryChange(produce.id)
        viewModel.onProteinChange(null)
        viewModel.onShelfLifeChange(Location.FRIDGE, 3)
        viewModel.onKeepStockedChange(true)
        viewModel.onKeepStockedMinChange("600")
        viewModel.onSave()

        val update = repository.updates.single()
        assertEquals(
            thigh.copy(categoryId = produce.id, protein = null, fridgeDays = 3, keepStockedMin = 600.0),
            update.ingredient,
        )
        assertNull(update.aliases)
        assertNull(update.units)
        assertEquals(emptyMap<Long, StockCount>(), update.stock)
        assertEquals(listOf<DetailEvent>(DetailEvent.Saved), events)
    }

    @Test
    fun `save sends aliases and units only when they changed`() = test {
        viewModel.onRemoveAlias("thigh fillet")
        viewModel.onAddUnit("cup", 140.0)
        viewModel.onSave()

        val update = repository.updates.single()
        assertEquals(listOf("boneless thigh"), update.aliases)
        assertEquals(
            listOf(UnitEdit("package", 900.0), UnitEdit("thigh", 150.0), UnitEdit("cup", 140.0)),
            update.units,
        )
    }

    @Test
    fun `save does nothing without changes`() = test {
        viewModel.onSave()
        assertTrue(repository.updates.isEmpty())
    }

    @Test
    fun `a taken alias on save shows a message and keeps the form`() = test {
        repository.onUpdate = { throw SQLiteConstraintException("UNIQUE constraint failed") }
        viewModel.onAddAlias("thigh meat")
        viewModel.onSave()

        assertEquals(listOf<DetailEvent>(DetailEvent.Message(DetailMessage.AliasTaken)), events)
        assertTrue(state.isDirty)
        assertFalse(state.isBusy)
    }

    @Test
    fun `a save the repository refuses shows a message instead of crashing`() = test {
        repository.onUpdate = { throw IllegalArgumentException("batch 100 needs its current level") }
        viewModel.onCategoryChange(produce.id)
        viewModel.onSave()

        assertEquals(listOf<DetailEvent>(DetailEvent.Message(DetailMessage.SaveFailed)), events)
        assertTrue(state.isDirty)
        assertFalse(state.isBusy)
    }

    // ---- Reset --------------------------------------------------------------------------

    private val editedThigh = thigh.copy(userModified = true, fridgeDays = 5, shelfLifeSource = ShelfLifeSource.CUSTOM)

    private fun withEditedThigh(block: suspend TestScope.() -> Unit) {
        repository.details.value = mapOf(thigh.id to thighDetail.copy(ingredient = editedThigh))
        test(block = block)
    }

    @Test
    fun `reset asks first and says when unsaved edits will be lost`() = withEditedThigh {
        viewModel.onResetClick()
        assertEquals(DetailDialog.ConfirmReset(discardsEdits = false), state.dialog)

        viewModel.onDialogDismissed()
        viewModel.onUsualLocationChange(Location.FREEZER)
        viewModel.onResetClick()
        assertEquals(DetailDialog.ConfirmReset(discardsEdits = true), state.dialog)
        assertTrue(repository.resets.isEmpty())
    }

    @Test
    fun `a reset reloads the form from the seeded values`() = withEditedThigh {
        repository.onReset = { id, _ ->
            repository.details.value = mapOf(id to thighDetail)
            ResetIngredientResult.Reset
        }
        viewModel.onUsualLocationChange(Location.FREEZER)
        viewModel.onResetClick()
        viewModel.onResetConfirmed()

        assertEquals(listOf(thigh.id to emptyMap<Long, StockCount>()), repository.resets)
        assertEquals(2, form.fridgeDays)
        assertEquals(Location.FRIDGE, form.usualLocation)
        assertFalse(state.isDirty)
        assertFalse(state.canReset)
        assertEquals(SourceBadge.HEALTH_CANADA, state.shelfLifeBadge)
        assertEquals(listOf<DetailEvent>(DetailEvent.Message(DetailMessage.ResetDone)), events)
    }

    @Test
    fun `a reset that changes tracking while in stock asks for counts and tries again`() = withEditedThigh {
        repository.onReset = { _, stock ->
            if (stock.isEmpty()) {
                ResetIngredientResult.NeedsStock(TrackingMode.LEVEL, BaseUnit.GRAM, listOf(fridgeBatch))
            } else {
                ResetIngredientResult.Reset
            }
        }
        viewModel.onResetConfirmed()

        val prompt = state.dialog as DetailDialog.StockPrompt
        assertTrue(prompt.forReset)
        assertEquals(TrackingMode.LEVEL, prompt.target)

        viewModel.onStockConfirmed(mapOf(100L to StockCount.AtLevel(Level.FULL)))
        assertEquals(mapOf(100L to StockCount.AtLevel(Level.FULL)), repository.resets.last().second)
        assertEquals(2, repository.resets.size)
        // A reset doesn't change the form's tracking mode by itself; the reload does.
        assertEquals(TrackingMode.EXACT, form.trackingMode)
    }

    @Test
    fun `a reset conflict names the ingredients in the way`() = withEditedThigh {
        val other = thigh.copy(id = 12, name = "Thigh (mine)")
        repository.onReset = { _, _ ->
            ResetIngredientResult.Conflict(
                name = DuplicateIngredient(other, "Chicken thigh", null),
                aliases = listOf(DuplicateIngredient(other, "boneless thigh", "boneless thigh")),
            )
        }
        viewModel.onResetConfirmed()

        assertEquals(listOf<DetailEvent>(DetailEvent.Message(DetailMessage.ResetConflict(listOf("Thigh (mine)")))), events)
    }

    @Test
    fun `a reset with nothing in the seed says so`() = withEditedThigh {
        repository.onReset = { _, _ -> ResetIngredientResult.NotInSeed }
        viewModel.onResetConfirmed()

        assertEquals(listOf<DetailEvent>(DetailEvent.Message(DetailMessage.ResetNotInSeed)), events)
        assertFalse(state.isBusy)
    }

    // ---- Delete -------------------------------------------------------------------------

    private val chiliUsage = IngredientUsage(
        recipes = listOf(RecipeRef(1, "Dan dan noodles")),
        inventoryItems = mapOf(Location.PANTRY to 1),
        groceryItems = 1,
        substitutions = 2,
    )

    @Test
    fun `only a custom ingredient can be deleted`() {
        test { assertFalse(state.canDelete) }
        repository.details.value += thigh.id to thighDetail.copy(ingredient = thigh.copy(userModified = true))
        test { assertFalse(state.canDelete) }
        test(id = chiliCrisp.id) { assertTrue(state.canDelete) }
    }

    @Test
    fun `delete does nothing on a seeded ingredient`() = test {
        viewModel.onDeleteClick()
        viewModel.onDeleteConfirmed()

        assertNull(state.dialog)
        assertTrue(repository.deletes.isEmpty())
        assertTrue(events.isEmpty())
    }

    @Test
    fun `delete asks first and says when unsaved edits will be lost`() = test(id = chiliCrisp.id) {
        viewModel.onDeleteClick()
        assertEquals(DetailDialog.ConfirmDelete(discardsEdits = false), state.dialog)

        viewModel.onDialogDismissed()
        viewModel.onUsualLocationChange(Location.FRIDGE)
        viewModel.onDeleteClick()
        assertEquals(DetailDialog.ConfirmDelete(discardsEdits = true), state.dialog)
        assertTrue(repository.deletes.isEmpty())
    }

    @Test
    fun `an ingredient in use can't be deleted and the dialog says where it's used`() = test(id = chiliCrisp.id) {
        repository.usage[chiliCrisp.id] = chiliUsage
        viewModel.onDeleteClick()

        assertEquals(DetailDialog.DeleteBlocked(chiliUsage), state.dialog)
        assertTrue(repository.deletes.isEmpty())
        assertFalse(state.isBusy)
    }

    @Test
    fun `confirming deletes the ingredient and leaves without showing Not found`() = test(id = chiliCrisp.id) {
        val states = mutableListOf<IngredientDetailUiState>()
        val recorder = launch { subject.uiState.collect { states += it } }
        viewModel.onDeleteClick()
        viewModel.onDeleteConfirmed()
        settle()
        recorder.cancel()

        assertEquals(listOf(chiliCrisp.id), repository.deletes)
        assertFalse(chiliCrisp.id in repository.details.value)
        assertEquals(listOf<DetailEvent>(DetailEvent.Deleted), events)
        assertNull(state.dialog)
        assertFalse(states.any { it is IngredientDetailUiState.NotFound })
    }

    @Test
    fun `an ingredient used since Delete was tapped is not deleted`() = test(id = chiliCrisp.id) {
        viewModel.onDeleteClick()
        repository.usage[chiliCrisp.id] = chiliUsage
        viewModel.onDeleteConfirmed()

        assertEquals(DetailDialog.DeleteBlocked(chiliUsage), state.dialog)
        assertTrue(chiliCrisp.id in repository.details.value)
        assertTrue(events.isEmpty())
        assertFalse(state.isBusy)
    }

    @Test
    fun `an ingredient already gone counts as deleted`() = test(id = chiliCrisp.id) {
        repository.onDelete = { DeleteIngredientResult.NotFound }
        viewModel.onDeleteClick()
        viewModel.onDeleteConfirmed()

        assertEquals(listOf<DetailEvent>(DetailEvent.Deleted), events)
    }

    @Test
    fun `a refused or failed delete says so and changes nothing`() = test(id = chiliCrisp.id) {
        repository.onDelete = { DeleteIngredientResult.Seeded }
        viewModel.onDeleteClick()
        viewModel.onDeleteConfirmed()
        repository.onDelete = { throw SQLiteException("disk full") }
        viewModel.onDeleteClick()
        viewModel.onDeleteConfirmed()

        val failed = DetailEvent.Message(DetailMessage.DeleteFailed)
        assertEquals(listOf<DetailEvent>(failed, failed), events)
        assertEquals("Chili crisp", state.name)
        assertFalse(state.isBusy)
    }

    // ---- Substitutions ------------------------------------------------------------------

    private fun substitution(
        id: Long,
        part: String,
        source: SubstitutionSource = SubstitutionSource.USER,
        seeded: Boolean = false,
        twoWay: Boolean = false,
        reversed: Boolean = false,
        note: String? = null,
    ) = IngredientSubstitution(
        id = id,
        original = NamedAmount(thigh.id, "Chicken thigh", 1.0, "kg"),
        parts = listOf(NamedAmount(id + 100, part, 1.0, "kg")),
        note = note,
        twoWay = twoWay,
        source = source,
        seeded = seeded,
        reversed = reversed,
    )

    private fun showSubstitutions(vararg rows: IngredientSubstitution, hiddenSeeded: Int = 0) {
        substitutions.lists.value = mapOf(thigh.id to IngredientSubstitutions(rows.toList(), hiddenSeeded))
    }

    private val section get() = state.substitutions!!

    @Test
    fun `lists the ingredient's substitutions with their badges`() = test {
        showSubstitutions(
            substitution(1, "Chicken breast", source = SubstitutionSource.SEED, seeded = true, note = "cook less"),
            substitution(2, "Turkey thigh", source = SubstitutionSource.USER, seeded = true),
            substitution(3, "Tofu", twoWay = true, reversed = true),
            hiddenSeeded = 2,
        )

        assertEquals(
            listOf(SubstitutionBadge.BUILT_IN, SubstitutionBadge.EDITED, SubstitutionBadge.MINE),
            section.rows.map { it.badge },
        )
        val first = section.rows.first()
        assertEquals(1L, first.id)
        assertEquals("cook less", first.note)
        assertEquals(listOf("Chicken breast"), first.parts.map { it.name })
        assertTrue(section.rows.last().twoWay)
        assertEquals(2, section.hiddenSeeded)
        assertNull(section.pendingUndo)
    }

    @Test
    fun `an ingredient with no substitutions has an empty section`() = test {
        assertEquals(SubstitutionsSection(emptyList(), hiddenSeeded = 0), state.substitutions)
    }

    @Test
    fun `deleting a substitution offers undo, which puts it back`() = test {
        showSubstitutions(substitution(1, "Chicken breast"))

        viewModel.onDeleteSubstitution(1)

        assertEquals(listOf(1L), substitutions.deleted)
        val undo = section.pendingUndo!!
        assertFalse(undo.hidden)
        assertFalse(state.isDirty)

        viewModel.onUndoDeleteSubstitution(undo.token)

        val undone = substitutions.undone.single() as DeleteSubstitutionResult.Deleted
        assertEquals(1L, undone.substitution.id)
        assertNull(section.pendingUndo)
        assertFalse(section.isBusy)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `deleting a seeded substitution hides it`() = test {
        substitutions.seededIds += 1
        showSubstitutions(substitution(1, "Chicken breast", source = SubstitutionSource.SEED, seeded = true))

        viewModel.onDeleteSubstitution(1)
        viewModel.onUndoDeleteSubstitution(section.pendingUndo!!.token)

        assertEquals(listOf<DeleteSubstitutionResult>(DeleteSubstitutionResult.Hidden(1)), substitutions.undone)
    }

    @Test
    fun `only the latest delete can be undone`() = test {
        showSubstitutions(substitution(1, "Chicken breast"), substitution(2, "Tofu"))

        viewModel.onDeleteSubstitution(1)
        val first = section.pendingUndo!!.token
        viewModel.onDeleteSubstitution(2)
        val second = section.pendingUndo!!.token

        viewModel.onUndoDeleteSubstitution(first)
        assertTrue(substitutions.undone.isEmpty())

        viewModel.onUndoDeleteSubstitution(second)
        assertEquals(2L, (substitutions.undone.single() as DeleteSubstitutionResult.Deleted).substitution.id)
    }

    @Test
    fun `dismissing the undo snackbar keeps the delete`() = test {
        showSubstitutions(substitution(1, "Chicken breast"))
        viewModel.onDeleteSubstitution(1)
        val token = section.pendingUndo!!.token

        viewModel.onUndoSubstitutionDismissed(token)
        viewModel.onUndoDeleteSubstitution(token)

        assertNull(section.pendingUndo)
        assertTrue(substitutions.undone.isEmpty())
    }

    @Test
    fun `an undo that fails says so`() = test {
        substitutions.undoSucceeds = false
        showSubstitutions(substitution(1, "Chicken breast"))

        viewModel.onDeleteSubstitution(1)
        viewModel.onUndoDeleteSubstitution(section.pendingUndo!!.token)

        assertEquals(listOf<DetailEvent>(DetailEvent.Message(DetailMessage.SubstitutionUndoFailed)), events)
    }

    @Test
    fun `a failed delete says so and offers no undo`() = test {
        substitutions.failDelete = true
        showSubstitutions(substitution(1, "Chicken breast"))

        viewModel.onDeleteSubstitution(1)

        assertEquals(listOf<DetailEvent>(DetailEvent.Message(DetailMessage.SubstitutionChangeFailed)), events)
        assertNull(section.pendingUndo)
        assertFalse(section.isBusy)
    }

    @Test
    fun `restoring hidden substitutions says how many came back`() = test {
        substitutions.restoreCount = 2
        showSubstitutions(hiddenSeeded = 2)

        viewModel.onRestoreHiddenSubstitutions()

        assertEquals(listOf(thigh.id), substitutions.restored)
        assertEquals(listOf<DetailEvent>(DetailEvent.Message(DetailMessage.SubstitutionsRestored(2))), events)
    }

    @Test
    fun `substitution changes leave unsaved form edits alone`() = test {
        showSubstitutions(substitution(1, "Chicken breast"))
        viewModel.onUsualLocationChange(Location.FREEZER)

        viewModel.onDeleteSubstitution(1)

        assertTrue(state.isDirty)
        assertEquals(Location.FREEZER, form.usualLocation)
    }

    private companion object {
        fun category(id: Long, name: String, sortOrder: Int) = Category(
            id = id,
            name = name,
            sortOrder = sortOrder,
            defaultTrackingMode = TrackingMode.EXACT,
            defaultBaseUnit = BaseUnit.GRAM,
            defaultLocation = Location.FRIDGE,
        )

        fun batch(id: Long, location: Location, amount: Double) = InventoryItem(
            id = id,
            kind = InventoryKind.INGREDIENT,
            ingredientId = 5,
            location = location,
            amount = amount,
            useBy = null,
            addedAt = Instant.EPOCH,
        )
    }
}
