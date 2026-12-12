package com.asmahood.sous.ui.ingredient

import android.database.sqlite.SQLiteConstraintException
import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.data.substitution.IngredientSubstitution
import com.asmahood.sous.data.substitution.IngredientSubstitutions
import com.asmahood.sous.data.substitution.NamedAmount
import com.asmahood.sous.data.substitution.SaveSubstitutionResult
import com.asmahood.sous.data.substitution.SubstitutionAmount
import com.asmahood.sous.data.substitution.SubstitutionDraft
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.SubstitutionSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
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
class SubstitutionFormViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val catalog = FakeCatalogRepository()
    private val fakeSubstitutions = FakeSubstitutionRepository()
    private lateinit var subject: SubstitutionFormViewModel

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val viewModel get() = settle().let { subject }

    /** The substitutions fake, likewise: what it recorded, and its answers set, after the work queued so far. */
    private val substitutions get() = settle().let { fakeSubstitutions }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private val dairy = Category(
        id = 1,
        name = "Dairy",
        sortOrder = 0,
        defaultTrackingMode = TrackingMode.EXACT,
        defaultBaseUnit = BaseUnit.MILLILITRE,
        defaultLocation = Location.FRIDGE,
    )
    private val buttermilk = ingredient(1, "Buttermilk")
    private val milk = ingredient(2, "Milk")
    private val lemonJuice = ingredient(3, "Lemon juice")
    private val egg = ingredient(4, "Egg", BaseUnit.EACH, eachUnitName = "egg")
    private val garlic = ingredient(5, "Garlic", BaseUnit.EACH)

    init {
        val all = listOf(buttermilk, milk, lemonJuice, egg, garlic)
        catalog.catalog.value = listOf(CategoryWithIngredients(dairy, all))
        catalog.details.value = all.associate { it.id to IngredientDetail(it, dairy, emptyList(), emptyList()) }
    }

    private fun open(ingredientId: Long = buttermilk.id, substitutionId: Long? = null) {
        val args = buildMap<String, Any> {
            put("ingredientId", ingredientId)
            substitutionId?.let { put("substitutionId", it) }
        }
        subject = SubstitutionFormViewModel(SavedStateHandle(args), catalog, fakeSubstitutions)
    }

    private val state get() = viewModel.uiState as SubstitutionFormUiState.Loaded
    private val fields get() = state.fields

    private fun pick(ingredientId: Long) {
        viewModel.onOpenPicker()
        viewModel.onPick(ingredientId)
    }

    // ---- Add ---------------------------------------------------------------------------------

    @Test
    fun `adding starts at 1 of the ingredient's base unit with no parts`() = runTest(mainDispatcherRule.dispatcher) {
        open()

        assertFalse(state.isEdit)
        assertFalse(state.showSeedWarning)
        assertEquals("Buttermilk", fields.original.name)
        assertEquals("1", fields.original.amount)
        assertEquals("ml", fields.original.unit)
        assertTrue("cup" in fields.original.units)
        assertTrue(fields.parts.isEmpty())
        assertFalse(fields.twoWay)
        assertFalse(state.isDirty)
    }

    @Test
    fun `an each ingredient without a unit name starts as a plain count, saved as each`() = runTest(mainDispatcherRule.dispatcher) {
        open(garlic.id)
        assertNull(fields.original.unit)
        pick(milk.id)

        viewModel.save()

        assertEquals("each", substitutions.created.single().original.unit)
    }

    @Test
    fun `saving with no parts shows the error and saves nothing`() = runTest(mainDispatcherRule.dispatcher) {
        open()
        assertFalse(state.errors.noParts)

        viewModel.save()

        assertTrue(state.showErrors)
        assertTrue(state.errors.noParts)
        assertTrue(substitutions.created.isEmpty())

        pick(milk.id)
        assertFalse(state.errors.noParts)
    }

    @Test
    fun `amounts that aren't above zero are errors on their fields`() = runTest(mainDispatcherRule.dispatcher) {
        open()
        pick(milk.id)
        pick(lemonJuice.id)
        val lemonKey = fields.parts[1].key
        viewModel.onOriginalAmountChange("0")
        viewModel.onPartAmountChange(lemonKey, "abc")

        viewModel.save()

        assertTrue(state.errors.originalAmount)
        assertEquals(setOf(lemonKey), state.errors.partAmounts)
        assertTrue(substitutions.created.isEmpty())

        viewModel.onOriginalAmountChange("1,5")
        viewModel.onPartAmountChange(lemonKey, "1")
        assertFalse(state.errors.any)
    }

    @Test
    fun `saving creates the draft and finishes`() = runTest(mainDispatcherRule.dispatcher) {
        open()
        viewModel.onOriginalUnitChange("cup")
        pick(milk.id)
        pick(lemonJuice.id)
        viewModel.onPartUnitChange(fields.parts[0].key, "cup")
        viewModel.onPartAmountChange(fields.parts[1].key, "1")
        viewModel.onPartUnitChange(fields.parts[1].key, "tbsp")
        viewModel.onNoteChange("  Baking only ")

        viewModel.save()

        assertEquals(
            SubstitutionDraft(
                original = SubstitutionAmount(buttermilk.id, 1.0, "cup"),
                parts = listOf(SubstitutionAmount(milk.id, 1.0, "cup"), SubstitutionAmount(lemonJuice.id, 1.0, "tbsp")),
                note = "Baking only",
                twoWay = false,
            ),
            substitutions.created.single(),
        )
        assertTrue(state.saved)
    }

    @Test
    fun `a part starts at 1 of its base unit, and can be removed`() = runTest(mainDispatcherRule.dispatcher) {
        open()
        pick(egg.id)

        val part = fields.parts.single()
        assertEquals("Egg", part.name)
        assertEquals("1", part.amount)
        assertEquals("egg", part.unit)
        assertTrue(state.isDirty)

        viewModel.onRemovePart(part.key)
        assertTrue(fields.parts.isEmpty())
        assertFalse(state.isDirty)
    }

    @Test
    fun `the picker leaves out the ingredient replaced and parts already listed`() = runTest(mainDispatcherRule.dispatcher) {
        open()
        pick(milk.id)
        viewModel.onOpenPicker()

        viewModel.onPickerQueryChange("l")

        val ids = state.picker!!.rows.map { it.id }
        assertTrue(lemonJuice.id in ids)
        assertFalse(milk.id in ids)
        assertFalse(buttermilk.id in ids)

        viewModel.onDismissPicker()
        assertNull(state.picker)
    }

    @Test
    fun `an ingredient added from the picker as new becomes a part`() = runTest(mainDispatcherRule.dispatcher) {
        open()
        viewModel.onOpenPicker()
        viewModel.onAddNewIngredient()
        assertNull(state.picker)

        viewModel.onNewIngredient(lemonJuice.id)

        assertEquals(listOf(lemonJuice.id), fields.parts.map { it.ingredientId })
        // Only once per request.
        viewModel.onNewIngredient(milk.id)
        assertEquals(1, fields.parts.size)
    }

    // ---- Two-way ------------------------------------------------------------------------------

    @Test
    fun `works both ways saves with a single part`() = runTest(mainDispatcherRule.dispatcher) {
        open()
        viewModel.onTwoWayChange(true)
        assertFalse("not offered without a part", fields.twoWay)
        pick(milk.id)

        viewModel.onTwoWayChange(true)
        viewModel.save()

        assertTrue(substitutions.created.single().twoWay)
    }

    @Test
    fun `a second part turns works both ways off`() = runTest(mainDispatcherRule.dispatcher) {
        open()
        pick(milk.id)
        viewModel.onTwoWayChange(true)

        pick(lemonJuice.id)
        assertFalse(fields.twoWay)
        assertFalse(fields.twoWayAvailable)
        viewModel.onTwoWayChange(true)
        viewModel.save()

        assertFalse(substitutions.created.single().twoWay)
    }

    // ---- Edit --------------------------------------------------------------------------------

    private fun shown(
        id: Long,
        source: SubstitutionSource,
        reversed: Boolean = false,
        twoWay: Boolean = false,
        parts: List<NamedAmount> = listOf(NamedAmount(milk.id, "Milk", 1.0, "cup"), NamedAmount(lemonJuice.id, "Lemon juice", 1.0, "tbsp")),
        original: NamedAmount = NamedAmount(buttermilk.id, "Buttermilk", 1.0, "cup"),
    ) = IngredientSubstitution(
        id = id,
        original = original,
        parts = parts,
        note = "Let it stand",
        twoWay = twoWay,
        source = source,
        seeded = source == SubstitutionSource.SEED,
        reversed = reversed,
    )

    private fun list(ingredientId: Long, vararg rows: IngredientSubstitution) {
        substitutions.lists.value = mapOf(ingredientId to IngredientSubstitutions(rows.toList(), 0))
    }

    @Test
    fun `editing a built-in substitution loads it and warns it becomes yours`() = runTest(mainDispatcherRule.dispatcher) {
        list(buttermilk.id, shown(7, SubstitutionSource.SEED))
        open(buttermilk.id, 7)

        assertTrue(state.isEdit)
        assertTrue(state.showSeedWarning)
        assertEquals("cup", fields.original.unit)
        assertEquals(listOf("Milk", "Lemon juice"), fields.parts.map { it.name })
        assertEquals(listOf("cup", "tbsp"), fields.parts.map { it.unit })
        assertEquals("Let it stand", fields.note)
        assertFalse(state.isDirty)
    }

    @Test
    fun `editing your own substitution doesn't warn`() = runTest(mainDispatcherRule.dispatcher) {
        list(buttermilk.id, shown(7, SubstitutionSource.USER))
        open(buttermilk.id, 7)

        assertFalse(state.showSeedWarning)
    }

    @Test
    fun `saving an edit updates it`() = runTest(mainDispatcherRule.dispatcher) {
        list(buttermilk.id, shown(7, SubstitutionSource.SEED))
        open(buttermilk.id, 7)
        viewModel.onPartAmountChange(fields.parts[1].key, "2")
        assertTrue(state.isDirty)

        viewModel.save()

        val (id, draft) = substitutions.updated.single()
        assertEquals(7L, id)
        assertEquals(2.0, draft.parts[1].amount, 0.0)
        assertTrue(state.saved)
    }

    @Test
    fun `a two-way substitution opened from its part's side edits the way it's stored`() = runTest(mainDispatcherRule.dispatcher) {
        // Buttermilk = milk, both ways, listed on Milk's page from its part's side.
        val stored = NamedAmount(buttermilk.id, "Buttermilk", 1.0, "cup")
        val part = NamedAmount(milk.id, "Milk", 1.0, "cup")
        list(milk.id, shown(8, SubstitutionSource.USER, reversed = true, twoWay = true, original = part, parts = listOf(stored)))
        open(milk.id, 8)

        assertEquals(buttermilk.id, fields.original.ingredientId)
        assertEquals(listOf(milk.id), fields.parts.map { it.ingredientId })
        assertTrue(fields.twoWay)

        viewModel.onNoteChange("Changed")
        viewModel.save()

        val draft = substitutions.updated.single().second
        assertEquals(buttermilk.id, draft.original.ingredientId)
        assertEquals(milk.id, draft.parts.single().ingredientId)
        assertTrue(draft.twoWay)
    }

    @Test
    fun `a stored unit outside the choices stays selectable`() = runTest(mainDispatcherRule.dispatcher) {
        val original = NamedAmount(buttermilk.id, "Buttermilk", 1.0, "carton")
        list(buttermilk.id, shown(7, SubstitutionSource.USER, original = original))
        open(buttermilk.id, 7)

        assertEquals("carton", fields.original.unit)
        assertTrue("carton" in fields.original.units)
    }

    @Test
    fun `a substitution that's gone closes the form`() = runTest(mainDispatcherRule.dispatcher) {
        open(buttermilk.id, 99)

        assertEquals(SubstitutionFormUiState.Gone, viewModel.uiState)
    }

    @Test
    fun `a substitution deleted while editing closes the form on save`() = runTest(mainDispatcherRule.dispatcher) {
        list(buttermilk.id, shown(7, SubstitutionSource.USER))
        open(buttermilk.id, 7)
        substitutions.updateResult = SaveSubstitutionResult.NotFound

        viewModel.save()

        assertEquals(SubstitutionFormUiState.Gone, viewModel.uiState)
    }

    @Test
    fun `a failed save keeps the form and says so`() = runTest(mainDispatcherRule.dispatcher) {
        open()
        pick(milk.id)
        substitutions.saveFailure = SQLiteConstraintException("FOREIGN KEY constraint failed")
        val messages = mutableListOf<SubstitutionFormMessage>()
        val collector = launch { subject.messages.toList(messages) }

        viewModel.save()
        settle()

        assertEquals(listOf(SubstitutionFormMessage.SaveFailed), messages)
        assertFalse(state.saved)
        assertFalse(state.isSaving)
        assertEquals(1, fields.parts.size)
        collector.cancel()
    }

    private fun ingredient(id: Long, name: String, baseUnit: BaseUnit = BaseUnit.MILLILITRE, eachUnitName: String? = null) =
        Ingredient(
            id = id,
            name = name,
            categoryId = dairy.id,
            trackingMode = TrackingMode.EXACT,
            baseUnit = baseUnit,
            eachUnitName = eachUnitName,
            usualLocation = Location.FRIDGE,
            fridgeDays = 7,
            shelfLifeSource = ShelfLifeSource.SOUS_ESTIMATE,
        )
}
