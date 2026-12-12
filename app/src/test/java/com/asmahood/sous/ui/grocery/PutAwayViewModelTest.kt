package com.asmahood.sous.ui.grocery

import android.database.sqlite.SQLiteException
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.data.grocery.PutAwayDraft
import com.asmahood.sous.data.grocery.PutAwayProblem
import com.asmahood.sous.data.grocery.PutAwayQuantity
import com.asmahood.sous.data.grocery.PutAwayResult
import com.asmahood.sous.data.grocery.PutAwayRow
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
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
class PutAwayViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val meat = category(1, "Meat")

    private val chicken = groceryIngredient(1, "Chicken thighs").copy(fridgeDays = 2, freezerDays = 90)
    private val paprika = groceryIngredient(2, "Paprika", trackingMode = TrackingMode.LEVEL)
        .copy(usualLocation = Location.PANTRY, pantryDays = 365)
    private val cilantro = groceryIngredient(3, "Cilantro").copy(fridgeDays = 7)
    private val eggs = groceryIngredient(4, "Eggs", baseUnit = BaseUnit.EACH, eachUnitName = "egg").copy(fridgeDays = 21)

    private val curry = source(7, TODAY.plusDays(5), "Curry", 500.0)

    private val draft = PutAwayDraft(
        today = TODAY,
        rows = listOf(
            PutAwayDraft.ingredientRow(0, chicken, 500.0, "g", listOf(curry), offList = false, today = TODAY),
            PutAwayDraft.ingredientRow(1, paprika, null, null, emptyList(), offList = false, today = TODAY),
            PutAwayDraft.ingredientRow(2, cilantro, 1.0, "bunch", emptyList(), offList = false, today = TODAY),
            PutAwayRow.TextRow(3, "Paper towels", 2.0, "roll"),
        ),
        cartEntryIds = setOf(1, 2, 3, 4),
        manualItemIds = setOf(9),
    )

    private val fakeRepository = FakePutAwayRepository(draft).apply { ingredients[eggs.id] = eggs }
    private val catalog = FakeCatalogRepository().apply {
        details.value = listOf(chicken, paprika, cilantro, eggs).associate { it.id to detail(it) }
        catalog.value = listOf(CategoryWithIngredients(meat, listOf(chicken, paprika, cilantro, eggs)))
    }
    private val fakeStore = PutAwayUndoStore()
    private val subject by lazy { PutAwayViewModel(fakeRepository, catalog, fakeStore) }
    private val received = mutableListOf<PutAwayMessage>()

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val viewModel get() = subject.also { settle() }

    /** The fakes and messages, likewise: what they recorded after the work queued so far. */
    private val repository get() = settle().let { fakeRepository }
    private val store get() = settle().let { fakeStore }
    private val messages: List<PutAwayMessage> get() = settle().let { received }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private fun detail(ingredient: Ingredient, vararg units: Pair<String, Double>) = IngredientDetail(
        ingredient = ingredient,
        category = meat,
        aliases = emptyList(),
        units = units.mapIndexed { i, (unit, factor) -> IngredientUnit(i.toLong() + 1, ingredient.id, unit, factor) },
    )

    private fun run(block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.messages.collect { received += it } }
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collector.cancel()
        }
    }

    private val state get() = viewModel.uiState
    private fun row(key: Int) = state.rows.first { it.key == key }
    private fun amount(key: Int) = row(key).amount as PutAwayAmountUi.Amount

    @Test
    fun `rows start with the amount, the usual location and the estimated use-by`() = run {
        assertTrue(state.isLoaded)
        assertEquals(listOf(0, 1, 2), state.rows.map { it.key })
        val chickenRow = row(0)
        assertEquals("500", amount(0).text)
        assertEquals("g", amount(0).unit)
        assertEquals(Location.FRIDGE, chickenRow.location)
        assertEquals(TODAY.plusDays(2), chickenRow.useBy)
        assertNull(chickenRow.problem)
        assertFalse(state.hasChanges)
    }

    @Test
    fun `a level-tracked row goes away Full`() = run {
        assertEquals(PutAwayAmountUi.Full, row(1).amount)
        assertEquals(Location.PANTRY, row(1).location)
    }

    @Test
    fun `plain text items are listed as not stored`() = run {
        assertEquals(listOf("Paper towels"), state.textRows.map { it.text })
        assertNotNull(state.textRows.single().amount)
    }

    @Test
    fun `a unit the ingredient can't take is swapped for its default and flagged`() = run {
        assertEquals("1", amount(2).text)
        assertEquals("g", amount(2).unit)
        assertEquals(PutAwayRowProblem.PICK_UNIT, row(2).problem)

        viewModel.onUnitChange(2, "kg")

        assertEquals("kg", amount(2).unit)
        assertNull(row(2).problem)
    }

    @Test
    fun `a plain count of an each ingredient is its each unit, not a unit to pick`() {
        repository.draft = PutAwayDraft(
            today = TODAY,
            rows = listOf(PutAwayDraft.ingredientRow(0, eggs, 6.0, null, emptyList(), offList = false, today = TODAY)),
            cartEntryIds = setOf(1),
            manualItemIds = emptySet(),
        )
        run {
            assertEquals("6", amount(0).text)
            assertEquals("egg", amount(0).unit)
            assertNull(row(0).problem)
        }
    }

    @Test
    fun `a row needed after its fridge use-by suggests the freezer`() = run {
        val suggestion = checkNotNull(row(0).freezerSuggestion)
        assertEquals(curry, suggestion.meal)
        assertEquals(TODAY.plusDays(2), suggestion.fridgeUseBy)
        assertNull(row(0).thaw)
    }

    @Test
    fun `Freeze instead moves it to the freezer, with a thaw reminder the day before`() = run {
        viewModel.onFreezeInstead(0)

        assertEquals(Location.FREEZER, row(0).location)
        assertNull(row(0).freezerSuggestion)
        assertEquals(TODAY.plusDays(90), row(0).useBy)
        assertEquals(PutAwayThaw(TODAY.plusDays(4), "Curry"), row(0).thaw)
        assertTrue(state.hasChanges)
    }

    @Test
    fun `the use-by can be set, reset, and is estimated again on a move`() = run {
        viewModel.onUseByChange(0, TODAY.plusDays(3))
        assertEquals(TODAY.plusDays(3), row(0).useBy)
        assertTrue(row(0).useByChosen)

        viewModel.onResetUseBy(0)
        assertEquals(TODAY.plusDays(2), row(0).useBy)
        assertFalse(row(0).useByChosen)

        viewModel.onUseByChange(0, TODAY.plusDays(3))
        viewModel.onLocationChange(0, Location.FREEZER)
        assertEquals(TODAY.plusDays(90), row(0).useBy)
        assertFalse(row(0).useByChosen)
    }

    @Test
    fun `somewhere it isn't usually kept needs a use-by before confirm`() = run {
        viewModel.onUnitChange(2, "g")
        viewModel.onLocationChange(1, Location.FREEZER)
        assertTrue(row(1).needsUseBy)

        viewModel.confirm()

        assertTrue(repository.confirmed.isEmpty())
        assertEquals(listOf(PutAwayMessage.CHECK_ROWS), messages)

        viewModel.onUseByChange(1, TODAY.plusDays(30))
        assertFalse(row(1).needsUseBy)
    }

    @Test
    fun `confirm waits for a unit and an amount`() = run {
        viewModel.onAmountChange(0, "")

        viewModel.confirm()

        assertTrue(repository.confirmed.isEmpty())
        assertEquals(PutAwayRowProblem.NEEDS_AMOUNT, row(0).problem)
        assertEquals(PutAwayRowProblem.PICK_UNIT, row(2).problem)
        assertEquals(listOf(PutAwayMessage.CHECK_ROWS), messages)

        viewModel.onAmountChange(0, "0,75")
        assertNull(row(0).problem)
        assertEquals("0,75", amount(0).text)
    }

    @Test
    fun `confirm saves the amounts as entered and offers the undo`() = run {
        viewModel.onAmountChange(0, "0,75")
        viewModel.onUnitChange(0, "kg")
        viewModel.onUnitChange(2, "g")
        viewModel.onAmountChange(2, "30")

        viewModel.confirm()

        val sent = repository.confirmed.single().ingredientRows
        assertEquals(PutAwayQuantity.Amount(0.75, "kg"), sent[0].quantity)
        assertEquals(PutAwayQuantity.Full, sent[1].quantity)
        assertEquals(PutAwayQuantity.Amount(30.0, "g"), sent[2].quantity)
        assertTrue(state.done)
        val pending = checkNotNull(store.pending.value)
        assertEquals(3, pending.stored)
        assertEquals(1, pending.cleared)
    }

    @Test
    fun `problems from confirm show on their rows`() = run {
        viewModel.onUnitChange(2, "g")
        catalog.details.value += cilantro.id to detail(cilantro, "bunch" to 30.0)
        repository.onConfirm = {
            PutAwayResult.Invalid(mapOf(0 to PutAwayProblem.IngredientNotFound, 2 to PutAwayProblem.NeedsConversion("g", BaseUnit.GRAM)))
        }

        viewModel.confirm()

        assertEquals(PutAwayRowProblem.INGREDIENT_GONE, row(0).problem)
        assertEquals(PutAwayRowProblem.PICK_UNIT, row(2).problem)
        assertTrue(amount(2).unitChoices.contains("bunch"))
        assertFalse(state.done)
        assertNull(store.pending.value)
        assertEquals(listOf(PutAwayMessage.CHECK_ROWS), messages)
    }

    @Test
    fun `a failed save keeps the rows`() = run {
        viewModel.onUnitChange(2, "g")
        repository.onConfirm = { throw SQLiteException("disk full") }

        viewModel.confirm()

        assertFalse(state.done)
        assertFalse(state.isSaving)
        assertEquals(listOf(PutAwayMessage.SAVE_FAILED), messages)
        assertEquals(3, state.rows.size)
    }

    @Test
    fun `an item bought off the list is searched for, added and removable`() = run {
        viewModel.onStartSearch()
        assertTrue(state.searching)
        viewModel.onQueryChange("egg")
        assertEquals(listOf("Eggs"), state.results.map { it.name })

        viewModel.onPick(eggs.id)

        assertFalse(state.searching)
        assertEquals("", state.query)
        val added = state.rows.last()
        assertEquals("Eggs", added.name)
        assertTrue(added.offList)
        assertEquals("", (added.amount as PutAwayAmountUi.Amount).text)
        assertEquals("egg", added.amount.unit)
        assertTrue(state.hasChanges)

        viewModel.onRemove(added.key)
        assertEquals(listOf(0, 1, 2), state.rows.map { it.key })
    }

    @Test
    fun `a new ingredient comes back as an off-list row`() = run {
        viewModel.onStartSearch()
        viewModel.onNewIngredient(eggs.id)

        assertEquals("Eggs", state.rows.last().name)
        assertFalse(state.searching)
    }

    @Test
    fun `a new ingredient back before the cart loads is added once it has`() {
        val gate = CompletableDeferred<Unit>()
        repository.prepareGate = gate
        run {
            viewModel.onNewIngredient(eggs.id)
            assertFalse(state.isLoaded)

            gate.complete(Unit)

            assertEquals("Eggs", state.rows.last().name)
            assertTrue(state.rows.last().offList)
        }
    }

    @Test
    fun `small amounts start unrounded to zero`() {
        repository.draft = PutAwayDraft(
            today = TODAY,
            rows = listOf(
                PutAwayDraft.ingredientRow(0, chicken, 0.125, "kg", emptyList(), offList = false, today = TODAY),
                PutAwayDraft.ingredientRow(1, cilantro, 0.0004, "kg", emptyList(), offList = false, today = TODAY),
            ),
            cartEntryIds = setOf(1),
            manualItemIds = emptySet(),
        )
        run {
            assertEquals("0.125", amount(0).text)
            assertEquals("0.0004", amount(1).text)
        }
    }

    @Test
    fun `an ingredient gone before it's added says so`() = run {
        viewModel.onPick(99)

        assertEquals(3, state.rows.size)
        assertEquals(listOf(PutAwayMessage.INGREDIENT_GONE), messages)
    }

    @Test
    fun `an empty cart has nothing to confirm`() {
        repository.draft = PutAwayDraft(TODAY, emptyList(), emptySet(), emptySet())
        run {
            assertTrue(state.isEmpty)
            assertFalse(state.canConfirm)
        }
    }
}
