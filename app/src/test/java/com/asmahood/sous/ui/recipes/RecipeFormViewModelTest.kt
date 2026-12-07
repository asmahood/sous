package com.asmahood.sous.ui.recipes

import android.database.sqlite.SQLiteException
import com.asmahood.sous.data.recipe.IngredientLineDraft
import com.asmahood.sous.data.recipe.RecipeDefaults
import com.asmahood.sous.data.recipe.RecipeDraft
import com.asmahood.sous.data.recipe.RecipeField
import com.asmahood.sous.data.recipe.SaveRecipeResult
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import com.asmahood.sous.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecipeFormViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeRecipeRepository()
    private val catalog = FakeCatalogRepository()

    private fun viewModel() = RecipeFormViewModel(repository, catalog)

    @Test
    fun `opens as an untouched Main with the default leftovers days`() {
        val state = viewModel().uiState

        assertEquals(RecipeType.MAIN, state.form.type)
        assertEquals(RecipeDefaults.LEFTOVERS_KEEP_DAYS.toString(), state.form.leftoversKeepDays)
        assertTrue(state.form.hasLeftovers)
        assertFalse(state.isDirty)
        assertTrue(state.missing.isEmpty())
        assertNull(state.savedId)
    }

    @Test
    fun `editing makes the form dirty, and undoing the edit makes it clean again`() {
        val vm = viewModel()

        vm.onTypeChange(RecipeType.SIDE)
        assertTrue(vm.uiState.isDirty)

        vm.onTypeChange(RecipeType.MAIN)
        assertFalse(vm.uiState.isDirty)

        vm.onNameChange("Miso salmon")
        assertTrue(vm.uiState.isDirty)
        vm.onNameChange("")
        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `number fields keep digits only, without leading zeros, at most three`() {
        val vm = viewModel()

        vm.onServingsChange("4 people")
        assertEquals("4", vm.uiState.form.servings)
        vm.onServingsChange("0")
        assertEquals("", vm.uiState.form.servings)
        vm.onPrepMinutesChange("015")
        assertEquals("15", vm.uiState.form.prepMinutes)
        vm.onCookMinutesChange("12345")
        assertEquals("123", vm.uiState.form.cookMinutes)
        vm.onLeftoversKeepDaysChange("-2")
        assertEquals("2", vm.uiState.form.leftoversKeepDays)
    }

    @Test
    fun `saves the form as a draft, blank numbers as not set`() = runTest {
        val vm = viewModel()
        vm.onNameChange("Miso salmon")
        vm.onTypeChange(RecipeType.SIDE)
        vm.onServingsChange("4")
        vm.onCookMinutesChange("12")
        vm.onLeftoversKeepDaysChange("")
        vm.onFreezesWellChange(true)

        vm.save()

        assertEquals(
            listOf(
                RecipeDraft(
                    name = "Miso salmon",
                    type = RecipeType.SIDE,
                    servings = 4,
                    prepMinutes = null,
                    cookMinutes = 12,
                    leftoversKeepDays = null,
                    freezesWell = true,
                ),
            ),
            repository.createdDrafts,
        )
    }

    @Test
    fun `a rub hides leftovers but switching back restores them`() {
        val vm = viewModel()
        vm.onLeftoversKeepDaysChange("2")
        vm.onFreezesWellChange(true)

        vm.onTypeChange(RecipeType.SPICE_RUB)
        assertFalse(vm.uiState.form.hasLeftovers)

        vm.onTypeChange(RecipeType.MAIN)
        assertEquals("2", vm.uiState.form.leftoversKeepDays)
        assertTrue(vm.uiState.form.freezesWell)
    }

    @Test
    fun `an invalid save highlights the missing fields and saves nothing`() = runTest {
        repository.nextSaveResult = {
            SaveRecipeResult.Invalid(setOf(RecipeField.NAME, RecipeField.SERVINGS, RecipeField.INGREDIENTS), listOf(0))
        }
        val vm = viewModel()

        vm.save()

        assertEquals(setOf(RecipeField.NAME, RecipeField.SERVINGS, RecipeField.INGREDIENTS), vm.uiState.missing)
        assertEquals(listOf(0), vm.uiState.unlinkedLines)
        assertNull(vm.uiState.savedId)
        assertFalse(vm.uiState.isSaving)
    }

    @Test
    fun `editing a highlighted field clears only its highlight`() = runTest {
        repository.nextSaveResult = {
            SaveRecipeResult.Invalid(setOf(RecipeField.NAME, RecipeField.SERVINGS, RecipeField.INGREDIENTS))
        }
        val vm = viewModel()
        vm.save()

        vm.onNameChange("M")
        assertEquals(setOf(RecipeField.SERVINGS, RecipeField.INGREDIENTS), vm.uiState.missing)

        vm.onPrepMinutesChange("5")
        assertEquals(setOf(RecipeField.SERVINGS, RecipeField.INGREDIENTS), vm.uiState.missing)

        vm.onServingsChange("2")
        assertEquals(setOf(RecipeField.INGREDIENTS), vm.uiState.missing)
    }

    @Test
    fun `a successful save sets the new recipe's id`() = runTest {
        repository.nextSaveResult = { SaveRecipeResult.Saved(42) }
        val vm = viewModel()
        vm.onNameChange("Miso salmon")

        vm.save()

        assertEquals(42L, vm.uiState.savedId)
        assertFalse(vm.uiState.isSaving)
    }

    @Test
    fun `Save while a save is running or after one succeeded does nothing`() = runTest {
        val gate = CompletableDeferred<Unit>()
        repository.saveGate = gate
        repository.nextSaveResult = { SaveRecipeResult.Saved(7) }
        val vm = viewModel()

        vm.save()
        assertTrue(vm.uiState.isSaving)
        vm.save()
        gate.complete(Unit)
        vm.save()

        assertEquals(1, repository.createdDrafts.size)
        assertEquals(7L, vm.uiState.savedId)
    }

    @Test
    fun `a database failure is reported and the form stays as entered`() = runTest {
        repository.nextSaveResult = { throw SQLiteException("disk I/O error") }
        val vm = viewModel()
        vm.onNameChange("Miso salmon")

        vm.save()

        vm.saveFailures.first() // buffered, so it's there once save returns
        assertEquals("Miso salmon", vm.uiState.form.name)
        assertTrue(vm.uiState.isDirty)
        assertNull(vm.uiState.savedId)
        assertFalse(vm.uiState.isSaving)
    }

    // ---- Steps ---------------------------------------------------------------------------

    private fun RecipeFormViewModel.stepTexts() = uiState.form.steps.map { it.text }

    /** Adds a step and types [text] into it; returns the step's id. */
    private fun RecipeFormViewModel.addStep(text: String): Long {
        onAddStep()
        val id = uiState.form.steps.last().id
        onStepChange(id, text)
        return id
    }

    @Test
    fun `opens with no steps`() {
        assertTrue(viewModel().uiState.form.steps.isEmpty())
    }

    @Test
    fun `adding a step appends an empty one and asks for focus on it`() {
        val vm = viewModel()

        vm.onAddStep()
        vm.onAddStep()

        val steps = vm.uiState.form.steps
        assertEquals(listOf("", ""), vm.stepTexts())
        assertEquals(2, steps.map { it.id }.toSet().size)
        assertEquals(steps.last().id, vm.uiState.focusStepId)

        vm.onStepFocused()
        assertNull(vm.uiState.focusStepId)
    }

    @Test
    fun `editing and removing a step change only that step`() {
        val vm = viewModel()
        val first = vm.addStep("Season")
        vm.addStep("Sear")
        val last = vm.addStep("Rest")

        vm.onStepChange(first, "Season well")
        vm.onRemoveStep(last)

        assertEquals(listOf("Season well", "Sear"), vm.stepTexts())
    }

    @Test
    fun `line breaks in a step become single spaces`() {
        val vm = viewModel()

        vm.addStep("Mix together.\nRub all over.  \r\n\n Rest 10 minutes.")

        assertEquals(listOf("Mix together. Rub all over. Rest 10 minutes."), vm.stepTexts())
    }

    @Test
    fun `Next on the last step adds one, unless the last step is blank`() {
        val vm = viewModel()
        val sear = vm.addStep("Sear")
        vm.onStepFocused()

        vm.onStepNext(sear)
        assertEquals(listOf("Sear", ""), vm.stepTexts())
        val blank = vm.uiState.form.steps.last().id
        assertEquals(blank, vm.uiState.focusStepId)

        vm.onStepFocused()
        vm.onStepNext(blank)
        assertEquals(listOf("Sear", ""), vm.stepTexts())
        assertNull(vm.uiState.focusStepId)
    }

    @Test
    fun `Next on an earlier step moves to the next one`() {
        val vm = viewModel()
        val sear = vm.addStep("Sear")
        val rest = vm.addStep("Rest")
        vm.onStepFocused()

        vm.onStepNext(sear)

        assertEquals(listOf("Sear", "Rest"), vm.stepTexts())
        assertEquals(rest, vm.uiState.focusStepId)
    }

    @Test
    fun `moving a step shifts the steps between and keeps ids`() {
        val vm = viewModel()
        val a = vm.addStep("A")
        val b = vm.addStep("B")
        val c = vm.addStep("C")

        vm.onMoveStep(a, 2)
        assertEquals(listOf("B", "C", "A"), vm.stepTexts())
        assertEquals(listOf(b, c, a), vm.uiState.form.steps.map { it.id })

        vm.onMoveStep(a, 1) // Move up
        assertEquals(listOf("B", "A", "C"), vm.stepTexts())

        vm.onMoveStep(c, 0)
        assertEquals(listOf("C", "B", "A"), vm.stepTexts())
    }

    @Test
    fun `a move out of range is clamped, and one to the same place or of an unknown step does nothing`() {
        val vm = viewModel()
        val a = vm.addStep("A")
        val b = vm.addStep("B")
        vm.addStep("C")

        vm.onMoveStep(a, 9)
        assertEquals(listOf("B", "C", "A"), vm.stepTexts())

        vm.onMoveStep(b, -3)
        assertEquals(listOf("B", "C", "A"), vm.stepTexts())

        val before = vm.uiState
        vm.onMoveStep(b, 0)
        vm.onMoveStep(99, 0)
        assertEquals(before, vm.uiState)
    }

    @Test
    fun `blank steps alone don't make the form dirty`() {
        val vm = viewModel()

        vm.onAddStep()
        assertFalse(vm.uiState.isDirty)

        val id = vm.uiState.form.steps.single().id
        vm.onStepChange(id, "Mix together")
        assertTrue(vm.uiState.isDirty)

        vm.onRemoveStep(id)
        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `reordering steps is a change, and putting them back is not`() {
        val vm = viewModel()
        val a = vm.addStep("A")
        vm.addStep("B")
        // Stand in for a form that opened with these steps.
        val opened = vm.uiState.form.content()

        vm.onMoveStep(a, 1)
        assertTrue(vm.uiState.form.content() != opened)

        vm.onMoveStep(a, 0)
        assertEquals(opened, vm.uiState.form.content())
    }

    @Test
    fun `saves the steps in their current order, blank ones left for the repository to drop`() = runTest {
        val vm = viewModel()
        vm.onNameChange("Smoky rub")
        vm.onServingsChange("8")
        vm.addLine("1 tbsp paprika")
        val mix = vm.addStep("Mix together")
        vm.addStep("")
        vm.addStep("Store airtight")

        vm.onMoveStep(mix, 2)
        vm.save()

        assertEquals(listOf("", "Store airtight", "Mix together"), repository.createdDrafts.single().steps)
    }

    @Test
    fun `a recipe without steps saves with none`() = runTest {
        val vm = viewModel()
        vm.onNameChange("Smoky rub")
        vm.onServingsChange("8")
        vm.addLine("1 tbsp paprika")

        vm.save()

        assertEquals(emptyList<String>(), repository.createdDrafts.single().steps)
    }

    // ---- Ingredient lines ----------------------------------------------------------------

    private fun RecipeFormViewModel.lineTexts() = uiState.form.lines.map { it.text }

    /** Adds a row and types [text] into it; returns the row's id. */
    private fun RecipeFormViewModel.addLine(text: String): Long {
        onAddLine()
        val id = uiState.form.lines.last().id
        onLineChange(id, text)
        return id
    }

    @Test
    fun `opens with no ingredient lines`() {
        assertTrue(viewModel().uiState.form.lines.isEmpty())
    }

    @Test
    fun `adding a line appends an empty row and asks for focus on it`() {
        val vm = viewModel()

        vm.onAddLine()
        vm.onAddLine()

        val lines = vm.uiState.form.lines
        assertEquals(listOf("", ""), vm.lineTexts())
        assertEquals(2, lines.map { it.id }.toSet().size)
        assertEquals(lines.last().id, vm.uiState.focusLineId)

        vm.onLineFocused()
        assertNull(vm.uiState.focusLineId)
    }

    @Test
    fun `typing a line parses it into its parts`() {
        val vm = viewModel()

        vm.addLine("2 cloves garlic, minced")

        val parsed = vm.uiState.form.lines.single().parsed!!
        assertEquals(2.0, parsed.amount!!, 0.0)
        assertEquals("clove", parsed.unit)
        assertEquals("garlic", parsed.ingredient)
        assertEquals("minced", parsed.prepNote)
    }

    @Test
    fun `a blank row has no parsed parts`() {
        val vm = viewModel()

        vm.addLine("   ")

        assertNull(vm.uiState.form.lines.single().parsed)
    }

    @Test
    fun `editing and removing a line change only that row`() {
        val vm = viewModel()
        val garlic = vm.addLine("garlic")
        vm.addLine("salt")
        val pepper = vm.addLine("pepper")

        vm.onLineChange(garlic, "2 cloves garlic")
        vm.onRemoveLine(pepper)

        assertEquals(listOf("2 cloves garlic", "salt"), vm.lineTexts())
    }

    @Test
    fun `Next on the last line adds a row, unless the last line is blank`() {
        val vm = viewModel()
        val salt = vm.addLine("salt")

        vm.onLineNext(salt)
        assertEquals(listOf("salt", ""), vm.lineTexts())
        val blank = vm.uiState.form.lines.last().id
        assertEquals(blank, vm.uiState.focusLineId)

        vm.onLineFocused()
        vm.onLineNext(blank)
        assertEquals(listOf("salt", ""), vm.lineTexts())
        assertNull(vm.uiState.focusLineId)
    }

    @Test
    fun `Next on an earlier line moves to the next one`() {
        val vm = viewModel()
        val salt = vm.addLine("salt")
        val pepper = vm.addLine("pepper")
        vm.onLineFocused()

        vm.onLineNext(salt)

        assertEquals(listOf("salt", "pepper"), vm.lineTexts())
        assertEquals(pepper, vm.uiState.focusLineId)
    }

    @Test
    fun `blank rows alone don't make the form dirty`() {
        val vm = viewModel()

        vm.onAddLine()
        assertFalse(vm.uiState.isDirty)

        val id = vm.uiState.form.lines.single().id
        vm.onLineChange(id, "salt")
        assertTrue(vm.uiState.isDirty)

        vm.onRemoveLine(id)
        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `saves every row in order with its parsed parts, a blank amount as to taste`() = runTest {
        val vm = viewModel()
        vm.addLine("2 cloves garlic, minced")
        vm.addLine("")
        vm.addLine("salt")
        vm.addLine("2-3 tbsp butter (optional)")

        vm.save()

        assertEquals(
            listOf(
                IngredientLineDraft("2 cloves garlic, minced", amount = 2.0, unit = "clove", prepNote = "minced"),
                IngredientLineDraft(""),
                IngredientLineDraft("salt"),
                IngredientLineDraft("2-3 tbsp butter (optional)", amount = 3.0, unit = "tbsp", optional = true),
            ),
            repository.createdDrafts.single().lines,
        )
        assertNull(repository.createdDrafts.single().lines.single { it.originalText == "salt" }.ingredientId)
    }

    @Test
    fun `adding or editing a line clears the ingredients highlight`() = runTest {
        repository.nextSaveResult = { SaveRecipeResult.Invalid(setOf(RecipeField.NAME, RecipeField.INGREDIENTS)) }
        val vm = viewModel()
        vm.save()

        vm.onAddLine()
        assertEquals(setOf(RecipeField.NAME), vm.uiState.missing)

        vm.save()
        vm.onLineChange(vm.uiState.form.lines.single().id, "salt")
        assertEquals(setOf(RecipeField.NAME), vm.uiState.missing)
    }

    @Test
    fun `editing an unlinked line clears its highlight only`() = runTest {
        val vm = viewModel()
        val garlic = vm.addLine("garlic")
        vm.addLine("salt")
        repository.nextSaveResult = { SaveRecipeResult.Invalid(unlinkedLines = listOf(0, 1)) }
        vm.save()

        vm.onLineChange(garlic, "2 cloves garlic")

        assertEquals(listOf(1), vm.uiState.unlinkedLines)
    }

    @Test
    fun `removing a line moves the later unlinked highlights up`() = runTest {
        val vm = viewModel()
        vm.addLine("garlic")
        val salt = vm.addLine("salt")
        vm.addLine("pepper")
        vm.addLine("oil")
        repository.nextSaveResult = { SaveRecipeResult.Invalid(unlinkedLines = listOf(0, 1, 3)) }
        vm.save()

        vm.onRemoveLine(salt)

        assertEquals(listOf("garlic", "pepper", "oil"), vm.lineTexts())
        assertEquals(listOf(0, 2), vm.uiState.unlinkedLines)
    }

    // ---- Linking lines to the catalog -----------------------------------------------------

    private val produce = category(1, "Produce")
    private val pantry = category(2, "Pantry")
    private val greenOnion = ingredient(1, "Green onion", produce)
    private val redOnion = ingredient(2, "Red onion", produce)
    private val garlic = ingredient(3, "Garlic", produce)
    private val butter = ingredient(4, "Butter", pantry)

    /** A catalog where "scallions" is Green onion and "onion" has no best match, only candidates. */
    private fun stockCatalog() {
        catalog.catalog.value = listOf(
            CategoryWithIngredients(produce, listOf(garlic, greenOnion, redOnion)),
            CategoryWithIngredients(pantry, listOf(butter)),
        )
        catalog.aliases.value = mapOf(greenOnion.id to listOf("scallion"))
    }

    /** A form over [stockCatalog] with one row per text, each looked up; returns the row ids. */
    private fun TestScope.linkedForm(vararg texts: String): Pair<RecipeFormViewModel, List<Long>> {
        stockCatalog()
        val vm = viewModel()
        val ids = texts.map { vm.addLine(it) }
        advanceUntilIdle()
        return vm to ids
    }

    private fun RecipeFormViewModel.row(id: Long) = uiState.form.lines.single { it.id == id }

    @Test
    fun `a line with a best match is linked to it`() = runTest {
        val (vm, ids) = linkedForm("2 scallions, sliced")

        val row = vm.row(ids.single())
        assertEquals(LineLink(greenOnion.id, "Green onion"), row.link)
        assertEquals(greenOnion.id, row.suggestedId)
        assertFalse(row.userPicked)
    }

    @Test
    fun `a line without a best match stays unlinked and keeps the candidates`() = runTest {
        val (vm, ids) = linkedForm("1 onion")

        val row = vm.row(ids.single())
        assertNull(row.link)
        assertNull(row.suggestedId)
        assertEquals(listOf(greenOnion, redOnion), row.candidates)
    }

    @Test
    fun `the match is looked up once typing pauses, for the text as it is then`() = runTest {
        stockCatalog()
        val vm = viewModel()
        val id = vm.addLine("2 scallions")
        advanceTimeBy(100)
        vm.onLineChange(id, "2 cloves garlic")

        advanceTimeBy(250)
        assertNull(vm.row(id).link)

        advanceUntilIdle()
        assertEquals(LineLink(garlic.id, "Garlic"), vm.row(id).link)
    }

    @Test
    fun `editing the amount or note keeps the link, editing the ingredient looks it up again`() = runTest {
        val (vm, ids) = linkedForm("1 onion")
        val id = ids.single()
        vm.onOpenPicker(id)
        vm.onPick(redOnion.id)

        vm.onLineChange(id, "2 onions, diced")
        advanceUntilIdle()
        assertEquals(LineLink(redOnion.id, "Red onion"), vm.row(id).link)
        assertTrue(vm.row(id).userPicked)

        vm.onLineChange(id, "2 scallions, diced")
        assertNull(vm.row(id).link)
        assertFalse(vm.row(id).userPicked)
        advanceUntilIdle()
        assertEquals(LineLink(greenOnion.id, "Green onion"), vm.row(id).link)
    }

    @Test
    fun `toggling optional edits the line's text and keeps its link`() = runTest {
        val (vm, ids) = linkedForm("2 scallions, sliced")
        val id = ids.single()
        val matched = vm.row(id).matchedText

        vm.onLineOptionalChange(id, true)
        assertEquals("2 scallions, sliced (optional)", vm.row(id).text)
        // Kept rather than reset, so no new lookup is needed.
        assertEquals(matched, vm.row(id).matchedText)
        assertTrue(vm.row(id).toDraft().optional)
        assertTrue(vm.uiState.isDirty)

        vm.onLineOptionalChange(id, false)
        advanceUntilIdle()
        assertEquals("2 scallions, sliced", vm.row(id).text)
        assertFalse(vm.row(id).toDraft().optional)
        assertEquals(LineLink(greenOnion.id, "Green onion"), vm.row(id).link)
        assertEquals(matched, vm.row(id).matchedText)
    }

    @Test
    fun `typing (optional) marks the line optional, and an optional line saves as one`() = runTest {
        val (vm, ids) = linkedForm("2 scallions")
        val id = ids.single()

        vm.onLineChange(id, "2 scallions (optional)")
        assertTrue(vm.row(id).parsed!!.optional)
        vm.onLineOptionalChange(id, true)
        assertEquals("2 scallions (optional)", vm.row(id).text)

        vm.onNameChange("Salad")
        vm.save()
        advanceUntilIdle()
        val line = repository.createdDrafts.single().lines.single()
        assertTrue(line.optional)
        assertEquals(greenOnion.id, line.ingredientId)
    }

    @Test
    fun `the picker lists the suggestion's candidates first, then search matches`() = runTest {
        val (vm, ids) = linkedForm("1 onion")

        vm.onOpenPicker(ids.single())
        advanceUntilIdle()

        val picker = vm.uiState.picker!!
        assertEquals("onion", picker.query)
        assertEquals(
            listOf(
                IngredientPickerRow(greenOnion.id, "Green onion", listOf("scallion"), "Produce"),
                IngredientPickerRow(redOnion.id, "Red onion", emptyList(), "Produce"),
            ),
            picker.rows,
        )

        vm.onPickerQueryChange("gar")
        advanceUntilIdle()
        assertEquals("gar", vm.uiState.picker!!.query)
        assertEquals(listOf(garlic.id), vm.uiState.picker!!.rows.map { it.id })
    }

    @Test
    fun `picking links the row, closes the picker and clears the row's highlight`() = runTest {
        val (vm, ids) = linkedForm("2 scallions", "1 onion")
        repository.nextSaveResult = { SaveRecipeResult.Invalid(unlinkedLines = listOf(1)) }
        vm.save()

        vm.onOpenPicker(ids[1])
        advanceUntilIdle()
        vm.onPick(redOnion.id)

        assertNull(vm.uiState.picker)
        assertEquals(LineLink(redOnion.id, "Red onion"), vm.row(ids[1]).link)
        assertTrue(vm.row(ids[1]).userPicked)
        assertEquals(emptyList<Int>(), vm.uiState.unlinkedLines)
    }

    @Test
    fun `dismissing the picker changes nothing`() = runTest {
        val (vm, ids) = linkedForm("2 scallions")
        val before = vm.row(ids.single())

        vm.onOpenPicker(ids.single())
        vm.onDismissPicker()

        assertNull(vm.uiState.picker)
        assertEquals(before, vm.row(ids.single()))
    }

    @Test
    fun `a new ingredient added from the picker is linked to its row`() = runTest {
        val (vm, ids) = linkedForm("2 scallions", "1 dragon fruit")
        val dragonFruit = ingredient(9, "Dragon fruit", produce)
        catalog.details.value = mapOf(dragonFruit.id to IngredientDetail(dragonFruit, produce, emptyList(), emptyList()))

        vm.onOpenPicker(ids[1])
        vm.onAddNewIngredient()
        assertNull(vm.uiState.picker)
        vm.onNewIngredient(dragonFruit.id)
        advanceUntilIdle()

        assertEquals(LineLink(dragonFruit.id, "Dragon fruit"), vm.row(ids[1]).link)
        assertTrue(vm.row(ids[1]).userPicked)
        assertEquals(LineLink(greenOnion.id, "Green onion"), vm.row(ids[0]).link)

        // Delivered once: a second result has no row waiting for it.
        vm.onNewIngredient(butter.id)
        advanceUntilIdle()
        assertEquals(dragonFruit.id, vm.row(ids[1]).link!!.ingredientId)
    }

    @Test
    fun `the draft carries each row's ingredient and a range's higher amount`() = runTest {
        val (vm, _) = linkedForm("2-3 tbsp butter", "1 onion")

        vm.save()

        assertEquals(
            listOf(
                IngredientLineDraft("2-3 tbsp butter", ingredientId = butter.id, amount = 3.0, unit = "tbsp"),
                IngredientLineDraft("1 onion", amount = 1.0),
            ),
            repository.createdDrafts.single().lines,
        )
    }

    @Test
    fun `saving learns the text of rows whose match the user changed, and only those`() = runTest {
        val (vm, ids) = linkedForm("2 scallions", "1 onion", "3 cloves garlic, minced", "2 tbsp butter")
        // Picked when there was no best match.
        vm.onOpenPicker(ids[1])
        advanceUntilIdle()
        vm.onPick(redOnion.id)
        // Picked the suggested ingredient again: unchanged.
        vm.onOpenPicker(ids[2])
        advanceUntilIdle()
        vm.onPick(garlic.id)
        // Changed from the suggestion.
        vm.onOpenPicker(ids[3])
        vm.onPickerQueryChange("onion")
        advanceUntilIdle()
        vm.onPick(greenOnion.id)

        vm.save()
        advanceUntilIdle()

        assertEquals(listOf(redOnion.id to "onion", greenOnion.id to "butter"), catalog.learned)
        assertEquals(1L, vm.uiState.savedId)
    }

    @Test
    fun `nothing is learned when the save is refused`() = runTest {
        val (vm, ids) = linkedForm("1 onion")
        vm.onOpenPicker(ids.single())
        advanceUntilIdle()
        vm.onPick(redOnion.id)
        repository.nextSaveResult = { SaveRecipeResult.Invalid(setOf(RecipeField.NAME)) }

        vm.save()
        advanceUntilIdle()

        assertTrue(catalog.learned.isEmpty())
    }

    @Test
    fun `a failure learning an alias doesn't undo the save`() = runTest {
        val (vm, ids) = linkedForm("1 onion")
        vm.onOpenPicker(ids.single())
        advanceUntilIdle()
        vm.onPick(redOnion.id)
        catalog.learnFailure = SQLiteException("disk I/O error")

        vm.save()
        advanceUntilIdle()

        assertEquals(1, catalog.learned.size)
        assertEquals(1L, vm.uiState.savedId)
    }

    // ---- Unit prompts ---------------------------------------------------------------------

    private val broccoli = ingredient(5, "Broccoli", produce)
    private val egg = ingredient(6, "Egg", produce).copy(baseUnit = BaseUnit.EACH, eachUnitName = "egg")
    private val paprika = ingredient(7, "Paprika", pantry).copy(trackingMode = TrackingMode.LEVEL)

    private fun detail(ingredient: Ingredient, vararg units: Pair<String, Double>) = IngredientDetail(
        ingredient = ingredient,
        category = produce,
        aliases = emptyList(),
        units = units.mapIndexed { i, (unit, factor) ->
            IngredientUnit(id = ingredient.id * 10 + i, ingredientId = ingredient.id, unit = unit, factor = factor)
        },
    )

    private val broccoliDetail = detail(broccoli, "head" to 300.0)
    private val cupOfBroccoli = UnitPrompt(broccoli.id, "Broccoli", "cup", BaseUnit.GRAM)

    /** [stockCatalog] plus Broccoli (grams, with a head unit), with their details; one row per text. */
    private fun TestScope.unitForm(vararg texts: String): Pair<RecipeFormViewModel, List<Long>> {
        stockCatalog()
        catalog.catalog.value = catalog.catalog.value.map {
            if (it.category == produce) it.copy(ingredients = it.ingredients + broccoli) else it
        }
        catalog.details.value = mapOf(broccoli.id to broccoliDetail, butter.id to detail(butter, "tbsp" to 14.0))
        val vm = viewModel()
        val ids = texts.map { vm.addLine(it) }
        advanceUntilIdle()
        return vm to ids
    }

    @Test
    fun `a linked line whose unit doesn't convert asks for its equivalent`() = runTest {
        val (vm, ids) = unitForm("1 cup broccoli, chopped", "1 head broccoli", "200 g broccoli", "2 tbsp butter")

        assertEquals(LineLink(broccoli.id, "Broccoli"), vm.row(ids[0]).link)
        assertEquals(cupOfBroccoli, vm.row(ids[0]).unitPrompt)
        assertEquals(listOf(null, null, null), ids.drop(1).map { vm.row(it).unitPrompt })
    }

    @Test
    fun `the prompt follows the line's unit as it's edited`() = runTest {
        val (vm, ids) = unitForm("1 cup broccoli")
        val id = ids.single()

        vm.onLineChange(id, "250 g broccoli")
        assertNull(vm.row(id).unitPrompt)

        vm.onLineChange(id, "2 cups broccoli")
        assertEquals(cupOfBroccoli, vm.row(id).unitPrompt)
    }

    @Test
    fun `picking an ingredient asks about the line's unit`() = runTest {
        val (vm, ids) = unitForm("1 cup florets")
        assertNull(vm.row(ids.single()).link)
        assertNull(vm.row(ids.single()).unitPrompt)

        vm.onOpenPicker(ids.single())
        vm.onPickerQueryChange("broc")
        advanceUntilIdle()
        vm.onPick(broccoli.id)
        advanceUntilIdle()

        assertEquals(cupOfBroccoli, vm.row(ids.single()).unitPrompt)
    }

    @Test
    fun `there's nothing to ask for a count, a level-tracked ingredient or a unit that converts`() {
        val promptFor = RecipeFormViewModel::unitPromptFor
        assertNull(promptFor(null, broccoliDetail))
        assertNull(promptFor("kg", broccoliDetail))
        assertNull(promptFor("heads", broccoliDetail))
        assertNull(promptFor("tbsp", detail(paprika)))
        assertNull(promptFor(null, detail(egg)))
        assertNull(promptFor("eggs", detail(egg)))
        assertEquals(cupOfBroccoli, promptFor("cups", broccoliDetail))
        assertEquals(UnitPrompt(broccoli.id, "Broccoli", "ml", BaseUnit.GRAM), promptFor("mL", broccoliDetail))
        assertEquals(UnitPrompt(egg.id, "Egg", "dozen", BaseUnit.EACH, "egg"), promptFor("dozen", detail(egg)))
    }

    @Test
    fun `rows asking the same question share an answer, learned once when the recipe saves`() = runTest {
        val (vm, _) = unitForm("1 cup broccoli", "½ cup broccoli, chopped")

        vm.onUnitAnswerChange(cupOfBroccoli.key, "1,5 g")
        assertEquals(mapOf(cupOfBroccoli.key to "1,5"), vm.uiState.unitAnswers)
        assertTrue(catalog.learnedUnits.isEmpty())

        vm.save()
        advanceUntilIdle()

        assertEquals(listOf(FakeCatalogRepository.LearnedUnit(broccoli.id, "cup", 1.5)), catalog.learnedUnits)
        assertEquals(1L, vm.uiState.savedId)
    }

    @Test
    fun `answering doesn't change whether the form is dirty`() = runTest {
        val (vm, ids) = unitForm("1 cup broccoli")
        vm.onRemoveLine(ids.single())
        vm.onUnitAnswerChange(cupOfBroccoli.key, "90")

        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `Save doesn't wait for an answer, and an empty or invalid one is not learned`() = runTest {
        val (vm, _) = unitForm("1 cup broccoli", "1 tsp broccoli")
        vm.onUnitAnswerChange(UnitKey(broccoli.id, "tsp"), "0")

        vm.save()
        advanceUntilIdle()

        assertEquals(1L, vm.uiState.savedId)
        assertTrue(catalog.learnedUnits.isEmpty())
    }

    @Test
    fun `an answer for a prompt that no longer shows is not learned`() = runTest {
        val (vm, ids) = unitForm("1 cup broccoli")
        vm.onUnitAnswerChange(cupOfBroccoli.key, "90")
        vm.onLineChange(ids.single(), "200 g broccoli")

        vm.save()
        advanceUntilIdle()

        assertTrue(catalog.learnedUnits.isEmpty())
    }

    @Test
    fun `nothing is learned when the save is refused, and a failure learning doesn't undo the save`() = runTest {
        val (vm, _) = unitForm("1 cup broccoli")
        vm.onUnitAnswerChange(cupOfBroccoli.key, "90")
        repository.nextSaveResult = { SaveRecipeResult.Invalid(setOf(RecipeField.NAME)) }
        vm.save()
        advanceUntilIdle()
        assertTrue(catalog.learnedUnits.isEmpty())

        repository.nextSaveResult = { SaveRecipeResult.Saved(1) }
        catalog.learnUnitFailure = SQLiteException("disk I/O error")
        vm.save()
        advanceUntilIdle()

        assertEquals(1, catalog.learnedUnits.size)
        assertEquals(1L, vm.uiState.savedId)
    }

    @Test
    fun `answer text keeps digits and decimal separators and parses only a positive number`() {
        assertEquals("1.5", UnitPrompt.answerText("about 1.5 g"))
        assertEquals("12345678", UnitPrompt.answerText("1234567890"))
        assertEquals(1.5, UnitPrompt.parseAnswer("1,5")!!, 0.0)
        assertEquals(90.0, UnitPrompt.parseAnswer(" 90 ")!!, 0.0)
        listOf(null, "", "0", "0.0", ".", "1.2.3").forEach { assertNull(it, UnitPrompt.parseAnswer(it)) }
    }

    private companion object {
        fun category(id: Long, name: String) = Category(
            id = id,
            name = name,
            sortOrder = id.toInt(),
            defaultTrackingMode = TrackingMode.EXACT,
            defaultBaseUnit = BaseUnit.GRAM,
            defaultLocation = Location.FRIDGE,
        )

        fun ingredient(id: Long, name: String, category: Category) = Ingredient(
            id = id,
            name = name,
            categoryId = category.id,
            trackingMode = TrackingMode.EXACT,
            baseUnit = BaseUnit.GRAM,
            usualLocation = Location.FRIDGE,
            shelfLifeSource = ShelfLifeSource.CUSTOM,
        )
    }
}
