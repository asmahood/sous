package com.asmahood.sous.ui.recipes

import androidx.lifecycle.SavedStateHandle
import android.database.sqlite.SQLiteException
import com.asmahood.sous.data.importer.ImportedRecipeStore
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
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.Tag
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import com.asmahood.sous.ui.tags.FakeTagRepository
import com.asmahood.sous.testing.MainDispatcherRule
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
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

@RunWith(SousJUnitRunner::class)
class RecipeFormViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val fakeRepository = FakeRecipeRepository()
    private val fakeCatalog = FakeCatalogRepository()
    private val fakeTags = FakeTagRepository()

    private var current: RecipeFormViewModel? = null

    /** Opens a new form, which [vm] is from then on. */
    private fun newForm() {
        current = RecipeFormViewModel(SavedStateHandle(), fakeRepository, fakeCatalog, fakeTags, FakeRecipePhotos(), ImportedRecipeStore())
    }

    /**
     * The open form's ViewModel, once the work queued so far has run. Its actions read its own
     * state, so each call and each read sees what the last one did, as it would on the main thread.
     */
    private val vm: RecipeFormViewModel get() = checkNotNull(current) { "No form open" }.also { settle() }

    /** The fakes, likewise: what they recorded after the work queued so far. */
    private val repository get() = settle().let { fakeRepository }
    private val catalog get() = settle().let { fakeCatalog }
    private val tags get() = settle().let { fakeTags }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    @Test
    fun `opens as an untouched Main with the default leftovers days`() {
        newForm()
        val state = vm.uiState

        assertEquals(RecipeType.MAIN, state.form.type)
        assertEquals(RecipeDefaults.LEFTOVERS_KEEP_DAYS.toString(), state.form.leftoversKeepDays)
        assertTrue(state.form.hasLeftovers)
        assertFalse(state.isDirty)
        assertTrue(state.missing.isEmpty())
        assertNull(state.savedId)
    }

    @Test
    fun `editing makes the form dirty, and undoing the edit makes it clean again`() {
        newForm()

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
        newForm()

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
    fun `saves the form as a draft, blank numbers as not set`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()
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
                    mainProtein = Protein.NONE,
                ),
            ),
            repository.createdDrafts,
        )
    }

    @Test
    fun `a rub hides leftovers but switching back restores them`() {
        newForm()
        vm.onLeftoversKeepDaysChange("2")
        vm.onFreezesWellChange(true)

        vm.onTypeChange(RecipeType.SPICE_RUB)
        assertFalse(vm.uiState.form.hasLeftovers)

        vm.onTypeChange(RecipeType.MAIN)
        assertEquals("2", vm.uiState.form.leftoversKeepDays)
        assertTrue(vm.uiState.form.freezesWell)
    }

    @Test
    fun `a snack or dessert keeps for its own default days, unless the user typed some`() {
        newForm()
        vm.onTypeChange(RecipeType.SNACK)
        assertEquals(RecipeDefaults.SNACK_KEEP_DAYS.toString(), vm.uiState.form.leftoversKeepDays)
        assertTrue(vm.uiState.form.hasLeftovers)
        assertFalse(vm.uiState.form.hasSeasoning)

        vm.onTypeChange(RecipeType.SPICE_RUB)
        vm.onTypeChange(RecipeType.DESSERT)
        assertEquals(RecipeDefaults.DESSERT_KEEP_DAYS.toString(), vm.uiState.form.leftoversKeepDays)

        vm.onTypeChange(RecipeType.MAIN)
        assertEquals(RecipeDefaults.LEFTOVERS_KEEP_DAYS.toString(), vm.uiState.form.leftoversKeepDays)

        vm.onLeftoversKeepDaysChange("1")
        vm.onTypeChange(RecipeType.SNACK)
        assertEquals("1", vm.uiState.form.leftoversKeepDays)
    }

    @Test
    fun `a snack has neither main protein nor suits, and saves none`() = runTest(mainDispatcherRule.dispatcher) {
        proteinForm("500 g ground beef")
        vm.fillRequired()
        vm.onTypeChange(RecipeType.SPICE_RUB)
        vm.onToggleSuits(Protein.CHICKEN)
        vm.onTypeChange(RecipeType.SNACK)
        assertFalse(vm.uiState.form.hasMainProtein)
        assertFalse(vm.uiState.form.hasSuits)

        vm.save()
        testScheduler.advanceUntilIdle()
        val draft = repository.createdDrafts.single()
        assertEquals(RecipeType.SNACK, draft.type)
        assertNull(draft.mainProtein)
        assertEquals(emptySet<Protein>(), draft.suits)
        assertEquals(RecipeDefaults.SNACK_KEEP_DAYS, draft.leftoversKeepDays)
    }

    @Test
    fun `an invalid save highlights the missing fields and saves nothing`() = runTest(mainDispatcherRule.dispatcher) {
        repository.nextSaveResult = {
            SaveRecipeResult.Invalid(setOf(RecipeField.NAME, RecipeField.SERVINGS, RecipeField.INGREDIENTS), listOf(0))
        }
        newForm()

        vm.save()

        assertEquals(setOf(RecipeField.NAME, RecipeField.SERVINGS, RecipeField.INGREDIENTS), vm.uiState.missing)
        assertEquals(listOf(0), vm.uiState.unlinkedLines)
        assertNull(vm.uiState.savedId)
        assertFalse(vm.uiState.isSaving)
    }

    @Test
    fun `editing a highlighted field clears only its highlight`() = runTest(mainDispatcherRule.dispatcher) {
        repository.nextSaveResult = {
            SaveRecipeResult.Invalid(setOf(RecipeField.NAME, RecipeField.SERVINGS, RecipeField.INGREDIENTS))
        }
        newForm()
        vm.save()

        vm.onNameChange("M")
        assertEquals(setOf(RecipeField.SERVINGS, RecipeField.INGREDIENTS), vm.uiState.missing)

        vm.onPrepMinutesChange("5")
        assertEquals(setOf(RecipeField.SERVINGS, RecipeField.INGREDIENTS), vm.uiState.missing)

        vm.onServingsChange("2")
        assertEquals(setOf(RecipeField.INGREDIENTS), vm.uiState.missing)
    }

    @Test
    fun `a successful save sets the new recipe's id`() = runTest(mainDispatcherRule.dispatcher) {
        repository.nextSaveResult = { SaveRecipeResult.Saved(42) }
        newForm()
        vm.onNameChange("Miso salmon")

        vm.save()

        assertEquals(42L, vm.uiState.savedId)
        assertFalse(vm.uiState.isSaving)
    }

    @Test
    fun `Save while a save is running or after one succeeded does nothing`() = runTest(mainDispatcherRule.dispatcher) {
        val gate = CompletableDeferred<Unit>()
        repository.saveGate = gate
        repository.nextSaveResult = { SaveRecipeResult.Saved(7) }
        newForm()

        vm.save()
        assertTrue(vm.uiState.isSaving)
        vm.save()
        gate.complete(Unit)
        vm.save()

        assertEquals(1, repository.createdDrafts.size)
        assertEquals(7L, vm.uiState.savedId)
    }

    @Test
    fun `a database failure is reported and the form stays as entered`() = runTest(mainDispatcherRule.dispatcher) {
        repository.nextSaveResult = { throw SQLiteException("disk I/O error") }
        newForm()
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
        newForm()
        assertTrue(vm.uiState.form.steps.isEmpty())
    }

    @Test
    fun `adding a step appends an empty one and asks for focus on it`() {
        newForm()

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
        newForm()
        val first = vm.addStep("Season")
        vm.addStep("Sear")
        val last = vm.addStep("Rest")

        vm.onStepChange(first, "Season well")
        vm.onRemoveStep(last)

        assertEquals(listOf("Season well", "Sear"), vm.stepTexts())
    }

    @Test
    fun `line breaks in a step become single spaces`() {
        newForm()

        vm.addStep("Mix together.\nRub all over.  \r\n\n Rest 10 minutes.")

        assertEquals(listOf("Mix together. Rub all over. Rest 10 minutes."), vm.stepTexts())
    }

    @Test
    fun `Next on the last step adds one, unless the last step is blank`() {
        newForm()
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
        newForm()
        val sear = vm.addStep("Sear")
        val rest = vm.addStep("Rest")
        vm.onStepFocused()

        vm.onStepNext(sear)

        assertEquals(listOf("Sear", "Rest"), vm.stepTexts())
        assertEquals(rest, vm.uiState.focusStepId)
    }

    @Test
    fun `moving a step shifts the steps between and keeps ids`() {
        newForm()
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
        newForm()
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
        newForm()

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
        newForm()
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
    fun `saves the steps in their current order, blank ones left for the repository to drop`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()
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
    fun `a recipe without steps saves with none`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()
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
        newForm()
        assertTrue(vm.uiState.form.lines.isEmpty())
    }

    @Test
    fun `adding a line appends an empty row and asks for focus on it`() {
        newForm()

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
        newForm()

        vm.addLine("2 cloves garlic, minced")

        val parsed = vm.uiState.form.lines.single().parsed!!
        assertEquals(2.0, parsed.amount!!, 0.0)
        assertEquals("clove", parsed.unit)
        assertEquals("garlic", parsed.ingredient)
        assertEquals("minced", parsed.prepNote)
    }

    @Test
    fun `a blank row has no parsed parts`() {
        newForm()

        vm.addLine("   ")

        assertNull(vm.uiState.form.lines.single().parsed)
    }

    @Test
    fun `editing and removing a line change only that row`() {
        newForm()
        val garlic = vm.addLine("garlic")
        vm.addLine("salt")
        val pepper = vm.addLine("pepper")

        vm.onLineChange(garlic, "2 cloves garlic")
        vm.onRemoveLine(pepper)

        assertEquals(listOf("2 cloves garlic", "salt"), vm.lineTexts())
    }

    @Test
    fun `Next on the last line adds a row, unless the last line is blank`() {
        newForm()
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
        newForm()
        val salt = vm.addLine("salt")
        val pepper = vm.addLine("pepper")
        vm.onLineFocused()

        vm.onLineNext(salt)

        assertEquals(listOf("salt", "pepper"), vm.lineTexts())
        assertEquals(pepper, vm.uiState.focusLineId)
    }

    @Test
    fun `blank rows alone don't make the form dirty`() {
        newForm()

        vm.onAddLine()
        assertFalse(vm.uiState.isDirty)

        val id = vm.uiState.form.lines.single().id
        vm.onLineChange(id, "salt")
        assertTrue(vm.uiState.isDirty)

        vm.onRemoveLine(id)
        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `saves every row in order with its parsed parts, a blank amount as to taste`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()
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
    fun `adding or editing a line clears the ingredients highlight`() = runTest(mainDispatcherRule.dispatcher) {
        repository.nextSaveResult = { SaveRecipeResult.Invalid(setOf(RecipeField.NAME, RecipeField.INGREDIENTS)) }
        newForm()
        vm.save()

        vm.onAddLine()
        assertEquals(setOf(RecipeField.NAME), vm.uiState.missing)

        vm.save()
        vm.onLineChange(vm.uiState.form.lines.single().id, "salt")
        assertEquals(setOf(RecipeField.NAME), vm.uiState.missing)
    }

    @Test
    fun `editing an unlinked line clears its highlight only`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()
        val garlic = vm.addLine("garlic")
        vm.addLine("salt")
        repository.nextSaveResult = { SaveRecipeResult.Invalid(unlinkedLines = listOf(0, 1)) }
        vm.save()

        vm.onLineChange(garlic, "2 cloves garlic")

        assertEquals(listOf(1), vm.uiState.unlinkedLines)
    }

    @Test
    fun `removing a line moves the later unlinked highlights up`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()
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
    private fun TestScope.linkedForm(vararg texts: String): List<Long> {
        stockCatalog()
        newForm()
        val ids = texts.map { vm.addLine(it) }
        testScheduler.advanceUntilIdle()
        return ids
    }

    private fun RecipeFormViewModel.row(id: Long) = uiState.form.lines.single { it.id == id }

    @Test
    fun `a line with a best match is linked to it`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = linkedForm("2 scallions, sliced")

        val row = vm.row(ids.single())
        assertEquals(LineLink(greenOnion.id, "Green onion"), row.link)
        assertEquals(greenOnion.id, row.suggestedId)
        assertFalse(row.userPicked)
    }

    @Test
    fun `a line without a best match stays unlinked and keeps the candidates`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = linkedForm("1 onion")

        val row = vm.row(ids.single())
        assertNull(row.link)
        assertNull(row.suggestedId)
        assertEquals(listOf(greenOnion, redOnion), row.candidates)
    }

    @Test
    fun `the match is looked up once typing pauses, for the text as it is then`() = runTest(mainDispatcherRule.dispatcher) {
        stockCatalog()
        newForm()
        val id = vm.addLine("2 scallions")
        testScheduler.advanceTimeBy(100.milliseconds)
        vm.onLineChange(id, "2 cloves garlic")

        testScheduler.advanceTimeBy(250.milliseconds)
        assertNull(vm.row(id).link)

        testScheduler.advanceUntilIdle()
        assertEquals(LineLink(garlic.id, "Garlic"), vm.row(id).link)
    }

    @Test
    fun `editing the amount or note keeps the link, editing the ingredient looks it up again`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = linkedForm("1 onion")
        val id = ids.single()
        vm.onOpenPicker(id)
        vm.onPick(redOnion.id)

        vm.onLineChange(id, "2 onions, diced")
        testScheduler.advanceUntilIdle()
        assertEquals(LineLink(redOnion.id, "Red onion"), vm.row(id).link)
        assertTrue(vm.row(id).userPicked)

        vm.onLineChange(id, "2 scallions, diced")
        assertNull(vm.row(id).link)
        assertFalse(vm.row(id).userPicked)
        testScheduler.advanceUntilIdle()
        assertEquals(LineLink(greenOnion.id, "Green onion"), vm.row(id).link)
    }

    @Test
    fun `toggling optional edits the line's text and keeps its link`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = linkedForm("2 scallions, sliced")
        val id = ids.single()
        val matched = vm.row(id).matchedText

        vm.onLineOptionalChange(id, true)
        assertEquals("2 scallions, sliced (optional)", vm.row(id).text)
        // Kept rather than reset, so no new lookup is needed.
        assertEquals(matched, vm.row(id).matchedText)
        assertTrue(vm.row(id).toDraft().optional)
        assertTrue(vm.uiState.isDirty)

        vm.onLineOptionalChange(id, false)
        testScheduler.advanceUntilIdle()
        assertEquals("2 scallions, sliced", vm.row(id).text)
        assertFalse(vm.row(id).toDraft().optional)
        assertEquals(LineLink(greenOnion.id, "Green onion"), vm.row(id).link)
        assertEquals(matched, vm.row(id).matchedText)
    }

    @Test
    fun `typing (optional) marks the line optional, and an optional line saves as one`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = linkedForm("2 scallions")
        val id = ids.single()

        vm.onLineChange(id, "2 scallions (optional)")
        assertTrue(vm.row(id).parsed!!.optional)
        vm.onLineOptionalChange(id, true)
        assertEquals("2 scallions (optional)", vm.row(id).text)

        vm.onNameChange("Salad")
        vm.save()
        testScheduler.advanceUntilIdle()
        val line = repository.createdDrafts.single().lines.single()
        assertTrue(line.optional)
        assertEquals(greenOnion.id, line.ingredientId)
    }

    @Test
    fun `the picker lists the suggestion's candidates first, then search matches`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = linkedForm("1 onion")

        vm.onOpenPicker(ids.single())
        testScheduler.advanceUntilIdle()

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
        testScheduler.advanceUntilIdle()
        assertEquals("gar", vm.uiState.picker!!.query)
        assertEquals(listOf(garlic.id), vm.uiState.picker!!.rows.map { it.id })
    }

    @Test
    fun `picking links the row, closes the picker and clears the row's highlight`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = linkedForm("2 scallions", "1 onion")
        repository.nextSaveResult = { SaveRecipeResult.Invalid(unlinkedLines = listOf(1)) }
        vm.save()

        vm.onOpenPicker(ids[1])
        testScheduler.advanceUntilIdle()
        vm.onPick(redOnion.id)

        assertNull(vm.uiState.picker)
        assertEquals(LineLink(redOnion.id, "Red onion"), vm.row(ids[1]).link)
        assertTrue(vm.row(ids[1]).userPicked)
        assertEquals(emptyList<Int>(), vm.uiState.unlinkedLines)
    }

    @Test
    fun `dismissing the picker changes nothing`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = linkedForm("2 scallions")
        val before = vm.row(ids.single())

        vm.onOpenPicker(ids.single())
        vm.onDismissPicker()

        assertNull(vm.uiState.picker)
        assertEquals(before, vm.row(ids.single()))
    }

    @Test
    fun `a new ingredient added from the picker is linked to its row`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = linkedForm("2 scallions", "1 dragon fruit")
        val dragonFruit = ingredient(9, "Dragon fruit", produce)
        catalog.details.value = mapOf(dragonFruit.id to IngredientDetail(dragonFruit, produce, emptyList(), emptyList()))

        vm.onOpenPicker(ids[1])
        vm.onAddNewIngredient()
        assertNull(vm.uiState.picker)
        vm.onNewIngredient(dragonFruit.id)
        testScheduler.advanceUntilIdle()

        assertEquals(LineLink(dragonFruit.id, "Dragon fruit"), vm.row(ids[1]).link)
        assertTrue(vm.row(ids[1]).userPicked)
        assertEquals(LineLink(greenOnion.id, "Green onion"), vm.row(ids[0]).link)

        // Delivered once: a second result has no row waiting for it.
        vm.onNewIngredient(butter.id)
        testScheduler.advanceUntilIdle()
        assertEquals(dragonFruit.id, vm.row(ids[1]).link!!.ingredientId)
    }

    @Test
    fun `the draft carries each row's ingredient and a range's higher amount`() = runTest(mainDispatcherRule.dispatcher) {
        linkedForm("2-3 tbsp butter", "1 onion")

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
    fun `saving learns the text of rows whose match the user changed, and only those`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = linkedForm("2 scallions", "1 onion", "3 cloves garlic, minced", "2 tbsp butter")
        // Picked when there was no best match.
        vm.onOpenPicker(ids[1])
        testScheduler.advanceUntilIdle()
        vm.onPick(redOnion.id)
        // Picked the suggested ingredient again: unchanged.
        vm.onOpenPicker(ids[2])
        testScheduler.advanceUntilIdle()
        vm.onPick(garlic.id)
        // Changed from the suggestion.
        vm.onOpenPicker(ids[3])
        vm.onPickerQueryChange("onion")
        testScheduler.advanceUntilIdle()
        vm.onPick(greenOnion.id)

        vm.save()
        testScheduler.advanceUntilIdle()

        assertEquals(listOf(redOnion.id to "onion", greenOnion.id to "butter"), catalog.learned)
        assertEquals(1L, vm.uiState.savedId)
    }

    @Test
    fun `nothing is learned when the save is refused`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = linkedForm("1 onion")
        vm.onOpenPicker(ids.single())
        testScheduler.advanceUntilIdle()
        vm.onPick(redOnion.id)
        repository.nextSaveResult = { SaveRecipeResult.Invalid(setOf(RecipeField.NAME)) }

        vm.save()
        testScheduler.advanceUntilIdle()

        assertTrue(catalog.learned.isEmpty())
    }

    @Test
    fun `a failure learning an alias doesn't undo the save`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = linkedForm("1 onion")
        vm.onOpenPicker(ids.single())
        testScheduler.advanceUntilIdle()
        vm.onPick(redOnion.id)
        catalog.learnFailure = SQLiteException("disk I/O error")

        vm.save()
        testScheduler.advanceUntilIdle()

        assertEquals(1, catalog.learned.size)
        assertEquals(1L, vm.uiState.savedId)
    }

    // ---- Main protein and suits -----------------------------------------------------------

    private val beef = ingredient(20, "Ground beef", pantry).copy(protein = Protein.BEEF)
    private val beans = ingredient(21, "Kidney beans", pantry).copy(protein = Protein.LEGUMES)
    private val bacon = ingredient(22, "Bacon", pantry).copy(protein = Protein.PORK)

    /** A catalog of [beef], [beans], [bacon] and [garlic], with their details; one row per text. */
    private fun TestScope.proteinForm(vararg texts: String): List<Long> {
        catalog.catalog.value = listOf(CategoryWithIngredients(pantry, listOf(beef, beans, bacon, garlic)))
        catalog.details.value = listOf(beef, beans, bacon, garlic).associate { it.id to detail(it) }
        newForm()
        val ids = texts.map { vm.addLine(it) }
        testScheduler.advanceUntilIdle()
        return ids
    }

    @Test
    fun `the main protein is suggested from the linked lines as they change`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = proteinForm("800 g kidney beans")
        assertEquals(Protein.LEGUMES, vm.uiState.suggestedProtein)
        assertEquals(Protein.LEGUMES, vm.uiState.mainProtein)
        assertTrue(vm.uiState.followsSuggestion)

        vm.addLine("500 g ground beef")
        testScheduler.advanceUntilIdle()
        assertEquals(Protein.BEEF, vm.uiState.mainProtein)

        vm.onRemoveLine(ids.single())
        vm.onRemoveLine(vm.uiState.form.lines.single().id)
        assertEquals(Protein.NONE, vm.uiState.mainProtein)
    }

    @Test
    fun `an optional line only counts when nothing else has a protein`() = runTest(mainDispatcherRule.dispatcher) {
        proteinForm("400 g kidney beans", "100 g bacon (optional)")

        assertEquals(Protein.LEGUMES, vm.uiState.mainProtein)
    }

    @Test
    fun `following the suggestion doesn't make the form dirty`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = proteinForm("500 g ground beef")
        ids.forEach { vm.onRemoveLine(it) }

        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `a picked main protein sticks until the user goes back to the suggestion`() = runTest(mainDispatcherRule.dispatcher) {
        proteinForm("500 g ground beef")

        vm.onMainProteinChange(Protein.LAMB)
        assertTrue(vm.uiState.isDirty)
        assertFalse(vm.uiState.followsSuggestion)
        vm.addLine("800 g kidney beans")
        testScheduler.advanceUntilIdle()
        assertEquals(Protein.LAMB, vm.uiState.mainProtein)
        assertEquals(Protein.BEEF, vm.uiState.suggestedProtein)

        vm.onMainProteinChange(null)
        assertEquals(Protein.BEEF, vm.uiState.mainProtein)
        assertTrue(vm.uiState.followsSuggestion)
    }

    @Test
    fun `saving sends the main protein shown`() = runTest(mainDispatcherRule.dispatcher) {
        proteinForm("500 g ground beef")
        vm.fillRequired()

        vm.save()
        testScheduler.advanceUntilIdle()
        assertEquals(Protein.BEEF, repository.createdDrafts.single().mainProtein)
        assertEquals(emptySet<Protein>(), repository.createdDrafts.single().suits)
    }

    @Test
    fun `a rub sends its suits and no main protein, and switching type keeps both`() = runTest(mainDispatcherRule.dispatcher) {
        proteinForm("500 g ground beef")
        vm.fillRequired()
        vm.onMainProteinChange(Protein.PORK)
        vm.onTypeChange(RecipeType.MARINADE)
        assertFalse(vm.uiState.form.hasMainProtein)

        vm.onToggleSuits(Protein.CHICKEN)
        vm.onToggleSuits(Protein.VEGETABLES)
        vm.onToggleSuits(Protein.FISH)
        vm.onToggleSuits(Protein.FISH)
        assertEquals(setOf(Protein.CHICKEN, Protein.VEGETABLES), vm.uiState.form.suits)

        vm.save()
        testScheduler.advanceUntilIdle()
        val draft = repository.createdDrafts.single()
        assertNull(draft.mainProtein)
        assertEquals(setOf(Protein.CHICKEN, Protein.VEGETABLES), draft.suits)

        vm.onTypeChange(RecipeType.MAIN)
        assertEquals(Protein.PORK, vm.uiState.mainProtein)
    }

    @Test
    fun `main protein choices leave out Vegetables and suits leave out None`() {
        assertFalse(Protein.VEGETABLES in RecipeFormFields.MAIN_PROTEINS)
        assertTrue(Protein.NONE in RecipeFormFields.MAIN_PROTEINS)
        assertFalse(Protein.NONE in RecipeFormFields.SUITS)
        assertTrue(Protein.VEGETABLES in RecipeFormFields.SUITS)
    }

    // ---- Seasoning and marinating time ------------------------------------------------------

    @Test
    fun `a main or side sends its seasoning, and switching type resets one it can't have`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()
        assertTrue(vm.uiState.form.hasSeasoning)
        assertEquals(Seasoning.NONE, vm.uiState.form.seasoning)
        vm.onSeasoningChange(Seasoning.MARINATED)
        assertTrue(vm.uiState.isDirty)
        vm.save()
        testScheduler.advanceUntilIdle()
        assertEquals(Seasoning.MARINATED, repository.createdDrafts.last().seasoning)

        // A side can't be marinated (#364 AC1): switching resets it, and back to Main it stays None.
        vm.onTypeChange(RecipeType.SIDE)
        assertEquals(Seasoning.NONE, vm.uiState.form.seasoning)
        vm.onTypeChange(RecipeType.MAIN)
        assertEquals(Seasoning.NONE, vm.uiState.form.seasoning)

        // A rub carries over: Rubbed main, Seasoned side, and back.
        vm.onSeasoningChange(Seasoning.RUBBED)
        vm.onTypeChange(RecipeType.SIDE)
        assertEquals(Seasoning.SEASONED, vm.uiState.form.toDraft(Protein.NONE).seasoning)
        vm.onTypeChange(RecipeType.MAIN)
        assertEquals(Seasoning.RUBBED, vm.uiState.form.seasoning)

        // A glazed side made a rub (or a glaze) has none.
        vm.onTypeChange(RecipeType.SIDE)
        vm.onSeasoningChange(Seasoning.GLAZED)
        vm.onTypeChange(RecipeType.GLAZE)
        assertFalse(vm.uiState.form.hasSeasoning)
        assertEquals(Seasoning.NONE, vm.uiState.form.toDraft(Protein.NONE).seasoning)
        vm.onTypeChange(RecipeType.SIDE)
        assertEquals(Seasoning.NONE, vm.uiState.form.seasoning)
    }

    @Test
    fun `a marinated main sends its hours, other types and seasonings send none but keep them (#387)`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()
        assertFalse(vm.uiState.form.hasMarinateHours)
        vm.onTypeChange(RecipeType.MARINADE)
        assertFalse(vm.uiState.form.hasMarinateHours)
        vm.onTypeChange(RecipeType.MAIN)
        vm.onSeasoningChange(Seasoning.MARINATED)
        assertTrue(vm.uiState.form.hasMarinateHours)
        vm.onMarinateMinHoursChange("4")
        vm.onMarinateMaxHoursChange("24")
        vm.save()
        testScheduler.advanceUntilIdle()
        val draft = repository.createdDrafts.single()
        assertEquals(4.0, draft.marinateMinHours)
        assertEquals(24.0, draft.marinateMaxHours)
        assertEquals(Seasoning.MARINATED, draft.seasoning)

        vm.onSeasoningChange(Seasoning.RUBBED)
        assertNull(vm.uiState.form.toDraft(Protein.NONE).marinateMinHours)
        vm.onTypeChange(RecipeType.MARINADE)
        assertNull(vm.uiState.form.toDraft(Protein.NONE).marinateMinHours)
        vm.onTypeChange(RecipeType.MAIN)
        vm.onSeasoningChange(Seasoning.MARINATED)
        assertEquals("4", vm.uiState.form.marinateMinHours)
    }

    @Test
    fun `blank hours send no lead time, and a comma reads as a decimal point`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()
        vm.onSeasoningChange(Seasoning.MARINATED)
        assertNull(vm.uiState.form.toDraft(Protein.NONE).marinateMinHours)
        vm.onMarinateMinHoursChange("0,5")
        assertEquals(0.5, vm.uiState.form.toDraft(Protein.NONE).marinateMinHours)
        assertNull(vm.uiState.form.toDraft(Protein.NONE).marinateMaxHours)
    }

    @Test
    fun `hours fields keep digits and one decimal separator, at most five characters`() {
        newForm()
        vm.onMarinateMinHoursChange("1.5 h")
        assertEquals("1.5", vm.uiState.form.marinateMinHours)
        vm.onMarinateMinHoursChange("1.2.3")
        assertEquals("1.23", vm.uiState.form.marinateMinHours)
        vm.onMarinateMaxHoursChange("123456")
        assertEquals("12345", vm.uiState.form.marinateMaxHours)
        vm.onMarinateMaxHoursChange("-2,5")
        assertEquals("2,5", vm.uiState.form.marinateMaxHours)
    }

    @Test
    fun `hours are shown whole when they are whole`() {
        assertEquals("4", RecipeFormFields.formatHours(4.0))
        assertEquals("1.5", RecipeFormFields.formatHours(1.5))
        assertEquals("", RecipeFormFields.formatHours(null))
    }

    @Test
    fun `out-of-range hours are highlighted until edited, and editing the minimum clears both`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()
        vm.onTypeChange(RecipeType.MARINADE)
        repository.nextSaveResult = {
            SaveRecipeResult.Invalid(
                missing = setOf(RecipeField.NAME),
                outOfRange = setOf(RecipeField.MARINATE_MIN_HOURS, RecipeField.MARINATE_MAX_HOURS),
            )
        }
        vm.save()
        testScheduler.advanceUntilIdle()
        assertEquals(setOf(RecipeField.MARINATE_MIN_HOURS, RecipeField.MARINATE_MAX_HOURS), vm.uiState.outOfRange)

        vm.onMarinateMaxHoursChange("3")
        assertEquals(setOf(RecipeField.MARINATE_MIN_HOURS), vm.uiState.outOfRange)

        vm.save()
        testScheduler.advanceUntilIdle()
        vm.onMarinateMinHoursChange("2")
        assertEquals(emptySet<RecipeField>(), vm.uiState.outOfRange)
        assertEquals(setOf(RecipeField.NAME), vm.uiState.missing)
    }

    @Test
    fun `a missing minimum clears once the minimum is edited`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()
        vm.onTypeChange(RecipeType.MARINADE)
        repository.nextSaveResult = { SaveRecipeResult.Invalid(missing = setOf(RecipeField.MARINATE_MIN_HOURS)) }
        vm.save()
        testScheduler.advanceUntilIdle()
        assertEquals(setOf(RecipeField.MARINATE_MIN_HOURS), vm.uiState.missing)
        vm.onMarinateMinHoursChange("4")
        assertEquals(emptySet<RecipeField>(), vm.uiState.missing)
    }

    // ---- Cuisines and tags -----------------------------------------------------------------

    private val italian = Cuisine(1, "Italian", isSeeded = true)
    private val thai = Cuisine(2, "Thai", isSeeded = true)
    private val nonna = Cuisine(3, "Nonna's", isSeeded = false)

    private fun RecipeFormViewModel.fillRequired() {
        onNameChange("Chili")
        onServingsChange("4")
        if (uiState.form.lines.isEmpty()) addLine("garlic")
    }

    @Test
    fun `lists every cuisine for the sheet`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()
        tags.cuisines.emit(listOf(italian, nonna, thai))

        assertEquals(listOf(italian, nonna, thai), vm.uiState.allCuisines)
        vm.onOpenCuisineSheet()
        assertTrue(vm.uiState.cuisineSheetOpen)
        vm.onDismissCuisineSheet()
        assertFalse(vm.uiState.cuisineSheetOpen)
    }

    @Test
    fun `cuisines toggle, keep a listed one's spelling and add the user's own once`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()
        tags.cuisines.emit(listOf(italian, thai))

        vm.onToggleCuisine("Thai")
        vm.onAddCuisine("  italian ")
        vm.onAddCuisine("Sichuan   street")
        vm.onAddCuisine("SICHUAN street")
        vm.onAddCuisine("  ")
        assertEquals(listOf("Thai", "Italian", "Sichuan street"), vm.uiState.form.cuisines)
        assertTrue(vm.uiState.isDirty)

        vm.onToggleCuisine("thai")
        vm.onRemoveCuisine("Sichuan street")
        assertEquals(listOf("Italian"), vm.uiState.form.cuisines)
        assertTrue(tags.calls.isEmpty())
    }

    @Test
    fun `tags are added from the field, by comma or a suggestion, once each`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()

        vm.onTagQueryChange("weeknight, ")
        assertEquals(listOf("weeknight"), vm.uiState.form.tags)
        assertEquals(" ", vm.uiState.tagQuery)
        vm.onAddTag("  Date   night ")
        vm.onAddTag("WEEKNIGHT")
        vm.onAddTag("")
        assertEquals(listOf("weeknight", "Date night"), vm.uiState.form.tags)
        assertEquals("", vm.uiState.tagQuery)

        vm.onRemoveTag("date night")
        assertEquals(listOf("weeknight"), vm.uiState.form.tags)
    }

    @Test
    fun `tag suggestions match what's typed, leaving out tags already on the recipe`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()
        tags.tags.emit(listOf("Spicy", "Weeknight", "Weekend", "Kid friendly").mapIndexed { i, name -> Tag(i.toLong(), name) })

        vm.onTagQueryChange("wee")
        assertEquals(emptyList<String>(), vm.uiState.tagSuggestions)
        testScheduler.advanceTimeBy(301.milliseconds)
        assertEquals(listOf("Weeknight", "Weekend"), vm.uiState.tagSuggestions)

        vm.onAddTag("Weeknight")
        assertEquals(emptyList<String>(), vm.uiState.tagSuggestions)
        vm.onTagQueryChange("WEE")
        testScheduler.advanceTimeBy(301.milliseconds)
        assertEquals(listOf("Weekend"), vm.uiState.tagSuggestions)

        vm.onTagQueryChange("  ")
        testScheduler.advanceUntilIdle()
        assertEquals(emptyList<String>(), vm.uiState.tagSuggestions)
    }

    @Test
    fun `saving writes the recipe, then its cuisines, then its tags with the new id`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()
        tags.cuisines.emit(listOf(italian, thai))
        repository.nextSaveResult = { SaveRecipeResult.Saved(42) }
        vm.fillRequired()
        vm.onAddCuisine("Thai")
        vm.onAddCuisine("Sichuan")
        vm.onAddTag("spicy")
        testScheduler.advanceUntilIdle()

        vm.save()
        testScheduler.advanceUntilIdle()

        assertEquals(
            listOf("addCuisine(Thai)", "addCuisine(Sichuan)", "setRecipeCuisines(42, [2, 1000])", "setRecipeTags(42, [spicy])"),
            tags.calls,
        )
        assertEquals(42L, vm.uiState.savedId)
    }

    @Test
    fun `nothing is written to tags when the recipe is invalid`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()
        repository.nextSaveResult = { SaveRecipeResult.Invalid(setOf(RecipeField.NAME)) }
        vm.onAddTag("spicy")

        vm.save()
        testScheduler.advanceUntilIdle()

        assertTrue(tags.calls.isEmpty())
    }

    @Test
    fun `if the tags fail the form stays, says so, and Save again updates the same recipe`() = runTest(mainDispatcherRule.dispatcher) {
        newForm()
        repository.nextSaveResult = { SaveRecipeResult.Saved(42) }
        vm.fillRequired()
        vm.onAddTag("spicy")
        tags.nextRecipeWriteError = SQLiteException("disk full")
        val failure = CompletableDeferred<Unit>()
        val failures = vm.tagSaveFailures
        backgroundScope.launch { failure.complete(failures.first()) }

        vm.save()
        testScheduler.advanceUntilIdle()

        assertTrue(failure.isCompleted)
        assertNull(vm.uiState.savedId)
        assertFalse(vm.uiState.isSaving)
        assertEquals(1, repository.createdDrafts.size)

        vm.onAddTag("smoky")
        vm.save()
        testScheduler.advanceUntilIdle()

        assertEquals(1, repository.createdDrafts.size)
        assertEquals(42L, repository.updatedDrafts.single().first)
        assertEquals("setRecipeTags(42, [spicy, smoky])", tags.calls.last())
        assertEquals(42L, vm.uiState.savedId)
    }

    // ---- Unit prompts ---------------------------------------------------------------------

    private val broccoli = ingredient(5, "Broccoli", produce)
    private val egg = ingredient(6, "Egg", produce).copy(baseUnit = BaseUnit.EACH, eachUnitName = "egg")
    private val paprika = ingredient(7, "Paprika", pantry).copy(trackingMode = TrackingMode.LEVEL)
    private val cannedBeans = ingredient(8, "Canned kidney beans", pantry).copy(baseUnit = BaseUnit.EACH, eachUnitName = "can")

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

    /**
     * [stockCatalog] plus Broccoli (grams, with a head unit) and Canned kidney beans (by the can),
     * with their details; one row per text.
     */
    private fun TestScope.unitForm(vararg texts: String): List<Long> {
        stockCatalog()
        catalog.catalog.value = catalog.catalog.value.map {
            when (it.category) {
                produce -> it.copy(ingredients = it.ingredients + broccoli)
                pantry -> it.copy(ingredients = it.ingredients + cannedBeans)
                else -> it
            }
        }
        catalog.details.value = mapOf(
            broccoli.id to broccoliDetail,
            butter.id to detail(butter, "tbsp" to 14.0),
            cannedBeans.id to detail(cannedBeans),
        )
        return unitFormRows(*texts)
    }

    /** A new form over the current catalog, one row per text. */
    private fun TestScope.unitFormRows(vararg texts: String): List<Long> {
        newForm()
        val ids = texts.map { vm.addLine(it) }
        testScheduler.advanceUntilIdle()
        return ids
    }

    @Test
    fun `a linked line whose unit doesn't convert asks for its equivalent`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = unitForm("1 cup broccoli, chopped", "1 head broccoli", "200 g broccoli", "2 tbsp butter")

        assertEquals(LineLink(broccoli.id, "Broccoli"), vm.row(ids[0]).link)
        assertEquals(cupOfBroccoli, vm.row(ids[0]).unitPrompt)
        assertEquals(listOf(null, null, null), ids.drop(1).map { vm.row(it).unitPrompt })
    }

    @Test
    fun `the prompt follows the line's unit as it's edited`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = unitForm("1 cup broccoli")
        val id = ids.single()

        vm.onLineChange(id, "250 g broccoli")
        assertNull(vm.row(id).unitPrompt)

        vm.onLineChange(id, "2 cups broccoli")
        assertEquals(cupOfBroccoli, vm.row(id).unitPrompt)
    }

    @Test
    fun `picking an ingredient asks about the line's unit`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = unitForm("1 cup florets")
        assertNull(vm.row(ids.single()).link)
        assertNull(vm.row(ids.single()).unitPrompt)

        vm.onOpenPicker(ids.single())
        vm.onPickerQueryChange("broc")
        testScheduler.advanceUntilIdle()
        vm.onPick(broccoli.id)
        testScheduler.advanceUntilIdle()

        assertEquals(cupOfBroccoli, vm.row(ids.single()).unitPrompt)
    }

    @Test
    fun `there's nothing to ask for a level-tracked ingredient, a count of a counted one or a unit that converts`() {
        val promptFor = RecipeFormViewModel::unitPromptFor
        assertNull(promptFor(null, detail(paprika)))
        assertNull(promptFor("kg", broccoliDetail))
        assertNull(promptFor("heads", broccoliDetail))
        assertNull(promptFor("tbsp", detail(paprika)))
        assertNull(promptFor(null, detail(egg)))
        assertNull(promptFor("eggs", detail(egg)))
        assertEquals(cupOfBroccoli, promptFor("cups", broccoliDetail))
        assertEquals(UnitPrompt(broccoli.id, "Broccoli", "ml", BaseUnit.GRAM), promptFor("mL", broccoliDetail))
        assertEquals(UnitPrompt(egg.id, "Egg", "dozen", BaseUnit.EACH, "egg"), promptFor("dozen", detail(egg)))
    }

    private val wholeBroccoli = UnitPrompt(broccoli.id, "Broccoli", UnitConverter.PLAIN_COUNT_UNIT, BaseUnit.GRAM)

    @Test
    fun `a line without a unit on a gram or millilitre ingredient asks for one whole item`() {
        val promptFor = RecipeFormViewModel::unitPromptFor
        assertEquals(wholeBroccoli, promptFor(null, broccoliDetail))
        assertEquals(wholeBroccoli, promptFor(" ", broccoliDetail))
        assertTrue(wholeBroccoli.plainCount)
        assertFalse(wholeBroccoli.perEach)
        assertEquals(300.0, wholeBroccoli.factorFor(300.0), 0.0)
        assertFalse(cupOfBroccoli.plainCount)
        assertFalse(promptFor("dozen", detail(egg))!!.plainCount)

        val milk = ingredient(9, "Lemon juice", produce).copy(baseUnit = BaseUnit.MILLILITRE)
        assertEquals(UnitPrompt(milk.id, "Lemon juice", "each", BaseUnit.MILLILITRE), promptFor(null, detail(milk)))
    }

    @Test
    fun `a line without a unit isn't asked once the ingredient has an each unit or one named after it`() {
        val promptFor = RecipeFormViewModel::unitPromptFor
        assertNull(promptFor(null, detail(broccoli, "head" to 300.0, "Each" to 350.0)))
        val chickenBreast = ingredient(9, "Chicken breast", produce)
        assertNull(promptFor(null, detail(chickenBreast, "breast" to 250.0)))
        assertEquals(
            UnitPrompt(chickenBreast.id, "Chicken breast", "each", BaseUnit.GRAM),
            promptFor(null, detail(chickenBreast, "fillet" to 150.0)),
        )
    }

    @Test
    fun `lines without a unit share one answer, learned as the each unit when the recipe saves`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = unitForm("1 broccoli", "2 broccoli, in florets", "1 head broccoli")
        assertEquals(LineLink(broccoli.id, "Broccoli"), vm.row(ids[0]).link)
        assertEquals(listOf(wholeBroccoli, wholeBroccoli, null), ids.map { vm.row(it).unitPrompt })

        vm.onUnitAnswerChange(wholeBroccoli.key, "350")
        assertTrue(catalog.learnedUnits.isEmpty())
        vm.save()
        testScheduler.advanceUntilIdle()

        assertEquals(listOf(FakeCatalogRepository.LearnedUnit(broccoli.id, "each", 350.0)), catalog.learnedUnits)
        val units = catalog.details.value.getValue(broccoli.id).units
        assertEquals(700.0, (UnitConverter.toBase(2.0, null, broccoli, units) as ConversionResult.Converted).amount, 0.0)

        val nextIds = unitFormRows("3 broccoli")
        assertNull(vm.row(nextIds.single()).unitPrompt)
    }

    @Test
    fun `an unanswered whole item prompt learns nothing`() = runTest(mainDispatcherRule.dispatcher) {
        unitForm("1 broccoli")
        vm.save()
        testScheduler.advanceUntilIdle()

        assertEquals(1L, vm.uiState.savedId)
        assertTrue(catalog.learnedUnits.isEmpty())
    }

    @Test
    fun `a weight or volume of a counted ingredient asks per item, other prompts ask per line unit`() {
        val promptFor = RecipeFormViewModel::unitPromptFor
        val grams = promptFor("g", detail(cannedBeans))!!
        assertEquals(UnitPrompt(cannedBeans.id, "Canned kidney beans", "g", BaseUnit.EACH, "can"), grams)
        assertTrue(grams.perEach)
        assertTrue(promptFor("cups", detail(cannedBeans))!!.perEach)
        assertFalse(promptFor("dozen", detail(egg))!!.perEach)
        assertFalse(cupOfBroccoli.perEach)
    }

    @Test
    fun `a per item answer is saved as the fraction of an item one line unit is`() {
        val grams = UnitPrompt(cannedBeans.id, "Canned kidney beans", "g", BaseUnit.EACH, "can")
        assertEquals(0.0025, grams.factorFor(400.0), 1e-15)
        assertEquals(90.0, cupOfBroccoli.factorFor(90.0), 0.0)
        assertEquals(12.0, UnitPrompt(egg.id, "Egg", "dozen", BaseUnit.EACH, "egg").factorFor(12.0), 0.0)
    }

    @Test
    fun `a counted ingredient's answer converts the line and isn't asked again`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = unitForm("800 g canned kidney beans")
        val prompt = vm.row(ids.single()).unitPrompt!!
        assertEquals(LineLink(cannedBeans.id, "Canned kidney beans"), vm.row(ids.single()).link)
        assertTrue(prompt.perEach)

        vm.onUnitAnswerChange(prompt.key, "400")
        vm.save()
        testScheduler.advanceUntilIdle()

        val learned = catalog.learnedUnits.single()
        assertEquals(cannedBeans.id to "g", learned.ingredientId to learned.unit)
        assertEquals(0.0025, learned.factor, 1e-15)
        val units = catalog.details.value.getValue(cannedBeans.id).units
        assertEquals(2.0, (UnitConverter.toBase(800.0, "g", cannedBeans, units) as ConversionResult.Converted).amount, 1e-12)

        val nextIds = unitFormRows("800 g canned kidney beans", "1 kg canned kidney beans")
        assertEquals(listOf(null, null), nextIds.map { vm.row(it).unitPrompt })
    }

    @Test
    fun `rows asking the same question share an answer, learned once when the recipe saves`() = runTest(mainDispatcherRule.dispatcher) {
        unitForm("1 cup broccoli", "½ cup broccoli, chopped")

        vm.onUnitAnswerChange(cupOfBroccoli.key, "1,5 g")
        assertEquals(mapOf(cupOfBroccoli.key to "1,5"), vm.uiState.unitAnswers)
        assertTrue(catalog.learnedUnits.isEmpty())

        vm.save()
        testScheduler.advanceUntilIdle()

        assertEquals(listOf(FakeCatalogRepository.LearnedUnit(broccoli.id, "cup", 1.5)), catalog.learnedUnits)
        assertEquals(1L, vm.uiState.savedId)
    }

    @Test
    fun `answering doesn't change whether the form is dirty`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = unitForm("1 cup broccoli")
        vm.onRemoveLine(ids.single())
        vm.onUnitAnswerChange(cupOfBroccoli.key, "90")

        assertFalse(vm.uiState.isDirty)
    }

    @Test
    fun `Save doesn't wait for an answer, and an empty or invalid one is not learned`() = runTest(mainDispatcherRule.dispatcher) {
        unitForm("1 cup broccoli", "1 tsp broccoli")
        vm.onUnitAnswerChange(UnitKey(broccoli.id, "tsp"), "0")

        vm.save()
        testScheduler.advanceUntilIdle()

        assertEquals(1L, vm.uiState.savedId)
        assertTrue(catalog.learnedUnits.isEmpty())
    }

    @Test
    fun `an answer for a prompt that no longer shows is not learned`() = runTest(mainDispatcherRule.dispatcher) {
        val ids = unitForm("1 cup broccoli")
        vm.onUnitAnswerChange(cupOfBroccoli.key, "90")
        vm.onLineChange(ids.single(), "200 g broccoli")

        vm.save()
        testScheduler.advanceUntilIdle()

        assertTrue(catalog.learnedUnits.isEmpty())
    }

    @Test
    fun `nothing is learned when the save is refused, and a failure learning doesn't undo the save`() = runTest(mainDispatcherRule.dispatcher) {
        unitForm("1 cup broccoli")
        vm.onUnitAnswerChange(cupOfBroccoli.key, "90")
        repository.nextSaveResult = { SaveRecipeResult.Invalid(setOf(RecipeField.NAME)) }
        vm.save()
        testScheduler.advanceUntilIdle()
        assertTrue(catalog.learnedUnits.isEmpty())

        repository.nextSaveResult = { SaveRecipeResult.Saved(1) }
        catalog.learnUnitFailure = SQLiteException("disk I/O error")
        vm.save()
        testScheduler.advanceUntilIdle()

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
